"""Assemble a private A.90 boot experiment from an extracted ROM. Never publish this zip."""
import argparse
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
from servicemanager_audit import parse_elf64_blob

SM = 'fcb6cda66f6c352087877850a9118755a29bf50604e79af737be53a992fe218a'
PROGRAMS = 'servicemanager service init logd logcat sh toolbox toybox surfaceflinger dumpsys bootanimation'.split()
APEXES = ['com.android.os.statsd', 'com.android.i18n', 'com.android.art', 'com.android.media', 'com.android.conscrypt']
PARTS = ['system', 'system_ext', 'vendor', 'product', 'odm', 'my_manifest', 'my_stock', 'my_product', 'my_region']
BIONIC = 'libc.so libdl.so libdl_android.so libm.so'.split()


def collect(stage, runtime):
    roots = {p: (stage/'system'/'system' if p == 'system' else stage/p) for p in PARTS}
    files = {}
    def add(name, path):
        if path.is_symlink() or not path.is_file():
            raise ValueError('require a real file: ' + str(path))
        files[name] = path
    for part, root in roots.items():
        for pattern in ['build.prop', 'etc/build.prop', 'global/build.prop', 'global/O/build.prop', 'etc/selinux/*_contexts',
                        'etc/vintf/**/*.xml', 'etc/passwd', 'etc/group']:
            for path in root.glob(pattern):
                if path.is_file() and not path.is_symlink():
                    add(part + '/' + str(path.relative_to(root)), path)
    sysroot = roots['system']
    for key in ['bin/bootstrap/linker64', 'etc/cgroups.json', 'etc/task_profiles.json']:
        add('system/' + key, sysroot/key)
    for lib in BIONIC:
        add('system/lib64/bootstrap/' + lib, sysroot/'lib64/bootstrap'/lib)
        add('apex/com.android.runtime/lib64/bionic/' + lib, runtime/'lib64/bionic'/lib)
    add('apex/com.android.runtime/bin/linker64', runtime/'bin/linker64')
    for key in ('my_product/media/bootanimation/bootanimation.zip', 'apex/com.android.tzdata/etc/tz/tzdata'):
        add(key, stage/key)
    icu = 'apex/com.android.i18n/etc/icu/icudt75l.dat'
    add(icu, stage/icu)
    if sha256((sysroot/'bin/servicemanager').read_bytes()).hexdigest() != SM:
        raise ValueError('unexpected servicemanager digest')
    # Loaded by Android init via dlopen and absent from DT_NEEDED.
    queue = ['system_ext/bin/hwservicemanager']
    add(queue[0], roots['system_ext']/'bin/hwservicemanager')
    # Replace the two hardware-specific graphics HAL declarations in
    # the disposable guest only. No graphics binaries go in the app.
    for item in ('manifest_hwcomposer.xml', 'manifest_allocator.xml'):
        del files['vendor/etc/vintf/manifest/' + item]
    wd = stage/'waydroid-vendor'
    add('vendor/etc/vintf/manifest/gralloc1.xml', wd/'etc/vintf/manifest/gralloc1.xml')
    roots['vendor'] = wd
    for item in [
        'bin/hw/android.hardware.graphics.allocator@2.0-service',
        'bin/hw/android.hardware.graphics.composer@2.1-service',
        'lib64/hw/android.hardware.graphics.allocator@2.0-impl.so',
        'lib64/hw/android.hardware.graphics.mapper@2.0-impl-2.1.so',
        'lib64/hw/gralloc.default.so', 'lib64/hw/hwcomposer.waydroid.so',
        'lib64/hw/vulkan.pastel.so', 'lib64/egl/libEGL_angle.so',
        'lib64/egl/libGLESv1_CM_angle.so', 'lib64/egl/libGLESv2_angle.so',
    ]:
        queue.append('vendor/' + item)
        add(queue[-1], wd/item)
    for lib in ['liboplusextproperty.so', 'liboplusextstability.so']:
        queue.append('system_ext/lib64/' + lib)
        add(queue[-1], roots['system_ext']/'lib64'/lib)
    for exe in PROGRAMS:
        dest = 'system/bin/' + exe
        add(dest, sysroot/'bin'/exe)
        queue.append(dest)
    libraries = ['system', 'system_ext'] + ['apex/' + key for key in APEXES] + ['vendor']
    for key in APEXES:
        roots['apex/' + key] = stage/'apex'/key
    done = set(BIONIC)
    done.update(Path(n).name for n in queue if n.endswith('.so'))
    while queue:
        name = queue.pop()
        elf = parse_elf64_blob(files[name].read_bytes(), name)
        if not elf.architecture_ok:
            raise ValueError('wrong architecture ' + name)
        for lib in elf.needed:
            if lib in done:
                continue
            if '/' in lib or not lib.endswith('.so'):
                raise ValueError('bad SONAME ' + lib)
            done.add(lib)
            for part in libraries:
                path = roots[part]/'lib64'/lib
                if path.is_file() and not path.is_symlink():
                    dest = part + '/lib64/' + lib
                    add(dest, path)
                    queue.append(dest)
                    break
            else:
                raise ValueError('missing ' + lib + ' for ' + name)
    return files


def pack(files, output):
    with ZipFile(output, 'w') as target:
        for name, path in sorted(files.items()):
            entry = ZipInfo(name)
            entry.external_attr = 0o100644 << 16
            target.writestr(entry, path.read_bytes(), compress_type=ZIP_DEFLATED, compresslevel=2)
    print(len(files), 'files', output.stat().st_size, 'bytes', sha256(output.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('stage', type=Path)
    parser.add_argument('runtime', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    pack(collect(args.stage, args.runtime), args.output)
