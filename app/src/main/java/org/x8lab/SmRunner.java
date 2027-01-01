package org.x8lab;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Pure-Java bounded process runner; it does not depend on Android classes. */
public final class SmRunner {
    private SmRunner() {}

    public static final class Result {
        public final boolean timedOut;
        public final boolean exited;
        public final boolean forced;
        public final int exitCode;
        public final long elapsedMs;
        public final String log;

        Result(boolean timedOut, boolean exited, boolean forced, int exitCode,
               long elapsedMs, String log) {
            this.timedOut = timedOut;
            this.exited = exited;
            this.forced = forced;
            this.exitCode = exitCode;
            this.elapsedMs = elapsedMs;
            this.log = log;
        }

        /** True when the process ended by itself without being forced, with exit code 0. */
        public boolean cleanStop() {
            return exited && !forced && exitCode == 0;
        }

        /** The synthetic test deliberately runs until the bound expires, then must stop cleanly. */
        public boolean boundedSyntheticPassed() {
            return timedOut && cleanStop();
        }

        public String describe() {
            return "timedOut=" + timedOut + " forced=" + forced + " exited=" + exited +
                    " exit=" + exitCode + " elapsedMs=" + elapsedMs;
        }
    }

    private static String readLog(File log) throws IOException {
        if (!log.isFile()) return "";
        String text = new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
        return text.length() <= 32768 ? text : text.substring(0, 32768);
    }

    /**
     * Start command, wait at most timeoutMs, then destroy() and allow graceMs for
     * a clean stop. Only if it is still alive is destroyForcibly() used.
     */
    public static Result run(List<String> command, File workingDirectory, File log,
                             long timeoutMs, long graceMs) throws IOException, InterruptedException {
        if (command == null || command.isEmpty()) throw new IllegalArgumentException("empty command");
        if (timeoutMs <= 0 || graceMs <= 0) throw new IllegalArgumentException("timeouts must be positive");
        File parent = log.getAbsoluteFile().getParentFile();
        if (parent != null) Files.createDirectories(parent.toPath());
        ProcessBuilder builder = new ProcessBuilder(command);
        if (workingDirectory != null) builder.directory(workingDirectory);
        builder.redirectErrorStream(true).redirectOutput(log);
        long started = System.nanoTime();
        Process process = builder.start();
        boolean timedOut = false, forced = false, exited = false;
        try {
            exited = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!exited) {
                timedOut = true;
                process.destroy();
                exited = process.waitFor(graceMs, TimeUnit.MILLISECONDS);
                if (!exited) {
                    forced = true;
                    process.destroyForcibly();
                    exited = process.waitFor(graceMs, TimeUnit.MILLISECONDS);
                }
            }
        } catch (InterruptedException interrupted) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw interrupted;
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        int exitCode = exited ? process.exitValue() : -1;
        return new Result(timedOut, exited, forced, exitCode, elapsedMs, readLog(log));
    }
}
