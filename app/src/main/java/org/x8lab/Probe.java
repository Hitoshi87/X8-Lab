package org.x8lab;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Noninteractive checks. All arguments and the shell script are supplied by the APK. */
final class Probe {
    private static final String SCRIPT =
        "echo \"shell=$KSH_VERSION\"\n" +
        "for f in /my_manifest/build.prop /system/build.prop; do\n" +
        "  while IFS= read -r line; do\n" +
        "    case \"$line\" in\n" +
        "      ro.build.display.id.show=*|ro.product.device=*|ro.build.version.sdk=*|" +
        "ro.build.version.security_patch=*) echo \"$line\";;\n" +
        "    esac\n" +
        "  done < \"$f\" || exit 12\n" +
        "done\n";
    private static final String LINKER =
        "dir.lab = /system/bin\ndir.lab = /lab\n[lab]\n" +
        "namespace.default.isolated = true\n" +
        "namespace.default.search.paths = /system/lib64\n" +
        "namespace.default.permitted.paths = /system/lib64:/lab\n";
    private final File lib, root, cache;
    private static final long SYNTHETIC_TIMEOUT_MS = 1500;
    private static final long SYNTHETIC_GRACE_MS = 1000;

    Probe(File lib, File root, File cache) {
        this.lib = lib;
        this.root = root;
        this.cache = cache;
    }

    private String guest(String label, int expected, String... args) throws Exception {
        File log = new File(cache, label + ".log");
        List<String> cmd = new ArrayList<>(Arrays.asList(
                new File(lib,"libtawcroot.so").getPath(), "-r", root.getAbsolutePath(),
                "--host-user", "-b", "/proc/self/fd:/proc/self/fd:ro"));
        Collections.addAll(cmd, args);
        ProcessBuilder builder = new ProcessBuilder(cmd).directory(root);
        Map<String,String> env = builder.environment();
        env.clear();
        env.put("ANDROID_ROOT", "/system");
        env.put("HOME", "/");
        env.put("PATH", "/system/bin");
        builder.redirectErrorStream(true).redirectOutput(log);
        Process p = builder.start();
        try {
            p.getOutputStream().close();
            if (!p.waitFor(15, TimeUnit.SECONDS)) throw new IOException(label + " quá 15 giây.");
            String text = read(log);
            if (p.exitValue() != expected)
                throw new IOException(label + " dừng với mã " + p.exitValue() + ".\n" + text);
            return text;
        } finally {
            if (p.isAlive()) p.destroyForcibly();
        }
    }

    private static String read(File log) throws IOException {
        byte[] buffer = new byte[8192];
        try (InputStream stream = Files.newInputStream(log.toPath())) {
            int n = stream.read(buffer);
            return new String(buffer, 0, Math.max(0, n), StandardCharsets.UTF_8).trim();
        }
    }

    private String binder() throws Exception {
        File socket = new File(cache, "ipc");
        Files.createDirectories(socket.toPath());
        File ready = new File(socket, "ready");
        Files.deleteIfExists(ready.toPath());
        File log = new File(cache, "broker.log");
        Process broker = new ProcessBuilder(new File(lib, "libbinderd.so").getPath(), socket.getPath())
                .redirectErrorStream(true).redirectOutput(log).start();
        try {
            for (int i = 0; i < 150 && broker.isAlive() && !ready.isFile(); i++) Thread.sleep(20);
            if (!ready.isFile() || !broker.isAlive()) throw new IOException("binderd: " + read(log));
            // Wayondroid's two-process regression test returns 42 on success.
            return guest("binder",42, "-b", socket + ":/dev/binderfs",
                    "-b", lib + ":/lab:ro", "--", "/lab/libstatic_binder_check.so");
        } finally {
            broker.destroy();
            if (!broker.waitFor(1,TimeUnit.SECONDS)) broker.destroyForcibly();
            Files.deleteIfExists(ready.toPath());
        }
    }

    /** Exercise a project-built synthetic executable through the same guest
     *  launcher before any ROM servicemanager is allowed into the runner. */
    private SmRunner.Result syntheticRunner() throws Exception {
        File probe = new File(lib, "libsm_runner_probe.so");
        if (!probe.isFile()) throw new IOException("Thiếu libsm_runner_probe.so.");
        File directory = new File(cache, "synthetic-runner");
        Files.createDirectories(directory.toPath());
        List<String> command = new ArrayList<>(Arrays.asList(
                new File(lib, "libtawcroot.so").getPath(), "-r", root.getAbsolutePath(),
                "--host-user", "-b", "/proc/self/fd:/proc/self/fd:ro",
                "-b", lib + ":/lab:ro", "--", "/lab/libsm_runner_probe.so", "--wait"));
        return SmRunner.run(command, root, new File(directory, "probe.log"),
                SYNTHETIC_TIMEOUT_MS, SYNTHETIC_GRACE_MS);
    }

    static final class Report {
        final String summary, detail;
        final boolean passed;
        Report(String summary, String detail, boolean passed) {
            this.summary = summary;
            this.detail = detail;
            this.passed = passed;
        }
    }

    Report run() throws Exception {
        File conf = new File(root,"linkerconfig/ld.config.txt");
        Files.createDirectories(conf.getParentFile().toPath());
        Files.write(conf.toPath(), LINKER.getBytes(StandardCharsets.US_ASCII));
        String output = guest("shell",0, "--", "/system/bin/sh", "-c", SCRIPT);
        if (!output.contains("shell=@(#)MIRBSD KSH")
                || !output.contains("ro.build.display.id.show=PKB110_15.0.0.860(CN01)")
                || !output.contains("ro.product.device=OP5A3DL1")
                || !output.contains("ro.build.version.sdk=35")) {
            throw new IOException("Chưa xác nhận được shell OPPO.\n" + output);
        }
        Properties info = new Properties();
        info.load(new StringReader(output));
        String summary = "Shell    mksh " + info.getProperty("shell").split(" ")[2] +
            "  ·  API " + info.getProperty("ro.build.version.sdk") +
            "\nROM      " + info.getProperty("ro.build.display.id.show") + "\n";
        try {
            String ipc = binder();
            summary += "Binder   2 tiến trình  ·  Đạt";
            String detail = output + "\n\nBinder check • exit 42\n" + ipc;
            try {
                SmRunner.Result runner = syntheticRunner();
                boolean runnerPassed = runner.boundedSyntheticPassed();
                summary += "\nRunner   synthetic  ·  " + (runnerPassed ? "Đạt" : "Chưa đạt") +
                        "  ·  " + runner.elapsedMs + " ms";
                detail += "\n\nSynthetic runner • " + runner.describe() + "\n" + runner.log;
                return new Report(summary, detail, runnerPassed);
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                return new Report(summary + "\nRunner   synthetic  ·  Chưa chạy", 
                        detail + "\n\nSynthetic runner: " + message, false);
            }
        } catch (IOException e) {
            return new Report(summary + "Binder   Chưa đạt", output + "\n\n" + e.getMessage(),false);
        }
    }
}
