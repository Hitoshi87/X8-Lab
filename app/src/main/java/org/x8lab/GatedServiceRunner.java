package org.x8lab;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Designated entry point for a future servicemanager launch.
 *
 * It evaluates RuntimeLaunchGate before touching the launcher, command, or log.
 * The existing synthetic-only SmRunner callers do not route through this class;
 * no Android caller launches servicemanager yet.
 */
public final class GatedServiceRunner {
    private GatedServiceRunner() {}

    @FunctionalInterface
    public interface Launcher {
        SmRunner.Result launch(List<String> command, File workingDirectory, File log,
                               long timeoutMs, long graceMs) throws IOException, InterruptedException;
    }

    public static final class Outcome {
        public final RuntimeLaunchGate.Decision decision;
        public final boolean launchAttempted;
        public final SmRunner.Result result;

        private Outcome(RuntimeLaunchGate.Decision decision, boolean launchAttempted, SmRunner.Result result) {
            this.decision = decision;
            this.launchAttempted = launchAttempted;
            this.result = result;
        }
    }

    /** Production entry point: only an allowed gate decision can call SmRunner.run. */
    public static Outcome launch(Map<String, RuntimeLaunchGate.Capability> evidence,
                                 List<String> command, File workingDirectory, File log,
                                 long timeoutMs, long graceMs) throws IOException, InterruptedException {
        return launch(evidence, command, workingDirectory, log, timeoutMs, graceMs, SmRunner::run);
    }

    /** Injection seam for offline tests; the same fail-closed ordering is used. */
    public static Outcome launch(Map<String, RuntimeLaunchGate.Capability> evidence,
                                 List<String> command, File workingDirectory, File log,
                                 long timeoutMs, long graceMs, Launcher launcher)
            throws IOException, InterruptedException {
        RuntimeLaunchGate.Decision decision = RuntimeLaunchGate.evaluate(evidence);
        if (!decision.allowLaunch) {
            // Deliberately do not validate or touch command/log/launcher on DENY.
            return new Outcome(decision, false, null);
        }
        Objects.requireNonNull(launcher, "launcher is required when the gate allows launch");
        SmRunner.Result result = launcher.launch(command, workingDirectory, log, timeoutMs, graceMs);
        return new Outcome(decision, true, result);
    }
}
