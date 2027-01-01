"""Produce a data-only index for one audited OTA, not a general EROFS parser."""
import argparse
import io
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from ota import PROFILE, SIZE, check, extract, manifest, sha


def dump(image, name, mode):
    return subprocess.check_output(['dump.erofs', mode, '--path=' + name, str(image)])


def apex_slices(apex, data):
    # The APK stores its ext4 image uncompressed and aligned. Index nonzero
    # blocks by content. The finished file hashes catch any reconstruction error.
    block = 4096
    positions = {apex[i:i + block]: i for i in range(0, len(apex), block)}
    spans = []
    for i in range(0, len(data), block):
        page = data[i:i + block]
        if not any(page):
            continue
        start = positions[page] if len(page) == block else apex.find(page)
        check(start >= 0, 'APEX content is not directly addressable')
        if spans and spans[-1][0] + spans[-1][2] == i and spans[-1][1] + spans[-1][2] == start:
            spans[-1][2] += len(page)
        else:
            spans.append([i, start, len(page)])
    return spans


def generate(ota, reader):
    check(ota.stat().st_size == SIZE, 'Wrong OTA size')
    with ota.open('rb') as src:
        check(sha(src.read(294652)) == '4513871bdbdc4a3feca5a06513b8e915a5e2c5fd4a48d119e968ca6f97725750',
              'Wrong A.90 header or manifest')
    work = ota.parent / 'images'
    with ota.open('rb') as src:
        parts = manifest(src)
        for name in ['system', 'my_manifest']:
            extract(src, parts[name], work / (name + '.img'))
    chunks, files = {}, []
    # Positions in the virtual concatenation of the two partitions.
    skew = {'system': 0, 'my_manifest': parts['system'][0]}

    def index(part, src_name, target):
        image = work / (part + '.img')
        raw = dump(image, src_name, '--cat')
        lines = dump(image, src_name, '-e').decode()
        files.append(f'file {target} {len(raw)} {sha(raw)}')
        total = 0
        with image.open('rb') as stream:
            for line in lines.splitlines():
                if not re.match(r'^\s*\d+:', line):
                    continue
                _, dst, _, num, start, _, stored = map(int, re.findall(r'\d+', line))
                check(dst == total, 'Non-contiguous logical extents')
                total += num
                stream.seek(start)
                same = num <= stored and stream.read(num) == raw[dst:dst + num]
                files.append(f'{"raw" if same else "lz4"} {dst} {num} {skew[part]+start} {stored}')
                for kind, offset, count, digest, locations in parts[part][2]:
                    for pos, length in locations:
                        if pos < start + stored and start < pos + length:
                            check(kind == 8 and len(locations) == 1, 'Need contiguous REPLACE_XZ')
                            chunks[offset] = f'chunk {skew[part]+pos} {offset} {count} {length} {digest}'
        check(total == len(raw), 'Incomplete EROFS mapping')
        files.append("end")
        return raw

    index('system', '/system/build.prop', 'system/build.prop')
    index('my_manifest', '/build.prop', 'my_manifest/build.prop')
    index('system', '/system/bin/sh', 'system/bin/sh')
    apex = index('system', '/system/apex/com.android.runtime.apex', '@runtime')
    # Keep the verified runtime APEX itself in the probe root. Firmware.java
    # copies these bytes from the already-decoded @runtime buffer; no extra OTA
    # chunks are needed, so existing compact .x8 inputs remain valid.
    files.extend([
        f'file system/apex/com.android.runtime.apex {len(apex)} {sha(apex)}',
        f'copy 0 0 {len(apex)}',
        'end',
    ])
    with tempfile.TemporaryDirectory() as tmp:
        image = Path(tmp) / 'runtime.img'
        root = Path(tmp) / 'root'
        with zipfile.ZipFile(io.BytesIO(apex)) as arc:
            image.write_bytes(arc.read('apex_payload.img'))
        # Standalone Droidmony 'image.cc' CLI. Only the nested ext4 is passed to it.
        subprocess.run([str(reader.resolve()), str(image), '', '', str(root)], check=True)
        for src_name, dest in [('bin/linker64', 'system/bin/linker64')] + [
            ('lib64/bionic/' + name, 'system/lib64/' + name)
            for name in ('libc.so', 'libdl.so', 'libm.so', 'libdl_android.so')
        ]:
            data = (root / src_name).read_bytes()
            check(data.startswith(b'\x7fELF\x02\x01') and data[18:20] == b'\xb7\0', 'Not ARM64 ELF')
            files.append(f'file {dest} {len(data)} {sha(data)}')
            for dest_pos, apex_pos, n in apex_slices(apex, data):
                files.append(f'copy {dest_pos} {apex_pos} {n}')
            files.append("end")
    entries = [chunks[offset] for offset in sorted(chunks)]
    PROFILE.write_text('\n'.join([f'ota {SIZE}', *entries, *files]) + '\n')
    print(f'{len(chunks)} XZ blocks indexed in {PROFILE}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('ota', type=Path)
    parser.add_argument('image_reader', type=Path)
    args = parser.parse_args()
    generate(args.ota, args.image_reader)
