package org.x8lab.guest;

import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Method;

/** Low-latency in-process input injector running inside x8-volumes (uid 1000).
 * Reads line-delimited touch/key events from /run/user/1000/x8-input and injects
 * directly into guest IInputManager without forking cmd input. */
final class GuestInput implements Runnable {
    private static final String TAG = "X8Input";
    private static final String FIFO = "/run/user/1000/x8-input";

    static void start() {
        Thread t = new Thread(new GuestInput(), "x8-input");
        t.setDaemon(true);
        t.start();
    }

    @Override public void run() {
        Object im = null;
        Method inject = null;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method get = sm.getMethod("getService", String.class);
            Class<?> stub = Class.forName("android.hardware.input.IInputManager$Stub");
            Method as = stub.getMethod("asInterface", IBinder.class);
            for (int i = 0; i < 120 && im == null; i++) {
                IBinder b = (IBinder) get.invoke(null, "input");
                if (b != null) {
                    im = as.invoke(null, b);
                    inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                    break;
                }
                Thread.sleep(500);
            }
        } catch (Throwable e) {
            Log.e(TAG, "InputManager lookup failed", e);
            return;
        }
        if (im == null || inject == null) return;
        Log.i(TAG, "Direct input injector online");
        File fifo = new File(FIFO);
        long downTime = 0;
        while (true) {
            if (!fifo.exists()) {
                try { Thread.sleep(200); } catch (InterruptedException ignored) { return; }
                continue;
            }
            try (BufferedReader br = new BufferedReader(new FileReader(fifo))) {
                for (String line; (line = br.readLine()) != null; ) {
                    String[] p = line.trim().split(" ");
                    if (p.length == 4 && "T".equals(p[0])) {
                        int action = Integer.parseInt(p[1]);
                        float x = Float.parseFloat(p[2]);
                        float y = Float.parseFloat(p[3]);
                        long now = SystemClock.uptimeMillis();
                        if (action == MotionEvent.ACTION_DOWN) downTime = now;
                        if (downTime == 0) downTime = now;
                        MotionEvent ev = MotionEvent.obtain(downTime, now, action, x, y, 0);
                        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                        inject.invoke(im, ev, 0);
                        ev.recycle();
                        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) downTime = 0;
                    } else if (p.length == 2 && "K".equals(p[0])) {
                        int code = Integer.parseInt(p[1]);
                        long now = SystemClock.uptimeMillis();
                        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0,
                                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
                        KeyEvent up = new KeyEvent(now, now + 10, KeyEvent.ACTION_UP, code, 0, 0,
                                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
                        inject.invoke(im, down, 0);
                        inject.invoke(im, up, 0);
                    }
                }
            } catch (Throwable e) {
                Log.w(TAG, "Input loop error: " + e);
                try { Thread.sleep(200); } catch (InterruptedException ignored) { return; }
            }
        }
    }
}
