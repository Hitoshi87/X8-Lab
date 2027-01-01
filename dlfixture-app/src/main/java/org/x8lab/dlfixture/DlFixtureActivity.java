package org.x8lab.dlfixture;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.x8lab.SmRunner;

/** Synthetic-only dynamic linking probe; no ROM or firmware dependency. */
public final class DlFixtureActivity extends Activity {
    private static final long TIMEOUT_MS = 3000;
    private static final long GRACE_MS = 1000;
    private static final int INK = 0xff111827, CARD = 0xff1b2a3a;
    private static final int WHITE = 0xfff1f5f9, SOFT = 0xffb8c7d9;
    private static final int GREEN = 0xffb9f6ca, AMBER = 0xffffd180, BLUE = 0xff90caf9, RED = 0xffffb4ab;
    private TextView status, detail;
    private Button run;

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private TextView label(String text, float sp, int color, String font) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setTypeface(android.graphics.Typeface.create(font, android.graphics.Typeface.NORMAL));
        view.setLineSpacing(dp(1), 1f);
        return view;
    }

    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private static final class Outcome {
        final String name;
        final String library;
        final SmRunner.Result result;
        final String expectedMarker;
        final boolean markerFound;

        Outcome(String name, String library, SmRunner.Result result, String expectedMarker) {
            this.name = name;
            this.library = library;
            this.result = result;
            this.expectedMarker = expectedMarker;
            this.markerFound = result.log.contains(expectedMarker);
        }

        boolean completedWithoutForce() {
            return result.exited && !result.forced && !result.timedOut;
        }

        boolean success() {
            return completedWithoutForce() && result.exitCode == 0 && markerFound;
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(28), dp(24), dp(30));
        scroll.addView(body);
        body.addView(label("X8 DL Fixture", 26, WHITE, "sans-serif-medium"));
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(-2, -2);
        tagParams.topMargin = dp(8);
        TextView tag = label("org.x8lab.dlfixture  ·  synthetic only", 13, BLUE, "monospace");
        tag.setBackgroundColor(CARD);
        tag.setPadding(dp(10), dp(7), dp(10), dp(7));
        body.addView(tag, tagParams);
        add(body, label("Khảo sát dynamic linking bằng thư viện và executable do dự án tự build. Không có ROM, tawcroot, Shell/Binder hay quyền mạng.", 15, SOFT, "sans-serif"), 18);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackgroundColor(CARD);
        status = label("Sẵn sàng — chưa chạy", 19, WHITE, "sans-serif-medium");
        card.addView(status);
        add(card, label("1) libdlfixture_direct.so: DT_NEEDED libdlfixture_dep.so, RUNPATH=$ORIGIN\n2) libdlfixture_dlopen.so: dlopen theo SONAME, fallback cùng thư mục", 13, SOFT, "monospace"), 10);
        run = new Button(this);
        run.setAllCaps(false);
        run.setText("Chạy fixture dynamic-linking");
        run.setTextSize(16);
        run.setTextColor(INK);
        run.setBackgroundColor(BLUE);
        run.setMinHeight(dp(56));
        run.setOnClickListener(v -> startProbe());
        add(card, run, 16);
        add(body, card, 18);

        LinearLayout report = new LinearLayout(this);
        report.setOrientation(LinearLayout.VERTICAL);
        report.setPadding(dp(16), dp(16), dp(16), dp(16));
        report.setBackgroundColor(0xff151f2c);
        report.addView(label("Kết quả và log", 16, WHITE, "sans-serif-medium"));
        detail = label("Chưa chạy. Mỗi probe có timeout 3 giây, dừng mềm 1 giây, sau đó mới cưỡng bức nếu cần.", 12, SOFT, "monospace");
        detail.setTextIsSelectable(true);
        add(report, detail, 8);
        add(body, report, 18);
        add(body, label("Chỉ system linker/libc của Android được dùng; không nạp binary hay thư viện ROM.", 12, SOFT, "sans-serif"), 14);
        setContentView(scroll);
    }

    private Outcome runProbe(String name, String library, String expectedMarker, File cache) throws Exception {
        File probe = new File(getApplicationInfo().nativeLibraryDir, library);
        if (!probe.isFile()) throw new IOException("Không thấy fixture: " + probe);
        File log = new File(new File(cache, "dlfixture"), name + ".log");
        SmRunner.Result result = SmRunner.run(Arrays.asList(probe.getAbsolutePath()), cache, log, TIMEOUT_MS, GRACE_MS);
        return new Outcome(name, library, result, expectedMarker);
    }

    private void startProbe() {
        run.setEnabled(false);
        status.setTextColor(BLUE);
        status.setText("Đang chạy hai fixture synthetic…");
        detail.setText("Không có lời gọi ROM, firmware, Shell/Binder hay mạng.");
        new Thread(() -> {
            List<Outcome> outcomes = new ArrayList<>();
            StringBuilder report = new StringBuilder();
            report.append("Chế độ: chỉ thư viện/executable synthetic của dự án; không ROM, không tawcroot, không Shell/Binder, không mạng\n");
            try {
                outcomes.add(runProbe("direct", "libdlfixture_direct.so", "DLFIXTURE_DIRECT_OK", getCacheDir()));
                outcomes.add(runProbe("dlopen", "libdlfixture_dlopen.so", "DLFIXTURE_DLOPEN_OK", getCacheDir()));
            } catch (Exception error) {
                report.append("\nLỖI khởi chạy: ").append(error).append('\n');
            }
            boolean allSuccess = outcomes.size() == 2;
            boolean allCompleted = outcomes.size() == 2;
            for (Outcome item : outcomes) {
                allSuccess &= item.success();
                allCompleted &= item.completedWithoutForce();
                report.append("\n[").append(item.name).append("] ").append(item.library)
                        .append("\nRunner: ").append(item.result.describe())
                        .append("\nExpected marker: ").append(item.expectedMarker)
                        .append(" found=").append(item.markerFound)
                        .append("\n").append(item.result.log).append("\n");
            }
            final boolean success = allSuccess;
            final boolean completed = allCompleted;
            final String text = report.toString();
            runOnUiThread(() -> {
                run.setEnabled(true);
                if (success) {
                    status.setTextColor(GREEN);
                    status.setText("ĐẠT — cả hai dynamic-linking fixture");
                } else if (completed) {
                    status.setTextColor(AMBER);
                    status.setText("HOÀN TẤT — có linker từ chối; đọc log");
                } else {
                    status.setTextColor(RED);
                    status.setText("KHÔNG ĐẠT — runner timeout hoặc bị cưỡng bức");
                }
                detail.setText(text);
            });
        }, "x8-dlfixture").start();
    }
}
