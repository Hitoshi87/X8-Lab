package org.x8lab;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** In-memory policy/ordering tests. No child process is started and no log is written. */
public final class GatedServiceRunnerTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Map<String, RuntimeLaunchGate.Capability> completeFixture() {
        Map<String, RuntimeLaunchGate.Capability> caps = new LinkedHashMap<>();
        for (RuntimeLaunchGate.Requirement requirement : RuntimeLaunchGate.requirements()) {
            RuntimeLaunchGate.Evidence evidence =
                    requirement.name.equals("binary_source_verified") || requirement.name.equals("elf_closure")
                            ? RuntimeLaunchGate.Evidence.STATIC : RuntimeLaunchGate.Evidence.RUNTIME;
            caps.put(requirement.name, new RuntimeLaunchGate.Capability(RuntimeLaunchGate.State.PASS, evidence));
        }
        return caps;
    }

    private static final class FakeLauncher implements GatedServiceRunner.Launcher {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<List<String>> command = new AtomicReference<>();
        final AtomicReference<File> log = new AtomicReference<>();

        @Override public SmRunner.Result launch(List<String> cmd, File workingDirectory, File output,
                                                long timeoutMs, long graceMs) {
            calls.incrementAndGet();
            command.set(cmd);
            log.set(output);
            if (timeoutMs != 3000 || graceMs != 1000) throw new AssertionError("unexpected timeouts");
            return new SmRunner.Result(false, true, false, 0, 17, "fixture-launcher-ok\n");
        }
    }

    private static void deniedBaselineNeverCallsLauncher() throws Exception {
        Map<String, RuntimeLaunchGate.Capability> baseline = RuntimeLaunchGate.repositoryBaseline();
        RuntimeLaunchGate.Decision decision = RuntimeLaunchGate.evaluate(baseline);
        check(!decision.allowLaunch, "baseline must deny");
        check(decision.accepted == 1 && decision.total == 9, "baseline accepted count");
        check(decision.acceptedNames.size() == 1 && decision.acceptedNames.get(0).equals("elf_closure"),
                "only static ELF closure may be accepted");
        check(decision.blockers.size() == 8, "baseline blockers");
        GatedServiceRunner.Launcher unused = new GatedServiceRunner.Launcher() {
            @Override public SmRunner.Result launch(List<String> c, File d, File l, long t, long g) {
                throw new AssertionError("launcher must not be called on DENY");
            }
        };
        File mustNotExist = new File("build/runtime-gate-java-20261231/must-not-exist.log");
        check(!mustNotExist.exists(), "negative-control log unexpectedly exists before test");
        GatedServiceRunner.Outcome outcome = GatedServiceRunner.launch(
                baseline, null, null, mustNotExist, -1, -1, unused);
        check(!outcome.decision.allowLaunch && !outcome.launchAttempted && outcome.result == null,
                "DENY outcome must not attempt launch");
        check(!mustNotExist.exists(), "DENY must not create log");
        System.out.println("PASS DENY baseline: launchCalls=0, launchAttempted=false, logCreated=false");
    }

    private static void wrongOrMissingEvidenceNeverCallsLauncher() throws Exception {
        Map<String, RuntimeLaunchGate.Capability> caps = completeFixture();
        caps.put("linker_config_accepted", new RuntimeLaunchGate.Capability(
                RuntimeLaunchGate.State.PASS, RuntimeLaunchGate.Evidence.TRIAL));
        caps.put("dev_kmsg_ready", new RuntimeLaunchGate.Capability(
                RuntimeLaunchGate.State.PASS, RuntimeLaunchGate.Evidence.SYNTHETIC));
        caps.put("selinux_policy_ready", new RuntimeLaunchGate.Capability(
                RuntimeLaunchGate.State.PASS, RuntimeLaunchGate.Evidence.STATIC));
        FakeLauncher launcher = new FakeLauncher();
        File mustNotExist = new File("build/runtime-gate-java-20261231/must-not-exist-insufficient.log");
        check(!mustNotExist.exists(), "negative-control log unexpectedly exists before test");
        GatedServiceRunner.Outcome outcome = GatedServiceRunner.launch(
                caps, new ArrayList<>(List.of("must-not-run")), new File("."), mustNotExist,
                3000, 1000, launcher);
        check(!outcome.decision.allowLaunch && !outcome.launchAttempted && outcome.result == null,
                "wrong evidence must not launch");
        check(launcher.calls.get() == 0, "wrong evidence called launcher");
        check(outcome.decision.blockers.size() == 3, "expected exactly 3 insufficient-evidence blockers");
        for (RuntimeLaunchGate.Blocker blocker : outcome.decision.blockers) {
            check(blocker.reason.contains("insufficient"), "expected insufficient-evidence reason: " + blocker.reason);
        }
        check(!mustNotExist.exists(), "DENY wrong evidence must not create log");
        System.out.println("PASS DENY trial/synthetic/static runtime slots: launchCalls=0, blockers=3");

        Map<String, RuntimeLaunchGate.Capability> missing = completeFixture();
        missing.remove("dev_binder_ready");
        FakeLauncher missingLauncher = new FakeLauncher();
        GatedServiceRunner.Outcome missingOutcome = GatedServiceRunner.launch(
                missing, new ArrayList<>(List.of("must-not-run")), new File("."), mustNotExist,
                3000, 1000, missingLauncher);
        check(!missingOutcome.launchAttempted && missingLauncher.calls.get() == 0,
                "missing capability must not launch");
        check(missingOutcome.decision.blockers.size() == 1
                && missingOutcome.decision.blockers.get(0).name.equals("dev_binder_ready")
                && missingOutcome.decision.blockers.get(0).reason.equals("missing capability record"),
                "missing capability must be named");
        check(!mustNotExist.exists(), "DENY missing record must not create log");
        System.out.println("PASS DENY missing capability: launchCalls=0, blocker=dev_binder_ready");
    }

    private static void explicitCompleteSyntheticFixtureAllowsOnce() throws Exception {
        Map<String, RuntimeLaunchGate.Capability> caps = completeFixture();
        FakeLauncher launcher = new FakeLauncher();
        File wouldBeLog = new File("build/runtime-gate-java-20261231/launcher-would-write-here.log");
        check(!wouldBeLog.exists(), "allow-branch log unexpectedly exists before test");
        List<String> command = new ArrayList<>(List.of("synthetic-command", "--fixture-only"));
        GatedServiceRunner.Outcome outcome = GatedServiceRunner.launch(
                caps, command, new File("."), wouldBeLog, 3000, 1000, launcher);
        check(outcome.decision.allowLaunch && outcome.launchAttempted, "complete fixture must allow and attempt");
        check(launcher.calls.get() == 1, "allow branch must call launcher exactly once");
        check(launcher.command.get() == command, "allow branch must forward the exact command object");
        check(launcher.log.get() == wouldBeLog, "allow branch must forward log path to launcher");
        check(outcome.result != null && outcome.result.cleanStop(), "allowed branch returns fake result");
        check(!wouldBeLog.exists(), "test fake must not create a log file");
        System.out.println("PASS ALLOW only with complete synthetic fixture: launchCalls=1, resultExit=0");
    }

    public static void main(String[] args) throws Exception {
        check(RuntimeLaunchGate.requirements().size() == 9, "expected nine requirements");
        deniedBaselineNeverCallsLauncher();
        wrongOrMissingEvidenceNeverCallsLauncher();
        explicitCompleteSyntheticFixtureAllowsOnce();
        System.out.println("GatedServiceRunnerTest: all in-memory checks passed; no process started");
    }
}
