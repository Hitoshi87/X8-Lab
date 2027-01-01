#!/usr/bin/env python3
"""Static, read-only prerequisites audit for the staged Android servicemanager.

This does not load the binary, run a ROM program, talk to a device, or change
the staging tree. It parses ELF64 headers and the DT_NEEDED closure using only
the Python standard library, resolves files according to the known X8 staging
mounts, and records SHA-256 values so a result can be reproduced.

Exit status: 0 = static closure complete; 1 = prerequisites missing/invalid;
2 = bad invocation or unreadable staging root.
"""
import argparse
from collections import OrderedDict, deque
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import posixpath
import struct
import sys
from typing import Dict, List, Optional, Sequence, Tuple

ELF_MAGIC = b"\x7fELF"
ELFCLASS64 = 2
ELFDATA2LSB = 1
ET_DYN = 3
EM_ARM = 40
EM_AARCH64 = 183
PT_LOAD = 1
PT_DYNAMIC = 2
PT_INTERP = 3
DT_NULL = 0
DT_NEEDED = 1
DT_STRTAB = 5
DT_STRSZ = 10
DT_SONAME = 14
DT_RPATH = 15
DT_RUNPATH = 29
DT_FLAGS_1 = 0x6FFFFFFB
DF_1_PIE = 0x08000000

SERVICEMANAGER = "/system/bin/servicemanager"
# x8/system is an image rooted at "/"; the other images are mounted at the
# directory named after them (for example x8/vendor/lib64 is /vendor/lib64).
MOUNT_TREES = (
    ("/system_ext", "system_ext"),
    ("/product", "product"),
    ("/vendor", "vendor"),
    ("/odm", "odm"),
    ("/my_product", "my_product"),
    ("/my_region", "my_region"),
    ("/my_manifest", "my_manifest"),
    ("/my_stock", "my_stock"),
)
# The bootstrap linker is called out separately. A normal library is looked up
# in /system/lib64; the four core libraries shipped for early-boot binaries are
# also available in /system/lib/bootstrap when /system/lib64 holds an APEX
# symlink that cannot be followed in an unpacked staging tree.
# These are staging lookup candidates, not a claim that ld.config gives the
# service every one of them. /system/lib/bootstrap is checked specifically to
# detect the wrong-ABI (32-bit) fallback: a 64-bit service must not use it.
SEARCH_DIRS = ("/system/lib64", "/system/lib/bootstrap")
SERVICE_FILES = (
    "/system/etc/init/servicemanager.rc",
    "/system/etc/selinux/plat_service_contexts",
    "/system/etc/selinux/plat_sepolicy.cil",
    "/system/etc/vintf/manifest.xml",
    "/system/bin/bootstrap/linker64",
    "/system/bin/linker64",
    "/linkerconfig/ld.config.txt",
)


class AuditError(Exception):
    pass


class ElfError(ValueError):
    pass


def _cstring(blob: bytes, offset: int, what: str) -> str:
    if offset < 0 or offset >= len(blob):
        raise ElfError("%s string offset out of range: %d" % (what, offset))
    end = blob.find(b"\0", offset)
    if end < 0:
        raise ElfError("%s string is not NUL-terminated" % what)
    return blob[offset:end].decode("utf-8", "backslashreplace")


@dataclass(frozen=True)
class ElfInfo:
    elf_class: int
    little_endian: bool
    e_type: int
    machine: int
    entry: int
    interpreter: str
    needed: Tuple[str, ...]
    soname: str
    runpaths: Tuple[str, ...]
    flags_1: int
    max_load_align: int

    @property
    def architecture_ok(self) -> bool:
        return self.elf_class == ELFCLASS64 and self.little_endian and self.machine == EM_AARCH64

    @property
    def position_independent(self) -> bool:
        return self.e_type == ET_DYN and (bool(self.flags_1 & DF_1_PIE) or bool(self.interpreter))

    def as_dict(self) -> Dict[str, object]:
        return {
            "class": "ELF64" if self.elf_class == ELFCLASS64 else str(self.elf_class),
            "little_endian": self.little_endian,
            "e_type": self.e_type,
            "type": "ET_DYN" if self.e_type == ET_DYN else "0x%x" % self.e_type,
            "machine": self.machine,
            "architecture": "AArch64" if self.machine == EM_AARCH64 else "0x%x" % self.machine,
            "entry": "0x%x" % self.entry,
            "interpreter": self.interpreter,
            "needed": list(self.needed),
            "soname": self.soname,
            "runpaths": list(self.runpaths),
            "flags_1": "0x%x" % self.flags_1,
            "position_independent": self.position_independent,
            "max_load_align": "0x%x" % self.max_load_align,
        }


def parse_elf64_blob(data: bytes, name: str = "<memory>") -> ElfInfo:
    """Read the subset of ELF64 needed to describe a launch closure."""
    if len(data) < 64 or data[:4] != ELF_MAGIC:
        raise ElfError("%s: not an ELF file" % name)
    elf_class = data[4]
    little_endian = data[5] == ELFDATA2LSB
    if elf_class != ELFCLASS64 or not little_endian:
        raise ElfError("%s: expected ELF64 little-endian" % name)
    header = struct.unpack_from("<16sHHIQQQIHHHHHH", data, 0)
    (_, e_type, machine, version, entry, phoff, shoff, flags, ehsize,
     phentsize, phnum, shentsize, shnum, shstrndx) = header
    if version != 1 or ehsize != 64 or phentsize != 56 or phnum == 0:
        raise ElfError("%s: unsupported ELF64 header layout" % name)
    if phnum > 4096 or phoff + phnum * phentsize > len(data):
        raise ElfError("%s: program header table is outside the file" % name)

    load_segments = []
    interpreter = ""
    dynamic = None
    max_load_align = 0
    for index in range(phnum):
        (p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align) = \
            struct.unpack_from("<IIQQQQQQ", data, phoff + index * phentsize)
        if p_type == PT_LOAD:
            if p_filesz and p_offset + p_filesz > len(data):
                raise ElfError("%s: PT_LOAD extends past the file" % name)
            load_segments.append((p_vaddr, p_offset, p_filesz))
            max_load_align = max(max_load_align, p_align)
        elif p_type == PT_INTERP:
            if p_offset + p_filesz > len(data) or p_filesz == 0:
                raise ElfError("%s: invalid PT_INTERP" % name)
            interpreter = _cstring(data[p_offset:p_offset + p_filesz], 0, "PT_INTERP")
        elif p_type == PT_DYNAMIC:
            if p_offset + p_filesz > len(data):
                raise ElfError("%s: PT_DYNAMIC extends past the file" % name)
            dynamic = (p_offset, p_filesz)

    def vaddr_to_offset(address: int, size: int, what: str) -> int:
        for vaddr, offset, filesz in load_segments:
            if vaddr <= address and address + size <= vaddr + filesz:
                return offset + address - vaddr
        raise ElfError("%s: %s virtual address 0x%x is not file-backed" % (name, what, address))

    needed_values: List[int] = []
    soname_value = None
    runpath_values: List[int] = []
    rpath_values: List[int] = []
    strtab_address = None
    strtab_size = None
    flags_1 = 0
    if dynamic is not None:
        dyn_offset, dyn_size = dynamic
        stopped = False
        for pos in range(dyn_offset, dyn_offset + dyn_size - 15, 16):
            tag, value = struct.unpack_from("<qQ", data, pos)
            if tag == DT_NULL:
                stopped = True
                break
            if tag == DT_NEEDED:
                needed_values.append(value)
            elif tag == DT_SONAME:
                soname_value = value
            elif tag == DT_RUNPATH:
                runpath_values.append(value)
            elif tag == DT_RPATH:
                rpath_values.append(value)
            elif tag == DT_STRTAB:
                strtab_address = value
            elif tag == DT_STRSZ:
                strtab_size = value
            elif tag == DT_FLAGS_1:
                flags_1 = value
        if not stopped and dyn_size >= 16:
            raise ElfError("%s: PT_DYNAMIC has no DT_NULL terminator" % name)

    def dynamic_string(value: int, what: str) -> str:
        if strtab_address is None or strtab_size is None:
            raise ElfError("%s: %s without DT_STRTAB/DT_STRSZ" % (name, what))
        string_offset = vaddr_to_offset(strtab_address, strtab_size, "DT_STRTAB")
        return _cstring(data[string_offset:string_offset + strtab_size], value, what)

    needed = tuple(dict.fromkeys(dynamic_string(v, "DT_NEEDED") for v in needed_values))
    soname = dynamic_string(soname_value, "DT_SONAME") if soname_value is not None else ""
    paths: List[str] = []
    for value in runpath_values + rpath_values:
        for item in dynamic_string(value, "DT_RUNPATH/DT_RPATH").split(":"):
            if item and item not in paths:
                paths.append(item)

    return ElfInfo(
        elf_class=elf_class,
        little_endian=little_endian,
        e_type=e_type,
        machine=machine,
        entry=entry,
        interpreter=interpreter,
        needed=needed,
        soname=soname,
        runpaths=tuple(paths),
        flags_1=flags_1,
        max_load_align=max_load_align,
    )


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


class Stage:
    """Resolve Android paths against a dump.erofs staging directory, read-only."""

    def __init__(self, root: Path, overlay: Optional[Path] = None):
        if not root.is_dir():
            raise AuditError("staging directory not found: %s" % root)
        if overlay is not None and not overlay.is_dir():
            raise AuditError("overlay directory not found: %s" % overlay)
        self.root = root
        self.overlay = overlay
        self.mounts = dict(MOUNT_TREES)

    @staticmethod
    def normalize(virtual: str) -> str:
        if not virtual.startswith("/"):
            raise AuditError("Android path is not absolute: %s" % virtual)
        normalized = posixpath.normpath(virtual)
        if not normalized.startswith("/"):
            raise AuditError("Android path escaped the staging root: %s" % virtual)
        return normalized

    def physical(self, virtual: str) -> Path:
        virtual = self.normalize(virtual)
        for prefix, tree in sorted(self.mounts.items(), key=lambda item: len(item[0]), reverse=True):
            if virtual == prefix or virtual.startswith(prefix + "/"):
                relative = virtual[len(prefix):].lstrip("/")
                candidates = [self.root / tree / relative]
                if self.overlay is not None:
                    candidates.insert(0, self.overlay / tree / relative)
                for candidate in candidates:
                    if os.path.lexists(str(candidate)):
                        return candidate
                return candidates[-1]
        # Paths outside a named partition (for example /apex or /linkerconfig)
        # belong to the root filesystem from x8/system.
        relative = virtual.lstrip("/")
        candidates = [self.root / "system" / relative]
        if self.overlay is not None:
            candidates.insert(0, self.overlay / "system" / relative)
        for candidate in candidates:
            if os.path.lexists(str(candidate)):
                return candidate
        return candidates[-1]

    def resolve(self, virtual: str, depth: int = 0) -> Dict[str, object]:
        if depth > 12:
            return {"status": "symlink-loop", "virtual": virtual}
        virtual = self.normalize(virtual)
        physical = self.physical(virtual)
        if not os.path.lexists(str(physical)):
            return {"status": "missing", "virtual": virtual, "physical": str(physical)}
        if os.path.islink(str(physical)):
            target = os.readlink(str(physical))
            next_virtual = target if target.startswith("/") else posixpath.normpath(
                posixpath.join(posixpath.dirname(virtual), target))
            resolved = dict(self.resolve(next_virtual, depth + 1))
            resolved["symlink_virtual"] = virtual
            resolved["symlink_physical"] = str(physical)
            resolved["symlink_target"] = target
            return resolved
        if physical.is_file():
            return {"status": "file", "virtual": virtual, "physical": str(physical)}
        return {"status": "not-a-file", "virtual": virtual, "physical": str(physical)}


def _read_elf(path: Path, label: str) -> Tuple[ElfInfo, str]:
    try:
        data = path.read_bytes()
    except OSError as error:
        raise ElfError("%s: cannot read %s: %s" % (label, path, error))
    return parse_elf64_blob(data, label), hashlib.sha256(data).hexdigest()


def _abi_summary(data: bytes) -> Dict[str, object]:
    """Describe a candidate that cannot be parsed as ELF64 little-endian."""
    summary: Dict[str, object] = {"sha256": hashlib.sha256(data).hexdigest()}
    if len(data) < 20 or data[:4] != ELF_MAGIC:
        summary["error"] = "not an ELF file"
        return summary
    classes = {1: "ELF32", 2: "ELF64"}
    machines = {40: "ARM", 62: "x86-64", 183: "AArch64"}
    byte_order = "<" if data[5] == 1 else ">"
    machine = struct.unpack_from(byte_order + "H", data, 18)[0]
    summary.update({
        "class": classes.get(data[4], str(data[4])),
        "little_endian": data[5] == 1,
        "machine": machine,
        "architecture": machines.get(machine, "0x%x" % machine),
    })
    return summary


def audit(stage_root: Path, binary: str = SERVICEMANAGER,
          search_dirs: Sequence[str] = SEARCH_DIRS,
          overlay_root: Optional[Path] = None) -> Dict[str, object]:
    """Return a JSON-serialisable static closure report. Performs no execution."""
    stage = Stage(stage_root, overlay_root)
    report: Dict[str, object] = {
        "schema": 1,
        "kind": "x8lab-servicemanager-static-audit",
        "mode": "static-read-only",
        "executed_rom_binary": False,
        "stage": str(stage_root),
        "overlay": str(overlay_root) if overlay_root is not None else None,
        "binary_path": binary,
        "search_path": list(search_dirs),
        "ok": False,
        "errors": [],
        "dangling_links": [],
        "missing": [],
        "invalid_candidates": [],
        "resolved": [],
        "service_files": [],
    }
    errors: List[str] = report["errors"]  # type: ignore[assignment]
    binary_resolution = stage.resolve(binary)
    entry: Dict[str, object] = dict(binary_resolution)
    report["binary"] = entry
    if binary_resolution.get("status") != "file":
        errors.append("servicemanager entry is not a regular file: %s (%s)" %
                      (binary_resolution.get("status"), binary_resolution.get("virtual")))
        return report
    try:
        binary_info, binary_sha = _read_elf(Path(str(binary_resolution["physical"])), binary)
    except ElfError as error:
        errors.append(str(error))
        return report
    entry["sha256"] = binary_sha
    entry["elf"] = binary_info.as_dict()
    if not binary_info.architecture_ok:
        errors.append("servicemanager is not ELF64 little-endian AArch64")
    if binary_info.e_type != ET_DYN or not binary_info.interpreter:
        errors.append("servicemanager is not an interpreter-backed PIE")

    interpreter = binary_info.interpreter
    interpreter_entry: Dict[str, object] = {"path": interpreter}
    report["interpreter"] = interpreter_entry
    if not interpreter:
        errors.append("servicemanager has no PT_INTERP")
    else:
        interpreter_resolution = stage.resolve(interpreter)
        interpreter_entry.update(interpreter_resolution)
        if interpreter_resolution.get("status") != "file":
            errors.append("servicemanager interpreter is not a regular file: %s" % interpreter)
        else:
            try:
                interpreter_info, interpreter_sha = _read_elf(
                    Path(str(interpreter_resolution["physical"])), interpreter)
                interpreter_entry["sha256"] = interpreter_sha
                interpreter_entry["elf"] = interpreter_info.as_dict()
                if not interpreter_info.architecture_ok:
                    errors.append("servicemanager interpreter is not ELF64 little-endian AArch64")
            except ElfError as error:
                errors.append(str(error))

    requesters: "OrderedDict[str, List[str]]" = OrderedDict()
    queue = deque()
    for dependency in binary_info.needed:
        requesters.setdefault(dependency, []).append(binary)
        queue.append(dependency)

    visited_names = set()
    dangling_seen = set()
    while queue:
        name = queue.popleft()
        if name in visited_names:
            continue
        visited_names.add(name)
        attempts = []
        found = None
        found_info = None
        found_sha = None
        for directory in search_dirs:
            candidate = posixpath.join(directory, name)
            resolution = stage.resolve(candidate)
            attempts.append(dict(resolution))
            if resolution.get("status") == "file":
                physical = str(resolution["physical"])
                try:
                    candidate_data = Path(physical).read_bytes()
                except OSError as error:
                    report["invalid_candidates"].append({
                        "name": name,
                        "virtual": resolution.get("virtual"),
                        "physical": physical,
                        "requested_by": requesters.get(name, []),
                        "error": str(error),
                    })
                    continue
                candidate_sha = hashlib.sha256(candidate_data).hexdigest()
                try:
                    candidate_info = parse_elf64_blob(candidate_data, name)
                except ElfError as error:
                    report["invalid_candidates"].append({
                        "name": name,
                        "virtual": resolution.get("virtual"),
                        "physical": physical,
                        "requested_by": requesters.get(name, []),
                        "error": str(error),
                        **_abi_summary(candidate_data),
                    })
                    continue
                if not candidate_info.architecture_ok:
                    report["invalid_candidates"].append({
                        "name": name,
                        "virtual": resolution.get("virtual"),
                        "physical": physical,
                        "requested_by": requesters.get(name, []),
                        "error": "wrong ABI for a 64-bit AArch64 binary",
                        "sha256": candidate_sha,
                        "elf": candidate_info.as_dict(),
                    })
                    continue
                found = resolution
                found_info = candidate_info
                found_sha = candidate_sha
                break
            if resolution.get("status") in ("missing", "not-a-file", "symlink-loop") and (
                    resolution.get("symlink_virtual") or resolution.get("symlink_target")):
                key = (resolution.get("symlink_virtual"), resolution.get("symlink_target"))
                if key not in dangling_seen:
                    dangling_seen.add(key)
                    report["dangling_links"].append({
                        "virtual": resolution.get("symlink_virtual"),
                        "target": resolution.get("symlink_target"),
                        "resolved_status": resolution.get("status"),
                        "resolved_virtual": resolution.get("virtual"),
                    })
        if found is None or found_info is None or found_sha is None:
            report["missing"].append({
                "name": name,
                "requested_by": requesters.get(name, []),
                "attempts": attempts,
            })
            continue
        physical = str(found["physical"])
        report["resolved"].append({
            "name": name,
            "virtual": found.get("virtual"),
            "physical": physical,
            "symlink_virtual": found.get("symlink_virtual"),
            "symlink_target": found.get("symlink_target"),
            "sha256": found_sha,
            "requested_by": requesters.get(name, []),
            "elf": found_info.as_dict(),
        })
        for dependency in found_info.needed:
            requesters.setdefault(dependency, []).append(name)
            if dependency not in visited_names:
                queue.append(dependency)

    for path in SERVICE_FILES:
        resolution = stage.resolve(path)
        item: Dict[str, object] = {"path": path, "status": resolution.get("status")}
        if resolution.get("status") == "file":
            physical = Path(str(resolution["physical"]))
            item["size"] = physical.stat().st_size
            item["physical"] = str(physical)
        if resolution.get("symlink_target"):
            item["target"] = resolution.get("symlink_target")
        report["service_files"].append(item)

    report["ok"] = not errors and not report["missing"]
    return report


def render(report: Dict[str, object]) -> str:
    lines = [
        "X8 Lab servicemanager prerequisites audit (static/read-only; no ROM binary executed)",
        "Stage: %s" % report.get("stage"),
        "Entry: %s" % report.get("binary_path"),
    ]
    if report.get("overlay"):
        lines.insert(2, "Overlay: %s" % report.get("overlay"))
    binary = report.get("binary", {})
    if isinstance(binary, dict) and "elf" in binary:
        elf = binary["elf"]
        lines.append("  status=%s sha256=%s" % (binary.get("status"), binary.get("sha256")))
        lines.append("  %s %s %s interpreter=%s" % (
            elf.get("class"), elf.get("architecture"), elf.get("type"), elf.get("interpreter") or "(none)"))
    else:
        lines.append("  entry unresolved")
    interpreter = report.get("interpreter", {})
    if isinstance(interpreter, dict) and interpreter:
        lines.append("Interpreter: %s status=%s sha256=%s" % (
            interpreter.get("path"), interpreter.get("status"), interpreter.get("sha256", "-")))
    lines.append("Search directories: %s" % ":".join(report.get("search_path", [])))
    resolved = report.get("resolved", [])
    lines.append("Resolved DT_NEEDED closure: %d libraries" % len(resolved))
    for library in resolved:
        via = library.get("symlink_virtual")
        extra = " (via %s)" % via if via else ""
        lines.append("  OK   %-24s -> %s%s" % (library["name"], library["virtual"], extra))
    missing = report.get("missing", [])
    if missing:
        lines.append("Missing libraries: %d" % len(missing))
        for item in missing:
            lines.append("  MISS %-24s requested by %s" % (
                item["name"], ", ".join(item["requested_by"])))
    else:
        lines.append("Missing libraries: 0")
    invalid = report.get("invalid_candidates", [])
    if invalid:
        lines.append("Wrong-ABI/invalid staging candidates: %d" % len(invalid))
        for item in invalid:
            abi = " ".join(str(item[key]) for key in ("class", "architecture") if key in item)
            lines.append("  BAD  %-24s %s%s sha256=%s" % (
                item["name"], item["virtual"], (" [" + abi + "]") if abi else "",
                item.get("sha256", "-")))
    dangling = report.get("dangling_links", [])
    if dangling:
        lines.append("Dangling staging symlinks encountered: %d" % len(dangling))
        for item in dangling:
            lines.append("  LINK %s -> %s (%s)" % (
                item["virtual"], item["target"], item["resolved_virtual"]))
    lines.append("Service files (presence only):")
    for item in report.get("service_files", []):
        detail = str(item["status"])
        if "size" in item:
            detail += " (%s bytes)" % item["size"]
        if "target" in item:
            detail += " -> %s" % item["target"]
        lines.append("  %-12s %s" % (item["path"], detail))
    for error in report.get("errors", []):
        lines.append("ERROR: %s" % error)
    if report.get("ok"):
        lines.append("RESULT: static DT_NEEDED closure complete. NOT a runtime or device test.")
    else:
        lines.append("RESULT: prerequisites missing/invalid. Static audit only; no runtime claim.")
    return "\n".join(lines)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stage", type=Path, required=True,
                        help="X8 staging directory containing system, vendor, ... trees")
    parser.add_argument("--overlay", type=Path,
                        help="optional separate overlay with the same tree layout; base is never modified")
    parser.add_argument("--json", type=Path, help="also write the complete report as JSON")
    args = parser.parse_args(argv)
    try:
        report = audit(args.stage, overlay_root=args.overlay)
    except (AuditError, OSError) as error:
        print("servicemanager_audit: %s" % error, file=sys.stderr)
        return 2
    print(render(report))
    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(json.dumps(report, indent=2, ensure_ascii=False, sort_keys=True) + "\n",
                             encoding="utf-8")
        print("JSON report: %s" % args.json)
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
