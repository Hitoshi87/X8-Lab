package org.x8lab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Java mirror of tools/sm_runtime_gate.py's evidence policy (not a device probe). */
public final class RuntimeLaunchGate {
    private RuntimeLaunchGate() {}

    public enum State { PASS, FAIL, MISSING, NOT_RUN }
    public enum Evidence { RUNTIME, SYNTHETIC, TRIAL, STATIC, NONE }

    public static final class Capability {
        public final State state;
        public final Evidence evidence;

        public Capability(State state, Evidence evidence) {
            this.state = Objects.requireNonNull(state, "state");
            this.evidence = Objects.requireNonNull(evidence, "evidence");
        }

        public String stateName() { return state.name().toLowerCase(Locale.ROOT); }
        public String evidenceName() { return evidence.name().toLowerCase(Locale.ROOT); }
    }

    public static final class Requirement {
        public final String name;
        public final String meaning;
        public final Set<Evidence> allowed;

        Requirement(String name, String meaning, Set<Evidence> allowed) {
            this.name = name;
            this.meaning = meaning;
            this.allowed = Collections.unmodifiableSet(allowed);
        }
    }

    public static final class Blocker {
        public final String name;
        public final String reason;
        public final State state;
        public final Evidence evidence;

        Blocker(String name, String reason, State state, Evidence evidence) {
            this.name = name;
            this.reason = reason;
            this.state = state;
            this.evidence = evidence;
        }
    }

    public static final class Decision {
        public final boolean allowLaunch;
        public final int accepted;
        public final int total;
        public final List<String> acceptedNames;
        public final List<Blocker> blockers;

        Decision(int accepted, int total, List<String> acceptedNames, List<Blocker> blockers) {
            this.accepted = accepted;
            this.total = total;
            this.acceptedNames = Collections.unmodifiableList(acceptedNames);
            this.blockers = Collections.unmodifiableList(blockers);
            this.allowLaunch = blockers.isEmpty();
        }

        public String summary() {
            StringBuilder text = new StringBuilder(allowLaunch ? "ALLOW" : "DENY")
                    .append(" (").append(accepted).append('/').append(total).append(')');
            if (!blockers.isEmpty()) {
                text.append(" blockers=");
                for (int i = 0; i < blockers.size(); i++) {
                    if (i > 0) text.append(',');
                    text.append(blockers.get(i).name);
                }
            }
            return text.toString();
        }
    }

    private static Requirement requirement(String name, String meaning, Evidence... allowed) {
        return new Requirement(name, meaning, EnumSet.copyOf(Arrays.asList(allowed)));
    }

    private static final List<Requirement> REQUIREMENTS = Collections.unmodifiableList(Arrays.asList(
            requirement("binary_source_verified",
                    "Nguồn binary servicemanager đã xác minh theo chính sách provenance.",
                    Evidence.STATIC, Evidence.RUNTIME),
            requirement("elf_closure",
                    "DT_NEEDED/ABI closure tĩnh hoặc runtime đã được kiểm chứng.",
                    Evidence.STATIC, Evidence.RUNTIME),
            requirement("linker_config_accepted",
                    "Linker Android thực tế đã nạp/chấp nhận cấu hình cho tiến trình này.",
                    Evidence.RUNTIME),
            requirement("dev_binder_ready",
                    "Đường binder (/dev/binder hoặc binderfs tương đương) truy cập được lúc chạy.",
                    Evidence.RUNTIME),
            requirement("dev_kmsg_ready",
                    "/dev/kmsg mở/ghi theo quyền dịch vụ thực tế.", Evidence.RUNTIME),
            requirement("property_service_ready",
                    "Property service cần cho servicemanager hoạt động trong môi trường khách.",
                    Evidence.RUNTIME),
            requirement("service_identity_ready",
                    "UID/GID system/readproc (hoặc mô phỏng tương đương) đã được kiểm chứng.",
                    Evidence.RUNTIME),
            requirement("selinux_policy_ready",
                    "SELinux/domain chính sách cho dịch vụ đã được kiểm chứng lúc chạy.",
                    Evidence.RUNTIME),
            requirement("launch_harness_ready",
                    "Runner Android thực tế cho servicemanager đã chạy và dừng sạch.",
                    Evidence.RUNTIME)
    ));

    public static List<Requirement> requirements() { return REQUIREMENTS; }

    /** Literal dated snapshot matching tools/sm_runtime_gate.py REPOSITORY_BASELINE. */
    public static Map<String, Capability> repositoryBaseline() {
        Map<String, Capability> caps = new LinkedHashMap<>();
        caps.put("binary_source_verified", new Capability(State.MISSING, Evidence.NONE));
        caps.put("elf_closure", new Capability(State.PASS, Evidence.STATIC));
        caps.put("linker_config_accepted", new Capability(State.NOT_RUN, Evidence.TRIAL));
        caps.put("dev_binder_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        caps.put("dev_kmsg_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        caps.put("property_service_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        caps.put("service_identity_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        caps.put("selinux_policy_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        caps.put("launch_harness_ready", new Capability(State.NOT_RUN, Evidence.NONE));
        return caps;
    }

    public static Decision evaluate(Map<String, Capability> capabilities) {
        List<String> acceptedNames = new ArrayList<>();
        List<Blocker> blockers = new ArrayList<>();
        for (Requirement requirement : REQUIREMENTS) {
            Capability capability = capabilities == null ? null : capabilities.get(requirement.name);
            if (capability == null) {
                blockers.add(new Blocker(requirement.name, "missing capability record", null, null));
            } else if (capability.state != State.PASS) {
                blockers.add(new Blocker(requirement.name,
                        "state is " + capability.stateName() + ", not pass",
                        capability.state, capability.evidence));
            } else if (!requirement.allowed.contains(capability.evidence)) {
                StringBuilder needed = new StringBuilder();
                for (Evidence evidence : requirement.allowed) {
                    if (needed.length() > 0) needed.append(" or ");
                    needed.append(evidence.name().toLowerCase(Locale.ROOT));
                }
                blockers.add(new Blocker(requirement.name,
                        "evidence " + capability.evidenceName() + " is insufficient; need " + needed,
                        capability.state, capability.evidence));
            } else {
                acceptedNames.add(requirement.name);
            }
        }
        return new Decision(acceptedNames.size(), REQUIREMENTS.size(), acceptedNames, blockers);
    }
}
