package org.x8lab;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.system.Os;
import android.system.OsConstants;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final int INK=0xff101315, CARD=0xff1d2225, GREEN=0xffbaf89c;
    private static final int WHITE=0xfff1f4f1, SOFT=0xffaeb7b5;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private File root;
    private TextView heading, result, state;
    private Button run, choose;
    private TextView details, log;
    private ProgressBar spinner;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
    private GradientDrawable tile(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private LinearLayout box(int direction) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(direction);
        return l;
    }
    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(top);
        parent.addView(child, size);
    }
    private TextView label(String text, int sp, int color, String font) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        v.setTypeface(Typeface.create(font, Typeface.NORMAL));
        v.setLineSpacing(dp(1),1);
        return v;
    }
    private Button button(String text, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(16);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x26448899),
                tile(primary ? GREEN : CARD, 16), null));
        b.setTextColor(primary ? INK : WHITE);
        b.setMinHeight(dp(55));
        return b;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        root = new File(getFilesDir(), "root");
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int side = Math.max(dp(22), (v.getWidth()-dp(560))/2);
            v.setPadding(side + insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    side + insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout body = box(LinearLayout.VERTICAL);
        body.setPadding(0,dp(22),0,dp(30));
        scroll.addView(body);
        LinearLayout bar = box(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        bar.addView(icon,dp(38),dp(38));
        TextView title = label("  X8 Lab",22,WHITE,"sans-serif-medium");
        bar.addView(title, new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(label("v0.1   /   ARM64",12,SOFT,"monospace"));
        add(body,bar,0);
        LinearLayout hero = box(LinearLayout.VERTICAL);
        hero.setPadding(dp(21),dp(18),dp(21),dp(20));
        GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff304c40, 0xff1c2d29});
        gradient.setCornerRadius(dp(24));
        hero.setBackground(gradient);
        add(hero,label("ROM TRUNG QUỐC     /     CN01",12,GREEN,"monospace"),0);
        TextView name = label("OPPO Find X8",34,WHITE,"sans-serif-medium");
        name.setLetterSpacing(-0.035f);
        add(hero,name,9);
        add(hero,label("ColorOS 15.0.0.860  ·  Android 15",16,WHITE,"sans-serif"),1);
        add(hero,label("PKB110   /   A.90",13,0xffc8dace,"monospace"),13);
        add(body,hero,24);
        add(body,label("Kiểm tra môi trường",24,WHITE,"sans-serif-medium"),25);
        add(body,label("Chọn ZIP gốc hoặc gói .x8 để thử shell và Binder. Bản này chưa khởi động giao diện ColorOS.",15,SOFT,"sans-serif"),5);
        state = label("",13,GREEN,"sans-serif-medium");
        add(body,state,18);
        choose = button("Chọn tệp ROM", !root.exists());
        choose.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(intent, 1); }
            catch(ActivityNotFoundException e) { show("Thiếu trình chọn tệp", "Hãy bật ứng dụng Tệp của Android.", false); }
        });
        add(body,choose,10);
        run = button("Chạy thử lại",true);
        run.setOnClickListener(v -> test(null));
        add(body,run,10);
        spinner = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        spinner.setIndeterminate(true);
        add(body,spinner,8);
        LinearLayout terminal = box(LinearLayout.VERTICAL);
        terminal.setBackground(tile(CARD,18));
        terminal.setPadding(dp(17),dp(16),dp(17),dp(16));
        heading = label("",15,WHITE,"sans-serif-medium");
        result = label("",13,0xffc9d5d1,"monospace");
        result.setTextIsSelectable(true);
        add(terminal,heading,0);
        add(terminal,result,7);
        details = label("Xem nhật ký  ↓",14,GREEN,"sans-serif-medium");
        log = label("",12,SOFT,"monospace");
        log.setTextIsSelectable(true);
        details.setPadding(0,dp(10),0,dp(7));
        details.setOnClickListener(v -> {
            boolean expand = log.getVisibility() != View.VISIBLE;
            log.setVisibility(expand ? View.VISIBLE : View.GONE);
            details.setText(expand ? "Thu gọn  ↑" : "Xem nhật ký  ↓");
        });
        add(terminal,details,0);
        add(terminal,log,7);
        add(body,terminal,18);
        long page = Os.sysconf(OsConstants._SC_PAGESIZE);
        add(body,label("Máy chủ  ·  Android " + Build.VERSION.RELEASE + "  ·  trang nhớ " +
                page / 1024 + " KiB\nXử lý cục bộ. Không cần root hay flash ROM.",13,SOFT,"sans-serif"),19);
        setContentView(scroll);
        show("Nhật ký", root.exists() ? "Đã có tệp. Chọn chạy thử lại để kiểm tra." : "Chưa chọn tệp.", true);
    }

    private void show(String title, String body, boolean ok) {
        boolean ready = root.isDirectory();
        spinner.setVisibility(View.GONE);
        run.setVisibility(ready ? View.VISIBLE : View.GONE);
        run.setEnabled(true);
        choose.setText(ready ? "Chọn tệp khác" : "Chọn tệp ROM");
        choose.setEnabled(true);
        choose.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x26448899),
                tile(ready ? CARD : GREEN,16), null));
        choose.setTextColor(ready ? WHITE : INK);
        state.setText(ready ? "Đã nhập bộ tệp thử nghiệm" : "Đang chờ tệp  ·  ZIP hoặc .x8");
        heading.setText(title);
        heading.setTextColor(ok ? (ready ? GREEN : WHITE) : 0xffffb5a0);
        result.setText(body);
        log.setVisibility(View.GONE);
        details.setVisibility(View.GONE);
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request,code,data);
        if (request == 1 && code == RESULT_OK && data != null && data.getData() != null)
            test(data.getData());
    }

    private static void clear(File file) throws IOException {
        if (file.isDirectory() && !Files.isSymbolicLink(file.toPath())) {
            File[] entries = file.listFiles();
            if (entries == null) throw new IOException("Không thể mở thư mục tạm.");
            for (File f : entries) clear(f);
        }
        Files.deleteIfExists(file.toPath());
    }

    private void test(Uri source) {
        choose.setEnabled(false);
        run.setEnabled(false);
        spinner.setVisibility(View.VISIBLE);
        details.setVisibility(View.GONE);
        log.setVisibility(View.GONE);
        heading.setText("Đang kiểm tra SHA-256");
        result.setText("Đọc các khối cần thiết và đối chiếu tệp ARM64…");
        WORK.execute(() -> {
            try {
                Firmware firmware = new Firmware(getAssets().open("pkb110.map"));
                if (source != null) {
                    File temp = new File(getFilesDir(),"new");
                    clear(temp);
                    try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(source,"r")) {
                        if (fd == null) throw new IOException("Không thể mở tệp.");
                        try (FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                            firmware.extract(in.getChannel(), temp);
                        }
                    } catch (Exception ex) {
                        clear(temp);
                        throw ex;
                    }
                    clear(root);
                    Files.move(temp.toPath(),root.toPath(),StandardCopyOption.ATOMIC_MOVE);
                }
                firmware.validate(root);
                runOnUiThread(() -> {
                    heading.setText("Đang chạy shell của ROM");
                    result.setText("/system/bin/sh");
                });
                Probe.Report report = new Probe(new File(getApplicationInfo().nativeLibraryDir),
                        root, getCacheDir()).run();
                runOnUiThread(() -> {
                    show(report.passed ? "Shell và Binder đã chạy" : "Shell OPPO đã chạy",
                            report.summary,report.passed);
                    log.setText(report.detail);
                    details.setText("Xem nhật ký  ↓");
                    details.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                String info = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> show("Chưa chạy được",info,false));
            }
        });
    }
}
