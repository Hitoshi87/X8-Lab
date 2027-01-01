#!/usr/bin/env python3
"""Offline staging of verified com.android.runtime APEX contents into a trial overlay.

The input APEX is never modified. Outputs go only to a new directory under the
caller-supplied --out path. The APEX is matched against @runtime in pkb110.map;
the existing host `readimg` extracts its payload; only hashes recorded by the
map are accepted. This does not execute any ROM binary or validate a publisher
signature chain.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from typing import Dict, List, Tuple
import zipfile

# Android virtual path reconstructed by Firmware.extract -> path inside the
# extracted runtime APEX root. The runtime linker64 is included as well because
# staged /system/bin/linker64 is a symlink to its APEX target.
EXTRACTED = (
    ("system/bin/linker64", "bin/linker64"),
    ("system/lib64/libc.so", "lib64/bionic/libc.so"),
    ("system/lib64/libdl.so", "lib64/bionic/libdl.so"),
    ("system/lib64/libm.so", "lib64/bionic/libm.so"),
    ("system/lib64/libdl_android.so", "lib64/bionic/libdl_android.so"),
)


class StageError(Exception):
    pass


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_expected(map_path: Path) -> Tuple[Tuple[int, str], Dict[str, Tuple[int, str]]]:
    runtime = None
    files: Dict[str, Tuple[int, str]] = {}
    for line in map_path.read_text(encoding="ascii").splitlines():
        row = line.split(" ")
        if len(row) == 4 and row[0] == "file":
            value = (int(row[2]), row[3])
            if row[1] == "@runtime":
                runtime = value
            else:
                files[row[1]] = value
    if runtime is None:
        raise StageError("mapping has no @runtime record")
    for virtual, _ in EXTRACTED:
        if virtual not in files:
            raise StageError("mapping has no record for %s" % virtual)
    return runtime, files


def verify_extracted(runtime_root: Path, files: Dict[str, Tuple[int, str]]) -> List[Dict[str, object]]:
    if not runtime_root.is_dir():
        raise StageError("extracted runtime root not found: %s" % runtime_root)
    entries: List[Dict[str, object]] = []
    for virtual, relative in EXTRACTED:
        source = runtime_root / relative
        if not source.is_file() or source.is_symlink():
            raise StageError("extracted runtime file missing or not regular: %s" % source)
        size, expected = files[virtual]
        actual_size = source.stat().st_size
        actual_sha = sha256_file(source)
        if (actual_size, actual_sha) != (size, expected):
            raise StageError("extracted runtime hash mismatch for %s: size=%d sha256=%s" %
                             (virtual, actual_size, actual_sha))
        entries.append({
            "mapping": virtual,
            "extracted": str(source),
            "relative": relative,
            "size": actual_size,
            "sha256": actual_sha,
        })
    return entries


def stage_overlay(runtime_root: Path, map_path: Path, overlay_dir: Path) -> List[Dict[str, object]]:
    """Validate extracted files, then copy them to the APEX paths under overlay_dir."""
    if os.path.lexists(str(overlay_dir)):
        raise StageError("refusing to overwrite existing overlay: %s" % overlay_dir)
    _, files = read_expected(map_path)
    entries = verify_extracted(runtime_root, files)
    for entry in entries:
        relative = str(entry["relative"])
        virtual = "/apex/com.android.runtime/" + relative
        target = overlay_dir / "system" / virtual.lstrip("/")
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(str(entry["extracted"]), str(target))
        target.chmod(0o444)
        copied_sha = sha256_file(target)
        if copied_sha != entry["sha256"]:
            raise StageError("copy changed bytes for %s" % virtual)
        entry["virtual"] = virtual
        entry["overlay"] = str(target)
    return entries


def materialize(apex_path: Path, readimg_path: Path, map_path: Path, out_dir: Path) -> Dict[str, object]:
    """Run the existing host extractor on a fresh APEX and stage its needed content."""
    if os.path.lexists(str(out_dir)):
        raise StageError("refusing to reuse existing trial directory: %s" % out_dir)
    if not apex_path.is_file():
        raise StageError("runtime APEX not found: %s" % apex_path)
    if not readimg_path.is_file() or not os.access(str(readimg_path), os.X_OK):
        raise StageError("existing readimg executable not found: %s" % readimg_path)
    runtime_expected, _ = read_expected(map_path)
    apex_size = apex_path.stat().st_size
    apex_sha = sha256_file(apex_path)
    if (apex_size, apex_sha) != runtime_expected:
        raise StageError("runtime APEX does not match @runtime in mapping: size=%d sha256=%s" %
                         (apex_size, apex_sha))

    out_dir.mkdir(parents=True, exist_ok=False)
    work = out_dir / "work"
    work.mkdir()
    payload_path = work / "apex_payload.img"
    with zipfile.ZipFile(str(apex_path)) as archive:
        try:
            payload = archive.open("apex_payload.img")
        except KeyError:
            raise StageError("APEX has no apex_payload.img")
        with payload, payload_path.open("xb") as target:
            shutil.copyfileobj(payload, target, 1024 * 1024)
    payload_size = payload_path.stat().st_size
    payload_sha = sha256_file(payload_path)

    runtime_root = out_dir / "runtime-root"
    completed = subprocess.run(
        [str(readimg_path), str(payload_path), "", "", str(runtime_root)],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False,
    )
    readimg_output = completed.stdout.decode("utf-8", "replace").strip()
    if completed.returncode != 0:
        raise StageError("readimg failed with exit %d: %s" % (completed.returncode, readimg_output))

    overlay_dir = out_dir / "overlay"
    entries = stage_overlay(runtime_root, map_path, overlay_dir)
    manifest: Dict[str, object] = {
        "schema": 1,
        "kind": "x8lab-runtime-apex-overlay",
        "mode": "offline-read-only-input",
        "executed_rom_binary": False,
        "map": str(map_path),
        "apex": {"path": str(apex_path), "size": apex_size, "sha256": apex_sha},
        "payload": {"path": str(payload_path), "size": payload_size, "sha256": payload_sha},
        "readimg": {"path": str(readimg_path), "exit": completed.returncode, "output": readimg_output},
        "runtime_root": str(runtime_root),
        "overlay": str(overlay_dir),
        "files": entries,
    }
    report_path = out_dir / "runtime-overlay.json"
    report_path.write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    manifest["report"] = str(report_path)
    return manifest


def render(manifest: Dict[str, object]) -> str:
    lines = [
        "X8 Lab runtime APEX overlay staging (offline; no ROM binary executed)",
        "APEX: %s (%s bytes, sha256=%s) MATCH @runtime" % (
            manifest["apex"]["path"], manifest["apex"]["size"], manifest["apex"]["sha256"]),
        "Payload: %s bytes, sha256=%s" % (
            manifest["payload"]["size"], manifest["payload"]["sha256"]),
        "readimg: exit=%s, %s" % (manifest["readimg"]["exit"], manifest["readimg"]["output"]),
    ]
    for entry in manifest["files"]:
        lines.append("  STAGED %s <- %s (%s bytes)" % (
            entry["virtual"], entry["extracted"], entry["size"]))
    lines.append("Report: %s" % manifest.get("report"))
    lines.append("RESULT: verified runtime files staged under APEX virtual paths; no publisher-signature claim.")
    return "\n".join(lines)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apex", type=Path, required=True)
    parser.add_argument("--readimg", type=Path, required=True)
    parser.add_argument("--map", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True,
                        help="new, non-existing trial directory; nothing outside it is written")
    args = parser.parse_args(argv)
    try:
        manifest = materialize(args.apex, args.readimg, args.map, args.out)
    except (StageError, OSError, zipfile.BadZipFile) as error:
        print("runtime_overlay: %s" % error, file=sys.stderr)
        return 1
    print(render(manifest))
    return 0


if __name__ == "__main__":
    sys.exit(main())
