package org.x8lab.camera;

import android.app.Activity;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

/** Runs in ColorOS. This APK has no host permissions. */
public final class Preview extends Activity {
    private final int width=640,height=480;
    private ImageView view;
    private TextView status;
    private Button capture;
    private volatile boolean running;
    private Thread worker;
    private Bitmap latest;
    private static final File SOURCE=new File("/run/user/1000/x8-cam0.shm");

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        status=new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setPadding(18,30,18,30);
        panel.addView(status);
        view=new ImageView(this);
        panel.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        capture=new Button(this);
        capture.setText("Take photo");
        capture.setOnClickListener(v -> {
            Bitmap photo=latest;
            if (photo==null) return;
            String name="X8-"+System.currentTimeMillis()+".jpg";
            try (OutputStream out=openFileOutput(name,MODE_PRIVATE)) {
                if (!photo.compress(Bitmap.CompressFormat.JPEG,94,out)) throw new IOException();
                Toast.makeText(this,"Saved in X8 Camera · "+name,Toast.LENGTH_SHORT).show();
            } catch (IOException e) { status.setText("Could not save photo"); }
        });
        panel.addView(capture);
        Button last=new Button(this);
        last.setText("Last photo");
        last.setOnClickListener(v -> {
            String[] names=getFilesDir().list((d,n)->n.startsWith("X8-")&&n.endsWith(".jpg"));
            if (names==null || names.length==0) {status.setText("No photos saved yet");return;}
            java.util.Arrays.sort(names);
            ImageView image=new ImageView(this);
            image.setImageBitmap(BitmapFactory.decodeFile(getFileStreamPath(names[names.length-1]).getPath()));
            new android.app.AlertDialog.Builder(this).setView(image).setPositiveButton("Close",null).show();
        });
        panel.addView(last);
        panel.setOnApplyWindowInsetsListener((v,insets) -> {
            android.graphics.Insets bars=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return insets;
        });
        setContentView(panel);
    }
    @Override public void onResume() {
        super.onResume();
        capture.setEnabled(false);
        status.setText("X8 Camera · Waiting for the host");
        running=true;
        worker=new Thread(this::preview,"x8-preview");
        worker.start();
    }
    @Override public void onPause() {
        running=false;
        worker.interrupt();
        latest=null;
        view.setImageDrawable(null);
        super.onPause();
    }
    private void preview() {
        Thread current=Thread.currentThread();
        if (!SOURCE.isFile()) { runOnUiThread(() -> status.setText("Tap Cam in the host navigation bar to start.")); return; }
        try (RandomAccessFile src=new RandomAccessFile(SOURCE,"rw")) {
            int bytes=width*height*3/2;
            if (src.length()!=64+bytes) throw new IOException();
            ByteBuffer mem=src.getChannel().map(FileChannel.MapMode.READ_WRITE,0,64+bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (mem.getInt(0)!=0x304d4143 || mem.getInt(8)!=width || mem.getInt(12)!=height) throw new IOException();
            byte[] pixels=new byte[bytes];
            int shown=0;
            while (running && !current.isInterrupted()) {
                Thread.sleep(90);
                mem.putLong(24,SystemClock.elapsedRealtime());
                int seq=mem.getInt(16);
                if (seq==-1) {
                    runOnUiThread(() -> {
                        if (worker!=current) return;
                        latest=null;
                        capture.setEnabled(false);
                        view.setImageDrawable(null);
                        status.setText("Camera closed · Tap Cam to reopen");
                    });
                    return;
                }
                if (seq==shown || (seq&1)!=0) continue;
                mem.position(64);
                mem.get(pixels);
                java.lang.invoke.VarHandle.acquireFence();
                if (seq!=mem.getInt(16)) continue;
                shown=seq;
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                if (!new YuvImage(pixels,ImageFormat.NV21,width,height,null)
                        .compressToJpeg(new Rect(0,0,width,height),88,out)) continue;
                byte[] jpg=out.toByteArray();
                Bitmap b=BitmapFactory.decodeByteArray(jpg,0,jpg.length);
                Matrix m=new Matrix();
                m.postRotate(mem.getInt(20));
                boolean front=mem.getInt(32)==1;
                Bitmap frame=Bitmap.createBitmap(b,0,0,width,height,m,true);
                runOnUiThread(() -> {
                    if (running && worker==current) {
                        latest=frame;
                        view.setScaleX(front ? -1 : 1);
                        view.setImageBitmap(frame);
                        capture.setEnabled(true);
                        status.setText(front ? "X8 Camera · Front camera" : "X8 Camera · Rear camera");
                    }
                });
            }
        } catch (InterruptedException done) {
            current.interrupt();
        } catch (IOException e) {
            runOnUiThread(() -> status.setText("Enable camera for the next session in X8 Boot Lab, then launch fullscreen."));
        }
    }
}
