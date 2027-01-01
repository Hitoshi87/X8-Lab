"""Experimental API 35 framework supplement. Developer-only files, no distribution."""
import argparse
import hashlib
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED, ZipInfo
from ota import fields

TYPES = {1:'BOOTCLASSPATH', 2:'SYSTEMSERVERCLASSPATH', 3:'DEX2OATBOOTCLASSPATH',
         4:'STANDALONE_SYSTEMSERVER_JARS'}


def classpaths(stage):
    result = {key: [] for key in TYPES}
    art = stage/'apex/com.android.art/etc/classpaths'
    system = stage/'system/system/etc/classpaths'
    roots = [art,system] + sorted(p for p in (stage/'apex').glob('*/etc/classpaths') if p!=art)
    for root in roots:
        for path in sorted(root.glob('*.pb')):
            for index, entry in fields(path.read_bytes()):
                if index != 1: continue
                cfg = dict(fields(entry))
                name = cfg[1].decode('ascii')
                if not name.startswith(('/apex/','/system/','/system_ext/')) or '..' in name or not name.endswith('.jar'):
                    raise ValueError(name)
                if cfg.get(3) and (not cfg[3].isdigit() or int(cfg[3])>35): continue
                if cfg.get(4) and cfg[4].isdigit() and int(cfg[4])<35: continue
                if name not in result[cfg[2]]: result[cfg[2]].append(name)
    return {TYPES[k]:v for k,v in result.items()}


def make(stage, base, out):
    paths = classpaths(stage)
    with ZipFile(base) as archive: exclude=set(archive.namelist())
    files = {}
    def include(prefix,source,pattern):
        for item in source.glob(pattern):
            name = prefix+'/'+item.relative_to(source).as_posix()
            if item.is_symlink() or not item.is_file() or name in exclude or name.endswith('.fsv_meta'): continue
            if not item.resolve().is_relative_to(source.resolve()): raise ValueError(name)
            files[name] = item
    for part in ['system','system_ext','product','vendor']:
        root=stage/('system/system' if part=='system' else part)
        for pattern in ['etc/permissions/*.xml','etc/sysconfig/*.xml','etc/public.libraries*.txt',
                        'etc/selinux/*contexts','etc/selinux/*_mac_permissions.xml','etc/fonts*.xml',
                        'etc/classpaths/*.pb','etc/compatconfig/*.xml']:
            include(part,root,pattern)
        if part in ('system','system_ext'):
            for pattern in ['framework/*.jar','framework/*.apk','framework/*.vdex','framework/arm64/boot*.art',
                            'framework/arm64/boot*.oat','lib64/*.so','etc/preloaded-classes','etc/event-log-tags',
                            'etc/security/cacerts/*','etc/icu/*','etc/aconfig/*','etc/hiddenapi*','etc/*.conf']:
                include(part,root,pattern)
    sysroot=stage/'system/system'
    for p in ['bin/app_process64','bin/cmd','bin/sh','bin/linkerconfig','fonts/*','etc/ld.config*',
              'usr/hyphen-data/*','usr/keychars/*','usr/keylayout/*','usr/idc/*','etc/font_fallback.xml',
              'etc/aconfig_flags.pb','etc/displayconfig/*.xml','bin/apexd','bin/installd','bin/idmap2',
              'bin/idmap2d','bin/otapreopt','bin/getenforce']:
        include('system',sysroot,p)
    include('apex/com.android.tzdata',stage/'apex/com.android.tzdata','etc/tz/**/*')
    for root in sorted((stage/'apex').iterdir()):
        if not root.is_dir(): continue
        for p in ['etc/classpaths/*.pb','javalib/*.jar','etc/*map','etc/*.pb','apex_manifest.pb',
                  'lib64/*.so','etc/permissions/*.xml']:
            include('apex/'+root.name, root,p)
    for p in ['bin/dalvikvm64','bin/dex2oat64','etc/boot-image.prof']:
        include('apex/com.android.art',stage/'apex/com.android.art',p)
    for path in ['priv-app/OplusLauncher/OplusLauncher.apk','priv-app/SystemUI/SystemUI.apk']:
        include('system_ext',stage/'system_ext',path)
    # Display curves and service configuration are data, not init scripts.
    # Do not import other vendor HAL declarations into the virtual display.
    for part in ['system_ext','my_product','my_region','my_stock','product','vendor']:
        for pattern in ['etc/*.xml','etc/displayconfig/*.xml','oplus/*.xml',
                        'vendor/etc/*.xml','etc/permissions/*.xml','etc/sysconfig/*.xml']:
            include(part,stage/part,pattern)
    for values in paths.values():
        for key in values:
            if key[1:] not in files: raise ValueError('missing classpath entry '+key)
    flags = ''.join(k+'='+':'.join(v)+'\n' for k,v in paths.items())
    print({k:len(v) for k,v in paths.items()},len(files),sum(f.stat().st_size for f in files.values()),flush=True)
    with ZipFile(out,'w') as z:
        def write(name,data):
            info=ZipInfo(name)
            info.external_attr=0o100644 <<16
            z.writestr(info,data,compress_type=ZIP_DEFLATED,compresslevel=1)
        write('system/etc/x8-classpaths',flags.encode('ascii'))
        for key,src in sorted(files.items()): write(key,src.read_bytes())
    with out.open('rb') as f:
        h=hashlib.sha256()
        for b in iter(lambda:f.read(1<<20),b''): h.update(b)
        print(out.stat().st_size,h.hexdigest())


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for name in ['stage','base','out']: p.add_argument(name,type=Path)
    args=p.parse_args()
    make(args.stage,args.base,args.out)
