package org.x8lab.boot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.MotionEvent;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

/** RGBA shared-memory output of the private Wayland server. UI thread only. */
final class GuestDisplay extends View {
    private static final int HEADER=4096;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds = new RectF();
    private int width = 540, height = 1080, bytes = 540 * 1080 * 4;
    private Bitmap image;
    private ByteBuffer staging;
    private ByteBuffer memory;
    private int last;
    private Trial input;
    private int downX,downY;
    private long lastMoveTime;
    private boolean tracking;
    void setInput(Trial trial) { input=trial; tracking=false; }
    volatile int shown;
    volatile int varied;

    GuestDisplay(Context ctx) {
        super(ctx);
        setVisibility(GONE);
    }
    void attach(File file) throws IOException {
        reset();
        try (FileInputStream in=new FileInputStream(file)) {
            if (in.getChannel().size() < HEADER) throw new IOException("Framebuffer header truncated");
            ByteBuffer hdr = in.getChannel().map(FileChannel.MapMode.READ_ONLY,0,HEADER)
                    .order(ByteOrder.LITTLE_ENDIAN);
            int w = hdr.getInt(8), h = hdr.getInt(12), stride = hdr.getInt(16), fmt = hdr.getInt(20);
            int off = hdr.getInt(24), sz = hdr.getInt(28);
            int need = w * h * 4;
            if (hdr.getInt(0)!=0x31424656 || hdr.getInt(4)!=1 || w<320 || h<320 ||
                    stride!=w*4 || fmt!=0 || off!=HEADER || sz<need ||
                    in.getChannel().size() < HEADER+need)
                throw new IOException("Unexpected framebuffer format " + w + "x" + h);
            width = w; height = h; bytes = need;
            image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            image.setHasAlpha(false);
            staging = ByteBuffer.allocateDirect(bytes);
            memory = in.getChannel().map(FileChannel.MapMode.READ_ONLY,0,HEADER+bytes)
                    .order(ByteOrder.LITTLE_ENDIAN);
        }
        postOnAnimation(refresh);
    }
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (memory == null) return;
            grab();
            postOnAnimation(this);
        }
    };
    private void grab() {
        int seq = memory.getInt(32);
        if (seq==last || (seq & 1)!=0 || memory.getInt(40)!=0) return;
        staging.clear();
        memory.position(HEADER);
        staging.put(memory);
        staging.flip();
        if (memory.getInt(32)!=seq) return;
        // Sample RGB, ignoring the alpha channel. A producer can send
        // hundreds of perfectly black frames with a valid sequence.
        int rgb = staging.getInt(0) >>> 8;
        for (int p=0; p<bytes; p+=4*127) {
            if ((staging.getInt(p) >>> 8)!=rgb) {
                varied++;
                break;
            }
        }
        image.copyPixelsFromBuffer(staging);
        last = seq;
        shown++;
        setVisibility(VISIBLE);
        invalidate();
    }
    void finish() {
        setInput(null);
        removeCallbacks(refresh);
        if (memory!=null) grab();
        memory=null;
    }
    void reset() {
        finish();
        last=shown=varied=0;
        setVisibility(GONE);
    }
    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xff0a1012);
        if (image == null) return;
        float scale=Math.min(getWidth()/(float)width,getHeight()/(float)height);
        float x=(getWidth()-width*scale)/2, y=(getHeight()-height*scale)/2;
        bounds.set(x,y,x+width*scale,y+height*scale);
        canvas.drawBitmap(image,null,bounds,paint);
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (input==null || memory==null || bounds.isEmpty()) return false;
        int action=event.getActionMasked();
        if (action==MotionEvent.ACTION_CANCEL || event.getPointerCount()!=1) {
            if (tracking) input.touchEvent(MotionEvent.ACTION_CANCEL, downX, downY);
            tracking=false;
            return true;
        }
        float x=event.getX(), y=event.getY();
        int px=Math.max(0,Math.min(width-1,(int)((x-bounds.left)*width/bounds.width())));
        int py=Math.max(0,Math.min(height-1,(int)((y-bounds.top)*height/bounds.height())));
        if (action==MotionEvent.ACTION_DOWN) {
            tracking=bounds.contains(x,y);
            downX=px; downY=py; lastMoveTime=0;
            if (tracking) input.touchEvent(MotionEvent.ACTION_DOWN, px, py);
            return tracking;
        }
        if (action==MotionEvent.ACTION_MOVE && tracking) {
            long now = event.getEventTime();
            if (now - lastMoveTime >= 16) {
                lastMoveTime = now;
                input.touchEvent(MotionEvent.ACTION_MOVE, px, py);
            }
            return true;
        }
        if (action==MotionEvent.ACTION_UP && tracking) {
            tracking=false;
            if (!input.touchEvent(MotionEvent.ACTION_UP, px, py))
                input.gesture(downX,downY,px,py,event.getEventTime()-event.getDownTime());
        }
        return true;
    }
    @Override protected void onDetachedFromWindow() {
        finish();
        super.onDetachedFromWindow();
    }
}
