#!/usr/bin/env python3
"""Fail-closed runtime readiness gate for a future servicemanager launch.

This is an evidence-policy checker, not a launcher and not a device probe. It
refuses to allow launch unless runtime-only prerequisites carry runtime
evidence. Static ELF audit, a hand-written linker-config trial and prior
synthetic process tests can never satisfy those runtime-only slots.
"""
import argparse
import json
import sys

VALID_STATES = {"pass", "fail", "missing", "not_run"}
VALID_EVIDENCE = {"runtime", "synthetic", "trial", "static", "none"}

# (name, permitted evidence kinds, meaning). Runtime-only capabilities require
# actual execution evidence; static/synthetic/trial runs are deliberately
# insufficient for them.
REQUIRED = (
    ("binary_source_verified", {"static", "runtime"},
     "Nguồn binary servicemanager đã xác minh theo chính sách provenance."),
    ("elf_closure", {"static", "runtime"},
     "DT_NEEDED/ABI closure tĩnh hoặc runtime đã được kiểm chứng."),
    ("linker_config_accepted", {"runtime"},
     "Linker Android thực tế đã nạp/chấp nhận cấu hình cho tiến trình này."),
    ("dev_binder_ready", {"runtime"},
     "Đường binder (/dev/binder hoặc binderfs tương đương) truy cập được lúc chạy."),
    ("dev_kmsg_ready", {"runtime"},
     "/dev/kmsg mở/ghi theo quyền dịch vụ thực tế."),
    ("property_service_ready", {"runtime"},
     "Property service cần cho servicemanager hoạt động trong môi trường khách."),
    ("service_identity_ready", {"runtime"},
     "UID/GID system/readproc (hoặc mô phỏng tương đương) đã được kiểm chứng."),
    ("selinux_policy_ready", {"runtime"},
     "SELinux/domain chính sách cho dịch vụ đã được kiểm chứng lúc chạy."),
    ("launch_harness_ready", {"runtime"},
     "Runner Android thực tế cho servicemanager đã chạy và dừng sạch."),
)

# Snapshot after provenance work on 2026-12-31. This is deliberately a literal
# evidence baseline, not an auto-probe: the tool must not inspect a device or
# claim runtime facts by itself.
REPOSITORY_BASELINE = {
    "binary_source_verified": {"state": "missing", "evidence": "none"},
    "elf_closure": {"state": "pass", "evidence": "static"},
    "linker_config_accepted": {"state": "not_run", "evidence": "trial"},
    "dev_binder_ready": {"state": "not_run", "evidence": "none"},
    "dev_kmsg_ready": {"state": "not_run", "evidence": "none"},
    "property_service_ready": {"state": "not_run", "evidence": "none"},
    "service_identity_ready": {"state": "not_run", "evidence": "none"},
    "selinux_policy_ready": {"state": "not_run", "evidence": "none"},
    "launch_harness_ready": {"state": "not_run", "evidence": "none"},
}


def evaluate(capabilities):
    checks = []
    blockers = []
    for name, allowed, meaning in REQUIRED:
        record = capabilities.get(name) if isinstance(capabilities, dict) else None
        check = {
            "name": name,
            "meaning": meaning,
            "allowed_evidence": sorted(allowed),
            "accepted": False,
            "state": None,
            "evidence": None,
            "reason": "",
        }
        if not isinstance(record, dict):
            check["reason"] = "missing capability record"
        else:
            state = record.get("state")
            evidence = record.get("evidence")
            check["state"] = state
            check["evidence"] = evidence
            if state not in VALID_STATES or evidence not in VALID_EVIDENCE:
                check["reason"] = "invalid state or evidence value"
            elif state != "pass":
                check["reason"] = "state is %s, not pass" % state
            elif evidence not in allowed:
                check["reason"] = "evidence %s is insufficient; need %s" % (
                    evidence, " or ".join(sorted(allowed)))
            else:
                check["accepted"] = True
                check["reason"] = "accepted"
        checks.append(check)
        if not check["accepted"]:
            blockers.append({"name": name, "reason": check["reason"],
                             "state": check["state"], "evidence": check["evidence"]})
    allow = not blockers
    return {
        "schema": 1,
        "kind": "x8lab-servicemanager-runtime-gate",
        "decision": "ALLOW" if allow else "DENY",
        "allow_launch": allow,
        "requirements": len(REQUIRED),
        "accepted": len(REQUIRED) - len(blockers),
        "blockers": blockers,
        "checks": checks,
        "limits": [
            "policy/evaluator only; no device, ROM binary, network or filesystem access",
            "baseline is a dated literal snapshot, not an automatic runtime probe",
            "ALLOW on a synthetic input fixture is not evidence that Android ran servicemanager",
        ],
    }


def render(result):
    lines = [
        "X8 Lab servicemanager runtime gate (evidence policy only; no runtime action)",
        "Decision: %s (%d/%d requirements accepted)" % (
            result["decision"], result["accepted"], result["requirements"]),
    ]
    for check in result["checks"]:
        mark = "OK" if check["accepted"] else "BLOCK"
        lines.append("  %-5s %-28s state=%s evidence=%s :: %s" % (
            mark, check["name"], check["state"], check["evidence"], check["reason"]))
    if result["blockers"]:
        lines.append("Blockers: " + ", ".join(item["name"] for item in result["blockers"]))
    lines.append("RESULT: " + ("would allow launch prerequisites" if result["allow_launch"]
                               else "launch is blocked; do not treat static/synthetic/trial evidence as runtime"))
    return "\n".join(lines)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--input", help="JSON file path or - for stdin with a top-level capabilities object")
    group.add_argument("--repository-baseline", action="store_true",
                       help="evaluate the dated repository evidence snapshot; does not probe anything")
    args = parser.parse_args(argv)
    if args.repository_baseline:
        capabilities = REPOSITORY_BASELINE
    else:
        try:
            if args.input == "-":
                payload = json.load(sys.stdin)
            else:
                with open(args.input, "r", encoding="utf-8") as stream:
                    payload = json.load(stream)
            if not isinstance(payload, dict) or not isinstance(payload.get("capabilities"), dict):
                raise ValueError("top-level JSON object must contain a capabilities object")
            capabilities = payload["capabilities"]
        except (OSError, ValueError, json.JSONDecodeError) as error:
            print("sm_runtime_gate: invalid input: %s" % error, file=sys.stderr)
            return 2
    result = evaluate(capabilities)
    print(render(result))
    return 0 if result["allow_launch"] else 1


if __name__ == "__main__":
    sys.exit(main())
