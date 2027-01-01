"""Build selected A.90 userspace images with bounded parallel decompression."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import argparse
import os
import bz2
import lzma
from ota import sha, check, manifest, ALLOWED, SIZE, file_hash

HEADER_SHA = '4513871bdbdc4a3feca5a06513b8e915a5e2c5fd4a48d119e968ca6f97725750'

def unpack(src, info, target, workers):
    size, expected, ops = info
    if target.exists():
        with target.open('rb') as f:
            check(file_hash(f) == expected, f'Existing image {target} differs')
        return
    partial = target.with_suffix('.img.tmp')
    def decode(op):
        kind, offset, count, digest, locations = op
        if kind == 6:
            return [], b''
        check(kind in (0,1,8), 'Need full payload')
        payload = os.pread(src.fileno(), count, offset)
        check(sha(payload) == digest, f'Damaged block at {offset}')
        raw = {0:lambda b:b,1:bz2.decompress,8:lzma.decompress}[kind](payload)
        return locations, raw
    with partial.open('w+b') as f, ThreadPoolExecutor(workers) as pool:
        f.truncate(size)
        for i in range(0,len(ops),workers*4):
            for locations, raw in pool.map(decode,ops[i:i+workers*4]):
                for start, length in locations:
                    check(start+length <= size and len(raw) >= length, 'bad extent')
                    f.seek(start)
                    f.write(raw[:length])
                    raw = raw[length:]
                check(not raw,'extra bytes')
        f.seek(0)
        check(file_hash(f)==expected, 'wrong image SHA256')
    partial.rename(target)
    print('OK', target.name, expected, flush=True)

if __name__=='__main__':
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('ota',type=Path)
    cli.add_argument('out',type=Path)
    cli.add_argument('parts',nargs='+',choices=sorted(ALLOWED))
    cli.add_argument('--jobs',type=int,choices=range(1,9),default=4)
    args=cli.parse_args()
    args.out.mkdir(exist_ok=True,parents=True)
    with args.ota.open('rb') as f:
        check(args.ota.stat().st_size == SIZE and sha(f.read(294652)) == HEADER_SHA, 'Wrong OTA')
        parts=manifest(f)
        for name in args.parts:
            unpack(f,parts[name],args.out/(name+'.img'),args.jobs)
