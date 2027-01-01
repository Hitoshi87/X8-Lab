import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.x8lab.SmRunner;

/** Host/offline tests of the pure-Java runner using a project-built synthetic executable. */
public final class SmRunnerTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static SmRunner.Result run(Path exe, Path log, long timeoutMs, long graceMs, String... args)
            throws Exception {
        List<String> command = new java.util.ArrayList<>();
        command.add(exe.toString());
        command.addAll(Arrays.asList(args));
        return SmRunner.run(command, null, log.toFile(), timeoutMs, graceMs);
    }

    public static void main(String[] args) throws Exception {
        check(args.length == 1, "usage: SmRunnerTest HOST_SYNTHETIC_EXECUTABLE");
        Path exe = Path.of(args[0]).toAbsolutePath();
        check(Files.isExecutable(exe), "synthetic executable is not executable: " + exe);
        Path tmp = Files.createTempDirectory("x8lab-sm-runner-");
        try {
            SmRunner.Result bounded = run(exe, tmp.resolve("bounded.log"), 350, 1200, "--wait");
            check(bounded.timedOut, "process should still be alive at the bound");
            check(bounded.exited && !bounded.forced, "process should stop on SIGTERM without force");
            check(bounded.exitCode == 0 && bounded.cleanStop(), "clean stop should exit 0");
            check(bounded.boundedSyntheticPassed(), "bounded synthetic criterion should pass");
            check(bounded.elapsedMs >= 350 && bounded.elapsedMs < 350 + 1200 + 1000,
                    "unexpected elapsed time: " + bounded.elapsedMs);
            check(bounded.log.contains("SYNTHETIC_READY") && bounded.log.contains("SYNTHETIC_STOP"),
                    "missing ready/stop markers: " + bounded.log);
            System.out.println("PASS bounded wait + log + clean SIGTERM stop: " + bounded.describe());

            SmRunner.Result normal = run(exe, tmp.resolve("normal.log"), 2000, 1000,
                    "--exit", "0", "--delay-ms", "20");
            check(!normal.timedOut && normal.exited && !normal.forced, "normal exit should not time out");
            check(normal.exitCode == 0 && normal.cleanStop(), "normal exit 0 should be clean");
            check(!normal.boundedSyntheticPassed(), "normal exit did not exercise the wait bound");
            check(normal.log.contains("SYNTHETIC_EXIT code=0"), "missing normal exit marker");
            System.out.println("PASS finite exit 0: " + normal.describe());

            SmRunner.Result failed = run(exe, tmp.resolve("failed.log"), 2000, 1000,
                    "--exit", "7", "--delay-ms", "10");
            check(!failed.timedOut && failed.exited && !failed.forced, "exit 7 was not bounded timeout");
            check(failed.exitCode == 7 && !failed.cleanStop(), "exit code 7 must be reported as failure");
            System.out.println("PASS finite exit 7 is a failure: " + failed.describe());

            SmRunner.Result forced = run(exe, tmp.resolve("forced.log"), 200, 250,
                    "--wait", "--ignore-term");
            check(forced.timedOut && forced.exited && forced.forced, "SIGKILL fallback was not used");
            check(forced.exitCode != 0 && !forced.cleanStop() && !forced.boundedSyntheticPassed(),
                    "forced stop must not be reported as a clean pass");
            check(forced.log.contains("SYNTHETIC_READY") && !forced.log.contains("SYNTHETIC_STOP"),
                    "forced-stop log markers are wrong");
            System.out.println("PASS bounded wait + forced termination fallback: " + forced.describe());
        } finally {
            try (var paths = Files.walk(tmp)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.delete(p);
            }
        }
        System.out.println("SmRunnerTest: all checks passed");
    }
}
