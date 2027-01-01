package org.x8lab.boot;

import android.app.Service;
import android.content.Intent;
import android.os.*;

/** One private, bound worker process per live session. No firmware runs in this process. */
public final class RuntimeService extends Service {
    private boolean started;
    private static native int run(boolean display,String[] args);

    @Override public IBinder onBind(Intent intent) {
        return new Messenger(new Handler(getMainLooper(),msg -> {
            if (started || msg.sendingUid!=android.os.Process.myUid()) return true;
            started=true;
            System.loadLibrary("x8_runtime");
            for (boolean display:new boolean[]{true,false}) {
                String[] argv=msg.getData().getStringArray(display ? "display" : "broker");
                new Thread(() -> {
                    int rc=run(display,argv);
                    android.util.Log.w("X8Runtime","Session worker exited: "+rc);
                    finishWorker();
                },display ? "x8-display" : "x8-broker").start();
            }
            return true;
        })).getBinder();
    }

    // Both native servers hold process-global descriptors and state. Only the
    // dedicated worker exits, after the activity releases its last binding.
    private void finishWorker() {
        if (getApplicationContext().getPackageName().concat(":runtime").equals(android.app.Application.getProcessName()))
            android.os.Process.killProcess(android.os.Process.myPid());
    }
    @Override public void onDestroy() {
        super.onDestroy();
        finishWorker();
    }
}
