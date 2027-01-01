package org.x8lab.boot;

import android.os.Bundle;

/** Only adb shell (DUMP permission) can trigger an automated run. */
public final class TestActivity extends BootActivity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null && getIntent().getBooleanExtra("setup", false)) runTrial(true, true, true, true);
        else if (state == null && getIntent().getBooleanExtra("live", false)) runTrial(true, true, true, false);
        else if (state == null && getIntent().getBooleanExtra("framework",false)) runTrial(true,true,false,false);
        else if (state == null) runTrial(getIntent().getBooleanExtra("init", false), false, false, false);
    }
}
