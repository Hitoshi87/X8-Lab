package org.x8lab.boot;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Collections;

/** Host Camera2 -> shared memory bridge for guest camera HAL consumers.
 * Captures 640x480 YUV_420_888 frames into /run/user/1000/x8-cam0.shm
 * only when the user has explicitly granted android.permission.CAMERA. */
final class GuestCamera {
    static final int W = 640, H = 480, HEADER = 64;
    static final int NV21_BYTES = W * H * 3 / 2;
    private final Context ctx;
    private final File shmFile;
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader reader;
    private MappedByteBuffer shm;
    private int seq;
    private volatile boolean closed;
    private final byte[] nv21=new byte[NV21_BYTES];

    GuestCamera(Context ctx, File shmFile) {
        this.ctx = ctx;
        this.shmFile = shmFile;
    }

    synchronized boolean start(boolean front) {
        if (closed) return false;
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return false;
        try {
            CameraManager cm = ctx.getSystemService(CameraManager.class);
            if (cm == null) return false;
            String camId = null;
            for (String id : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == (front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK)) { camId = id; break; }
            }

            if (camId == null) return false;

            Integer orientation=cm.getCameraCharacteristics(camId).get(CameraCharacteristics.SENSOR_ORIENTATION);
            java.nio.file.Files.createFile(shmFile.toPath());
            try (RandomAccessFile raf = new RandomAccessFile(shmFile, "rw")) {
                raf.setLength(HEADER + NV21_BYTES);
                shm = raf.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, HEADER + NV21_BYTES);
                shm.order(ByteOrder.LITTLE_ENDIAN);
                shm.putInt(0, 0x304D4143); // "CAM0"
                shm.putInt(4, 1);          // version
                shm.putInt(8, W);
                shm.putInt(12, H);
                shm.putInt(20,orientation==null ? 0 : orientation);
                shm.putInt(32,front ? 1 : 0);
                shm.putInt(16, 0);         // seq
            }

            thread = new HandlerThread("x8-cam");
            thread.start();
            handler = new Handler(thread.getLooper());
            // Close if the guest activity leaves the foreground or never starts.
            handler.postDelayed(new Runnable() {
                public void run() {
                    synchronized (GuestCamera.this) {
                    if (closed) return;
                    if (Math.abs(android.os.SystemClock.elapsedRealtime()-shm.getLong(24))>2500) {
                        stop();
                    } else handler.postDelayed(this,500);
                    }
                }
            },8000);
            reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> {
                try (Image img = r.acquireLatestImage()) {
                    if (img == null || shm == null) return;
                    writeYuvToShm(img);
                } catch (Throwable ignored) {}
            }, handler);

            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) {
                    synchronized (GuestCamera.this) {
                        if (closed) {cam.close();return;}
                        device=cam;
                    }
                    try {
                        CaptureRequest.Builder req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        req.addTarget(reader.getSurface());
                        cam.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession s) {
                                        synchronized (GuestCamera.this) {
                                            if (closed) {s.close();return;}
                                            session=s;
                                        }
                                        try { s.setRepeatingRequest(req.build(), null, handler); }
                                        catch (Exception ignored) {stop();}
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession s) {stop();}
                                }, handler);
                    } catch (Exception ignored) {stop();}
                }
                @Override public void onDisconnected(CameraDevice cam) { cam.close(); stop(); }
                @Override public void onError(CameraDevice cam, int err) { cam.close(); stop(); }
            }, handler);
            return true;
        } catch (Throwable e) {
            stop();
            return false;
        }
    }

    private synchronized void writeYuvToShm(Image img) {
        if (closed || shm==null) return;
        Image.Plane[] planes=img.getPlanes();
        for (int i=0;i<3;i++) {
            Image.Plane p=planes[i];
            Nv21.copyPlane(nv21,W,H,i,p.getBuffer(),p.getRowStride(),p.getPixelStride());
        }
        shm.putInt(16,++seq);
        java.lang.invoke.VarHandle.releaseFence();
        shm.position(HEADER);
        shm.put(nv21);
        java.lang.invoke.VarHandle.releaseFence();
        shm.putInt(16,++seq);
    }

    synchronized void stop() {
        if (closed) return;
        closed=true;
        if (shm!=null) {
            shm.putInt(16,-1);
            shm.position(HEADER);
            shm.put(new byte[NV21_BYTES]);
        }
        shmFile.delete();
        try { if (session != null) session.close(); } catch (Throwable ignored) {}
        try { if (device != null) device.close(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        if (thread != null) { thread.quitSafely(); thread = null; }
        session = null; device = null; reader = null; shm = null;
    }
}
