package org.x8lab.boot;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.*;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class BootActivity extends Activity {
    private static final int REQ_IMPORT_BUNDLES = 101;
    private static final int REQ_INSTALL_APK = 102;
    private static final int REQ_CAMERA_PERM = 103;
    private static final AtomicBoolean busy = new AtomicBoolean();
    private LinearLayout rootLayout, menuBox, navBar;
    private TextView status;
    private ScrollView scroll;
    private boolean cameraNextSession;
    private Button sm, init, frameworkButton, liveButton, setupButton, importButton, cameraPermButton, resetDataButton;
    private GuestDisplay display;
    private volatile Trial active;
    private boolean fullscreenMode;
    private boolean logVisible;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int)(16 * d);
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(0xff10191c);

        menuBox = new LinearLayout(this);
        menuBox.setOrientation(LinearLayout.VERTICAL);
        menuBox.setPadding(pad, 2*pad, pad, pad/2);

        TextView header = new TextView(this);
        header.setText("X8 Boot Lab · OPPO Find X8\nPKB110 A.90 · ColorOS 15 (Android 15)");
        header.setTextSize(19);
        header.setTextColor(0xff8de9c9);
        header.setPadding(0, pad/2, 0, pad);
        menuBox.addView(header);

        liveButton = new Button(this);
        liveButton.setText("▶ Launch OPPO Find X8 (Fullscreen)");
        liveButton.setTextColor(0xff0a1012);
        liveButton.setBackgroundColor(0xff8de9c9);
        liveButton.setOnClickListener(v -> runTrial(true, true, true, false));

        setupButton = new Button(this);
        setupButton.setText("First-Time Setup (Find X8 Wizard)");
        setupButton.setOnClickListener(v -> runTrial(true, true, true, true));

        frameworkButton = new Button(this);
        frameworkButton.setText("Run 60s Diagnostic Trial");
        frameworkButton.setOnClickListener(v -> runTrial(true, true, false, false));

        importButton = new Button(this);
        importButton.setText("Import ROM Bundles (No ADB)");
        importButton.setOnClickListener(v -> pickBundles());

        cameraPermButton = new Button(this);
        cameraPermButton.setOnClickListener(v -> {
            if (busy.get()) return;
            if (checkSelfPermission(android.Manifest.permission.CAMERA)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
                return;
            }
            cameraNextSession = !cameraNextSession;
            refreshBundleUi(false);
        });

        resetDataButton = new Button(this);
        resetDataButton.setText("Reset Guest Data");
        resetDataButton.setOnClickListener(v -> confirmResetData());

        sm = new Button(this);
        sm.setText("Services Only");
        sm.setOnClickListener(v -> runTrial(false, false, false));

        init = new Button(this);
        init.setText("Graphics Boot Only");
        init.setOnClickListener(v -> runTrial(true, false, false));

        menuBox.addView(liveButton);
        menuBox.addView(setupButton);
        menuBox.addView(importButton);
        menuBox.addView(cameraPermButton);
        menuBox.addView(resetDataButton);
        menuBox.addView(frameworkButton);
        rootLayout.addView(menuBox);

        display = new GuestDisplay(this);
        rootLayout.addView(display, new LinearLayout.LayoutParams(-1, 0, 4));

        scroll = new ScrollView(this);
        scroll.setPadding(pad, pad/2, pad, pad/2);
        status = new TextView(this);
        status.setTextSize(13);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextColor(0xffe0ece9);
        status.setTextIsSelectable(true);
        scroll.addView(status);
        rootLayout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER);
        navBar.setBackgroundColor(0xff0a1012);
        int navPad = (int)(4 * d);
        navBar.setPadding(navPad, navPad, navPad, navPad);
        navBar.addView(navBtn("◁", v -> sendGuestKey(4)), new LinearLayout.LayoutParams(0, -2, 1));
        navBar.addView(navBtn("○", v -> sendGuestKey(3)), new LinearLayout.LayoutParams(0, -2, 1));
        navBar.addView(navBtn("▢", v -> sendGuestKey(187)), new LinearLayout.LayoutParams(0, -2, 1));
        navBar.addView(navBtn("Cam", v -> {
            Trial t=active;
            if (t==null) return;
            new android.app.AlertDialog.Builder(this).setTitle("X8 Camera")
                    .setItems(new String[]{"Rear camera","Front camera","Close camera"},(dialog,which) -> {
                        if (t!=active) return;
                        if (which==2) t.closeCamera();
                        else if (!t.showCamera(which==1))
                            Toast.makeText(this,"Enable camera before launching ColorOS and wait for Home.",Toast.LENGTH_SHORT).show();
                    }).show();
        }), new LinearLayout.LayoutParams(0,-2,1));
        navBar.addView(navBtn("APK", v -> pickApk()), new LinearLayout.LayoutParams(0, -2, 0.9f));
        navBar.addView(navBtn("More", v -> new android.app.AlertDialog.Builder(this)
                .setItems(new String[]{"Test network and audio","Show or hide log"},(dialog,which) -> {
                    if (which==1) toggleLog();
                    else if (active==null || !active.showCheck())
                        Toast.makeText(this,"Wait for ColorOS Home",Toast.LENGTH_SHORT).show();
                }).show()), new LinearLayout.LayoutParams(0, -2, 0.9f));
        navBar.addView(navBtn("■ Stop", v -> stopGuest()), new LinearLayout.LayoutParams(0, -2, 1.2f));
        navBar.setVisibility(View.GONE);
        rootLayout.addView(navBar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(rootLayout);
        refreshBundleUi(true);
    }

    private Button navBtn(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setPadding(0,0,0,0);
        b.setAllCaps(false);
        b.setTextColor(0xffd8f3eb);
        b.setBackgroundColor(0xff18262b);
        b.setOnClickListener(listener);
        return b;
    }

    private void refreshBundleUi(boolean updateStatus) {
        boolean bundled=Trial.embedded(this);
        importButton.setVisibility(bundled ? View.GONE : View.VISIBLE);
        boolean hasA90 = bundled || new File(getFilesDir(), "a90.zip").isFile();
        boolean hasFw = bundled || new File(getFilesDir(), "framework.zip").isFile();
        boolean hasSvc = bundled || new File(getFilesDir(), "services.zip").isFile();
        boolean hasAudio = bundled || new File(getFilesDir(), "audio.zip").isFile();
        boolean ready = hasA90 && hasFw && hasSvc && hasAudio;
        liveButton.setVisibility(ready ? View.VISIBLE : View.GONE);
        setupButton.setVisibility(ready ? View.VISIBLE : View.GONE);
        frameworkButton.setVisibility(ready ? View.VISIBLE : View.GONE);
        boolean hasCam = checkSelfPermission(android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        cameraPermButton.setText(!hasCam ? "Grant Camera Permission" :
                cameraNextSession ? "Camera on for next session · Tap to disable" : "Enable camera for next session");
        updateResetButton();
        if (updateStatus) {
            StringBuilder sb = new StringBuilder();
            sb.append("OPPO Find X8 (PKB110 A.90) ROM Bundles:\n");
            sb.append(hasA90 ? "✓ a90.zip  " : "✗ a90.zip  ");
            sb.append(hasFw ? "✓ framework.zip\n" : "✗ framework.zip\n");
            sb.append(hasSvc ? "✓ services.zip  " : "✗ services.zip  ");
            sb.append(hasAudio ? "✓ audio.zip\n" : "✗ audio.zip\n");
            sb.append(ready ?
                    "Ready. Tap \"Launch OPPO Find X8 (Fullscreen)\" to boot ColorOS 15 in English." :
                    "Tap \"Import ROM Bundles (No ADB)\" to select the 4 verified ZIPs from device storage.");
            status.setText(bundled ? "ColorOS 15 is included. Tap Launch to start. Keep at least 10 GB free for first boot and updates. Use test data only." : sb.toString());
        }
    }

    private void pickBundles() {
        if (busy.get()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_IMPORT_BUNDLES);
    }

    private void pickApk() {
        if (active == null) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        startActivityForResult(i, REQ_INSTALL_APK);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_IMPORT_BUNDLES) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int k = 0; k < clip.getItemCount(); k++) uris.add(clip.getItemAt(k).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return;
            importButton.setEnabled(false);
            status.append("\nĐang kiểm tra SHA-256 và nhập " + uris.size() + " tệp…\n");
            new Thread(() -> {
                for (Uri uri : uris) {
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("Không mở được tệp");
                        String name = Trial.importBundle(getApplicationContext(), in);
                        runOnUiThread(() -> status.append("✓ Đã nhập " + name + "\n"));
                    } catch (Exception e) {
                        runOnUiThread(() -> status.append("✗ Bỏ qua: " + e.getMessage() + "\n"));
                    }
                }
                runOnUiThread(() -> {
                    importButton.setEnabled(true);
                    refreshBundleUi(false);
                    scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                });
            }, "x8-import").start();
        } else if (req == REQ_INSTALL_APK && data.getData() != null) {
            Uri uri = data.getData();
            Trial t = active;
            if (t == null) return;
            Toast.makeText(this, "Đang cài APK vào ColorOS…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("Không đọc được APK");
                    String out = t.installApk(in);
                    runOnUiThread(() -> Toast.makeText(this, "Cài APK: " + out, Toast.LENGTH_LONG).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Lỗi cài APK: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }, "x8-apk").start();
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_CAMERA_PERM) refreshBundleUi(false);
    }

    private void updateResetButton() {
        if (resetDataButton != null)
            resetDataButton.setVisibility(new File(getFilesDir(), "guest-data").isDirectory() ? View.VISIBLE : View.GONE);
    }

    private void confirmResetData() {
        if (busy.get()) return;
        new android.app.AlertDialog.Builder(this)
                .setTitle("Đặt lại dữ liệu khách")
                .setMessage("Xóa toàn bộ dữ liệu đã lưu trong ColorOS (ứng dụng cài thêm, cài đặt, tệp trong máy ảo)? Hệ thống ROM không bị ảnh hưởng.")
                .setPositiveButton("Xóa", (d, w) -> {
                    try {
                        Trial.resetPersistentData(getApplicationContext());
                        status.append("Đã đặt lại dữ liệu khách.\n");
                        updateResetButton();
                    } catch (Exception e) {
                        status.append("Lỗi xóa dữ liệu khách: " + e + "\n");
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void sendGuestKey(int keyCode) {
        Trial t = active;
        if (t != null) t.keyevent(keyCode);
    }

    private void stopGuest() {
        Trial t = active;
        if (t != null) {
            status.append("Đang dừng ColorOS…\n");
            t.requestStop();
        }
    }

    private void toggleLog() {
        logVisible = !logVisible;
        scroll.setVisibility(logVisible ? View.VISIBLE : View.GONE);
    }

    private void setFullscreen(boolean enable) {
        fullscreenMode = enable;
        menuBox.setVisibility(enable ? View.GONE : View.VISIBLE);
        navBar.setVisibility(enable ? View.VISIBLE : View.GONE);
        if (enable) {
            logVisible = false;
            scroll.setVisibility(View.GONE);
        } else {
            logVisible = true;
            scroll.setVisibility(View.VISIBLE);
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                if (enable) {
                    ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    ctrl.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
        }
    }

    @Override public void onBackPressed() {
        if (fullscreenMode && active != null) {
            sendGuestKey(4);
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onStop() {
        Trial t=active;
        if (t!=null) t.closeCamera();
        super.onStop();
    }

    @Override protected void onDestroy() {
        Trial t = active;
        if (t != null) t.requestStop();
        super.onDestroy();
    }

    final void runTrial(boolean graphics) { runTrial(graphics, false, false, false); }
    final void runTrial(boolean graphics, boolean framework) { runTrial(graphics, framework, false, false); }
    final void runTrial(boolean graphics, boolean framework, boolean live) { runTrial(graphics, framework, live, false); }
    final void runTrial(boolean graphics, boolean framework, boolean live, boolean setupWizard) {
        if (!busy.compareAndSet(false,true)) return;
        if (setupWizard && new File(getFilesDir(), "guest-data").exists()) {
            busy.set(false);
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Saved ColorOS data found")
                    .setMessage("Launch ColorOS to keep your apps and files. To start over, confirm Reset Guest Data first.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final boolean useCamera = live && cameraNextSession;
        cameraNextSession = false;
        refreshBundleUi(false);
        display.setKeepScreenOn(graphics);
        sm.setEnabled(false);
        init.setEnabled(false);
        frameworkButton.setEnabled(false);
        liveButton.setEnabled(false);
        setupButton.setEnabled(false);
        importButton.setEnabled(false);
        resetDataButton.setEnabled(false);
        status.setText("");
        display.reset();
        int targetW = 540, targetH = 1080;
        if (live) {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int navPx = (int)(52 * dm.density);
            int availH = Math.max(dm.heightPixels - navPx, dm.widthPixels);
            targetH = Math.max(960, Math.min(1360, ((int)(540L * availH / Math.max(1, dm.widthPixels)) + 8) & ~15));
            setFullscreen(true);
            logVisible = true;
            scroll.setVisibility(View.VISIBLE);
        }
        final int dispW = targetW, dispH = targetH;
        new Thread(() -> {
            File result = new File(getFilesDir(), "report.txt");
            StringBuilder report = new StringBuilder();
            try {
                Files.write(result.toPath(), "RUNNING\n".getBytes("UTF-8"));
                report.append(live ? "LIVE " : framework ? "FRAMEWORK " : graphics ? "GRAPHICS " : "INIT ")
                        .append(System.currentTimeMillis()).append('\n');
                Trial trial = new Trial(getApplicationContext(), f -> runOnUiThread(() -> {
                    try { display.attach(f); display.setInput(active); }
                    catch (Exception e) { status.append("Lỗi hiển thị "+e+"\n"); }
                }), s -> {
                    report.append(s).append('\n');
                    if (s.length()>150 || s.contains("\n") || s.contains("/data/")) return;
                    runOnUiThread(() -> {
                        status.append(s+"\n");
                        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                    });
                });
                trial.setDisplaySize(dispW, dispH);
                trial.setSetupWizard(setupWizard);
                trial.setCameraEnabled(useCamera);
                trial.probe=this instanceof TestActivity && framework && !live && getIntent().getBooleanExtra("probe",false);
                if (live) {
                    trial.setOnReady(() -> runOnUiThread(() -> {
                        if (fullscreenMode) {
                            logVisible = false;
                            scroll.setVisibility(View.GONE);
                        }
                    }));
                }
                if (framework) active = trial;
                trial.run(graphics, framework, live);
            } catch (Exception ex) {
                report.append("ERROR ").append(ex).append('\n');
                runOnUiThread(() -> status.append("Lỗi "+ex+"\n"));
            } finally {
                if (graphics) report.append("Display varied=").append(display.varied).append('\n');
                String text = report.toString();
                boolean server = text.contains("system_server_dumper: [") &&
                        text.contains("Entered the Android system server!");
                boolean activity = text.contains("activity: [android.app.IActivityManager]");
                boolean completed = text.contains("sys.boot_completed rc=0\n1\n");
                report.append("END\n");
                try { Files.write(result.toPath(), report.toString().getBytes("UTF-8")); }
                catch (Exception ex) { android.util.Log.e("X8Boot","report",ex); }
                busy.set(false);
                runOnUiThread(() -> {
                    display.finish();
                    display.setKeepScreenOn(false);
                    active=null;
                    if (fullscreenMode) setFullscreen(false);
                    if (graphics && display.shown>0) status.append("Đã dừng phiên. Ảnh cuối chỉ để xem.\n");
                    if (live && text.contains("User stopped live session")) status.append("Live session stopped.\n");
                    else if (framework) status.append((activity ? "ActivityManager đã đăng ký." :
                            server ? "Đã vào system_server." : "Chưa xác nhận system_server.") +
                            (completed ? " Android báo đã khởi động.\n" : " Chưa boot xong.\n"));
                    scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                    sm.setEnabled(true); init.setEnabled(true);
                    frameworkButton.setEnabled(true); liveButton.setEnabled(true);
                    setupButton.setEnabled(true);
                    importButton.setEnabled(true);
                    resetDataButton.setEnabled(true);
                    refreshBundleUi(false);
                });
            }
        }, "x8-boot").start();
    }
}
