package org.x8lab.smrunner;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.x8lab.SmRunner;

/** Isolated activity: it only launches the project-built synthetic executable. */
public final class SyntheticActivity extends Activity {
    private static final long TIMEOUT_MS = 1500;
    private static final long GRACE_MS = 1000;
    private static final int INK = 0xff101923, CARD = 0xff1a2a35;
    private static final int WHITE = 0xfff0f5f8, SOFT = 0xffadc0cb;
    private static final int GREEN = 0xffbaf89c, BLUE = 0xff8dd7ff, RED = 0xffffb5a0;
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

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(28), dp(24), dp(30));
        scroll.addView(body);
        body.addView(label("X8 Synthetic Runner", 26, WHITE, "sans-serif-medium"));
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(-2, -2);
        tagParams.topMargin = dp(8);
        TextView tag = label("org.x8lab.smrunner  ·  chỉ executable synthetic", 13, BLUE, "monospace");
        tag.setBackgroundColor(CARD);
        tag.setPadding(dp(10), dp(7), dp(10), dp(7));
        body.addView(tag, tagParams);
        add(body, label("Chẩn đoán runner có giới hạn thời gian. Không có mã ROM, không import, không Shell/Binder, không tawcroot, không quyền mạng.", 15, SOFT, "sans-serif"), 18);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackgroundColor(CARD);
        status = label("Sẵn sàng — chưa chạy", 19, WHITE, "sans-serif-medium");
        card.addView(status);
        add(card, label("Mục tiêu: libsm_runner_probe.so --wait\nAPK chỉ chứa executable synthetic do dự án tự biên dịch.", 13, SOFT, "monospace"), 10);
        run = new Button(this);
        run.setAllCaps(false);
        run.setText("Chạy synthetic (giới hạn 1,5 giây)");
        run.setTextSize(16);
        run.setTextColor(INK);
        run.setBackgroundColor(GREEN);
        run.setMinHeight(dp(56));
        run.setOnClickListener(v -> startSynthetic());
        add(card, run, 16);
        add(body, card, 18);

        LinearLayout report = new LinearLayout(this);
        report.setOrientation(LinearLayout.VERTICAL);
        report.setPadding(dp(16), dp(16), dp(16), dp(16));
        report.setBackgroundColor(0xff131e27);
        report.addView(label("Kết quả và log", 16, WHITE, "sans-serif-medium"));
        detail = label("Chưa có kết quả. Bấm nút để chạy executable synthetic; runner sẽ dừng mềm khi hết hạn và chỉ cưỡng bức nếu vẫn còn sống.", 12, SOFT, "monospace");
        detail.setTextIsSelectable(true);
        add(report, detail, 8);
        add(body, report, 18);
        add(body, label("Không cài đặt hay chạy bất kỳ binary nào từ ROM. Không lưu dữ liệu ngoài thư mục cache riêng của ứng dụng.", 12, SOFT, "sans-serif"), 14);
        setContentView(scroll);
    }

    private String readLog(File log) {
        try {
            byte[] bytes = Files.readAllBytes(log.toPath());
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(không đọc được log: " + e.getMessage() + ")";
        }
    }

    private void startSynthetic() {
        run.setEnabled(false);
        status.setTextColor(BLUE);
        status.setText("Đang chạy executable synthetic…");
        detail.setText("Khởi động tiến trình project-built; không có lời gọi ROM/shell/binder.");
        final File probe = new File(getApplicationInfo().nativeLibraryDir, "libsm_runner_probe.so");
        final File cache = getCacheDir();
        final File log = new File(new File(cache, "synthetic-runner"), "probe.log");
        new Thread(() -> {
            boolean passed;
            String text;
            try {
                if (!probe.isFile()) throw new IOException("Không thấy executable: " + probe);
                SmRunner.Result result = SmRunner.run(
                        Arrays.asList(probe.getAbsolutePath(), "--wait"), cache, log, TIMEOUT_MS, GRACE_MS);
                passed = result.boundedSyntheticPassed();
                text = "Chế độ: chỉ synthetic (không ROM, không tawcroot, không Shell/Binder, không mạng)\n" +
                        "Executable: " + probe.getAbsolutePath() + "\n" +
                        "Lệnh: libsm_runner_probe.so --wait\n" +
                        "Runner: " + result.describe() + "\n" +
                        "Clean stop: " + result.cleanStop() + "\n" +
                        "Tiêu chí đạt: timedOut=true, forced=false, exited=true, exit=0\n\n" +
                        readLog(log);
            } catch (Exception error) {
                passed = false;
                text = "LỖI khi chạy synthetic: " + error + "\n" +
                        "Không có kết quả pass. Không tiếp tục với ROM hay thiết bị.";
            }
            final boolean ok = passed;
            final String resultText = text;
            runOnUiThread(() -> {
                status.setTextColor(ok ? GREEN : RED);
                status.setText(ok ? "ĐẠT — chỉ executable synthetic" : "KHÔNG ĐẠT — synthetic");
                detail.setText(resultText);
                run.setEnabled(true);
            });
        }, "x8-synthetic-runner").start();
    }
}
