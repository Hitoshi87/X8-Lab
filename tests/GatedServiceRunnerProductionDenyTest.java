package org.x8lab;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Exercises the non-injected production overload on DENY only; no process may start. */
public final class GatedServiceRunnerProductionDenyTest {
    public static void main(String[] args) throws Exception {
        File mustNotExist = new File("build/runtime-gate-java-20261231-r2/production-deny-must-not-exist.log");
        if (mustNotExist.exists()) throw new AssertionError("negative-control log exists before test");
        List<String> impossibleCommand = new ArrayList<>();
        impossibleCommand.add("/definitely/not/execute/servicemanager");
        GatedServiceRunner.Outcome outcome = GatedServiceRunner.launch(
                RuntimeLaunchGate.repositoryBaseline(), impossibleCommand, new File("."), mustNotExist,
                3000, 1000);
        if (outcome.decision.allowLaunch || outcome.launchAttempted || outcome.result != null) {
            throw new AssertionError("production overload attempted launch on DENY");
        }
        if (mustNotExist.exists()) throw new AssertionError("DENY created a log file");
        System.out.println("PASS production overload DENY: no process started, launchAttempted=false, logCreated=false");
        System.out.println("GatedServiceRunnerProductionDenyTest: passed; no output file created");
    }
}
