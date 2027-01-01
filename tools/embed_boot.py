"""Pack only the four pinned guest bundles, stored uncompressed inside the APK."""
from pathlib import Path
import hashlib
import sys
import zipfile
from boot_device import PINS


def embed(apk, directory):
    with zipfile.ZipFile(apk, 'a', allowZip64=False) as target:
        for name, pin in PINS.items():
            path = directory / name
            if not path.is_file() or path.is_symlink():
                raise ValueError('Missing regular bundle: ' + name)
            dest = 'assets/rom/' + ('a90.zip' if name == 'screen.zip' else name)
            if dest in target.namelist():
                raise ValueError('Duplicate: ' + dest)
            info = zipfile.ZipInfo(dest)
            info.file_size = path.stat().st_size
            digest = hashlib.sha256()
            with path.open('rb') as src, target.open(info, 'w') as out:
                for block in iter(lambda: src.read(1 << 20), b''):
                    digest.update(block)
                    out.write(block)
            if digest.hexdigest() != pin:
                raise ValueError('Unexpected bundle digest: ' + name)
            print('Embedded', name, info.file_size, flush=True)


if __name__ == '__main__':
    embed(Path(sys.argv[1]), Path(sys.argv[2]))
