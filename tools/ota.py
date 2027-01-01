"""Read the pinned Find X8 full OTA. Never mount or flash partitions."""
import argparse
import bz2
import hashlib
import lzma
from pathlib import Path
import struct
import zipfile

PROFILE = Path(__file__).resolve().parents[1] / "app/src/main/assets/pkb110.map"
SIZE = 8212243836
ZIP_SHA = "314bbbd4f7de8c8505f05c0f71f19b58875a4415b666500dadd4c8026343210a"
MAGIC = b'X8LAB01\n'
ALLOWED = {'system', 'system_ext', 'product', 'vendor', 'odm', 'my_manifest',
           'my_stock', 'my_product', 'my_region', 'my_heytap', 'my_carrier'}


def check(ok, why):
    if not ok:
        raise ValueError(why)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def verify_zip(path):
    check(path.stat().st_size == SIZE, "Expected PKB110 CN A.90 full OTA")
    digest = hashlib.sha256()
    with path.open('rb') as src:
        for block in iter(lambda: src.read(4 << 20), b''):
            digest.update(block)
    check(digest.hexdigest() == ZIP_SHA, "OTA SHA-256 mismatch")


def fields(buf):
    """Subset of protobuf wire format for update_engine/update_metadata.proto."""
    pos = 0

    def varint():
        nonlocal pos
        value = 0
        for bit in range(0, 64, 7):
            check(pos < len(buf), 'Truncated varint')
            byte = buf[pos]
            pos += 1
            value |= (byte & 127) << bit
            if byte < 128:
                return value
        raise ValueError('Invalid varint')

    while pos < len(buf):
        tag = varint()
        field, kind = tag >> 3, tag & 7
        check(field and kind in (0, 1, 2, 5), 'Unknown wire type')
        if kind == 0:
            yield field, varint()
        else:
            size = varint() if kind == 2 else (4 if kind == 5 else 8)
            check(pos + size <= len(buf), 'Truncated field')
            yield field, buf[pos:pos + size]
            pos += size


def manifest(src):
    with zipfile.ZipFile(src) as archive:
        metadata = archive.read('META-INF/com/android/metadata').decode().splitlines()
        check('product_name=PKB110' in metadata and 'ota-type=AB' in metadata, 'Wrong OTA')
        item = archive.getinfo('payload.bin')
        check(item.compress_type == 0, 'Need stored payload.bin')
        src.seek(item.header_offset + 26)
        name, extra = struct.unpack('<HH', src.read(4))
        src.seek(name + extra, 1)
        magic, version, length, signature = struct.unpack('>4sQQI', src.read(24))
        check(magic == b'CrAU' and version == 2 and length < 16 << 20, 'Unsupported payload')
        raw = src.read(length)
        base = src.tell() + signature
        block_size = dict(fields(raw)).get(3, 4096)
        parts = {}
        for k, value in fields(raw):
            if k != 13:
                continue
            part = dict(fields(value))
            name = part[1].decode('ascii')
            info = dict(fields(part[7]))
            check(6 not in part and name not in parts, 'Delta or duplicate partition')
            ops = []
            for field, data in fields(value):
                if field != 8:
                    continue
                op = dict(fields(data))
                locations = []
                for n, extent in fields(data):
                    if n == 6:
                        e = dict(fields(extent))
                        locations.append((e[1] * block_size, e[2] * block_size))
                ops.append((op[1], base + op.get(2, 0), op.get(3, 0),
                            op.get(8, b'').hex(), locations))
            parts[name] = (info[1], info[2].hex(), ops)
        return parts


def extract(src, part, path):
    size, expected, operations = part
    if path.exists():
        with path.open('rb') as f:
            check(file_hash(f) == expected, 'Refusing to overwrite ' + str(path))
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_suffix('.img.part')
    with temp.open('w+b') as out:
        out.truncate(size)
        for kind, offset, count, digest, locations in operations:
            check(kind in (0, 1, 6, 8), 'Unsupported operation ' + str(kind))
            if kind == 6:
                continue  # ZERO, already a fresh sparse file
            src.seek(offset)
            block = src.read(count)
            check(sha(block) == digest, 'Corrupt OTA operation')
            if kind == 8:
                block = lzma.decompress(block)
            elif kind == 1:
                block = bz2.decompress(block)
            for start, length in locations:
                check(start + length <= size and length <= len(block), 'Invalid extent')
                out.seek(start)
                out.write(block[:length])
                block = block[length:]
            check(not block, 'Extra operation data')
        out.seek(0)
        check(file_hash(out) == expected, 'Partition hash mismatch')
    temp.replace(path)


def file_hash(stream):
    digest = hashlib.sha256()
    for block in iter(lambda: stream.read(4 << 20), b''):
        digest.update(block)
    return digest.hexdigest()


def pack(src, target):
    """Local transport only. Contains OPPO files. Do not distribute."""
    with target.open('xb') as out:
        out.write(MAGIC)
        for line in PROFILE.read_text().splitlines():
            if line.startswith('chunk '):
                _, _, offset, count, _, digest = line.split()
                src.seek(int(offset))
                data = src.read(int(count))
                check(sha(data) == digest, 'Bad block')
                out.write(data)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('ota', type=Path)
    cli.add_argument('--extract', choices=sorted(ALLOWED), nargs='+', default=[])
    cli.add_argument('--pack', type=Path, help="Write a private, compact .x8 file")
    args = cli.parse_args()
    verify_zip(args.ota)
    with args.ota.open('rb') as src:
        parts = manifest(src)
        for name, (num, digest, ops) in parts.items():
            print(f'{name:22} {num:12} {len(ops):5}  {digest}')
        if args.pack:
            pack(src, args.pack)
        for name in args.extract:
            extract(src, parts[name], args.ota.parent / 'images' / (name + '.img'))
