"""Extract a local A.90 OTA plus pinned Waydroid vendor. No mounts or network."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import zipfile
from ota import verify_zip,manifest
from stage import unpack
from boot_bundle import PARTS

VENDOR_SHA = '89d5fb9a5c977adcc9fc7755483d3762c397b9c8579524f9d1df052b51c83fb3'


def ext4(source, name, out, extractor):
    if out.exists():
        raise FileExistsError(out)
    image = out.parent/(out.name+'.payload.img')
    with zipfile.ZipFile(source) as z, z.open(name) as f, image.open('xb') as dest:
        shutil.copyfileobj(f,dest,1<<20)
    out.mkdir()
    subprocess.run([extractor,image,'','',out],check=True)


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for n in ('ota','waydroid','readimg','stage'): p.add_argument(n,type=Path)
    a=p.parse_args()
    if hashlib.sha256(a.waydroid.read_bytes()).hexdigest()!=VENDOR_SHA:
        raise ValueError('unexpected Waydroid vendor image')
    verify_zip(a.ota)
    a.stage.mkdir(exist_ok=False,parents=True)
    images=a.stage/'images'
    images.mkdir()
    with a.ota.open('rb') as f:
        partitions=manifest(f)
        for part in PARTS:
            image=images/(part+'.img')
            unpack(f,partitions[part],image,4)
            path=a.stage/part
            path.mkdir()
            subprocess.run(['fsck.erofs','--extract='+str(path.resolve()),'--no-preserve',image],check=True)
    apex=a.stage/'apex'
    apex.mkdir()
    for file in sorted((a.stage/'system/system/apex').glob('*.apex')):
        ext4(file,'apex_payload.img',apex/file.stem,a.readimg.resolve())
    ext4(a.waydroid,'vendor.img',a.stage/'waydroid-vendor',a.readimg.resolve())


if __name__=='__main__': main()
