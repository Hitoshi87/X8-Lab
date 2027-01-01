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

    GuestCamera(Context ctx, File shmFile) {
        this.ctx = ctx;
        this.shmFile = shmFile;
    }

    boolean start() {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return false;
        try {
            CameraManager cm = ctx.getSystemService(CameraManager.class);
            if (cm == null) return false;
            String camId = null;
            for (String id : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { camId = id; break; }
            }
            if (camId == null && cm.getCameraIdList().length > 0) camId = cm.getCameraIdList()[0];
            if (camId == null) return false;

            try (RandomAccessFile raf = new RandomAccessFile(shmFile, "rw")) {
                raf.setLength(HEADER + NV21_BYTES);
                shm = raf.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, HEADER + NV21_BYTES);
                shm.order(ByteOrder.LITTLE_ENDIAN);
                shm.putInt(0, 0x304D4143); // "CAM0"
                shm.putInt(4, 1);          // version
                shm.putInt(8, W);
                shm.putInt(12, H);
                shm.putInt(16, 0);         // seq
            }

            thread = new HandlerThread("x8-cam");
            thread.start();
            handler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(r -> {
                try (Image img = r.acquireLatestImage()) {
                    if (img == null || shm == null) return;
                    writeYuvToShm(img);
                } catch (Throwable ignored) {}
            }, handler);

            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) {
                    device = cam;
                    try {
                        CaptureRequest.Builder req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        req.addTarget(reader.getSurface());
                        cam.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession s) {
                                        session = s;
                                        try { s.setRepeatingRequest(req.build(), null, handler); }
                                        catch (Exception ignored) {}
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession s) {}
                                }, handler);
                    } catch (Exception ignored) {}
                }
                @Override public void onDisconnected(CameraDevice cam) { stop(); }
                @Override public void onError(CameraDevice cam, int err) { stop(); }
            }, handler);
            return true;
        } catch (Throwable e) {
            stop();
            return false;
        }
    }

    private void writeYuvToShm(Image img) {
        Image.Plane[] planes = img.getPlanes();
        ByteBuffer yBuf = planes[0].getBuffer();
        int yStride = planes[0].getRowStride();
        shm.putInt(16, ++seq); // odd = writing
        int dst = HEADER;
        byte[] row = new byte[W];
        for (int r = 0; r < H; r++) {
            yBuf.position(r * yStride);
            yBuf.get(row, 0, W);
            shm.position(dst);
            shm.put(row, 0, W);
            dst += W;
        }
        shm.putInt(16, ++seq); // even = ready
    }

    void stop() {
        try { if (session != null) session.close(); } catch (Throwable ignored) {}
        try { if (device != null) device.close(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        if (thread != null) { thread.quitSafely(); thread = null; }
        session = null; device = null; reader = null; shm = null;
    }
}
