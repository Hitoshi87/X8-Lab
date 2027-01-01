"""Virtual peripherals for the lab from the AOSP API 35 emulator and A.90."""
import argparse
import gzip
from hashlib import sha256
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

IMAGE='43a41517c15237e7cefc58ec02012d531feb9aa825c731bcb23ed915485daeb8'
KERNEL='a9dda2ae115395ea352bca2201294b4df0020a7f425cbfae879ee66a03a8f19f'


def sdk_config(kernel):
    data=kernel.read_bytes()
    if sha256(data).hexdigest()!=KERNEL:
        raise ValueError('Need kernel-ranchu from API 35 ARM64 revision 2')
    raw=gzip.decompress(data)
    start=raw.index(b'IKCFG_ST')+8
    config=raw[start:raw.index(b'IKCFG_ED',start)]
    if b'CONFIG_ARM64=y' not in gzip.decompress(config).splitlines():
        raise ValueError('Unexpected IKCONFIG')
    return config


def make(stage, image, readimg, out):
    disk=image.read_bytes()
    if sha256(disk).hexdigest()!=IMAGE:
        raise ValueError('Need Android 35 default ARM64 vendor.img revision 2')
    # The vendor partition in this pinned SDK image spans LBAs 2048..206847.
    with TemporaryDirectory() as tmp:
        part=Path(tmp)/'vendor.img'
        part.write_bytes(disk[2048*512:206848*512])
        src=Path(tmp)/'vendor'
        src.mkdir()
        subprocess.run([readimg.resolve(),part,'','',src],check=True)
        inputs={'system/bin/'+name:stage/'system/system/bin'/name
                for name in ['audioserver','mediametrics','storaged','gatekeeperd','keystore2','cameraserver']}
        inputs['system_ext/bin/mmlistservice']=stage/'system_ext/bin/mmlistservice'
        config=Path(tmp)/'config.gz'
        config.write_bytes(sdk_config(image.with_name('kernel-ranchu')))
        inputs['system/etc/x8-config.gz']=config
        for path in ('bin/mediaswcodec','etc/media_codecs.xml','etc/seccomp_policy/mediaswcodec.policy'):
            name='apex/com.android.media.swcodec/'+path
            inputs[name]=stage/name
        names=['bin/hw/android.hardware.audio.service',
               'bin/hw/android.hardware.camera.provider.ranchu',
               'bin/hw/android.hardware.gatekeeper@1.0-service.software',
               'bin/hw/android.hardware.security.keymint-service',
               'lib64/libnbaio_mono.so',
               'lib64/hw/android.hardware.audio@7.1-impl.ranchu.so',
               'lib64/hw/android.hardware.audio.legacy@7.1-impl.ranchu.so',
               'lib64/hw/android.hardware.audio.effect@7.0-impl.so',
               'lib64/hw/audio.primary.default.so','lib64/hw/audio.r_submix.default.so']
        for lib in ('libmediautils_vendor','android.hardware.audio@7.1-util',
                    'android.hardware.audio.common@7.1-enums','android.hardware.audio.common@7.1-util',
                    'android.hardware.audio@7.0-util','android.hardware.audio.common@7.0-util',
                    'libtinyalsav2','libeffects','android.hardware.audio.effect@7.0-util',
                    'android.hardware.audio.common@7.0-enums'):
            names.append('lib64/'+lib+'.so')
        for xml in ('audio_policy_configuration','audio_policy_volumes','default_volume_tables',
                    'r_submix_audio_policy_configuration','primary_audio_policy_configuration',
                    'bluetooth_audio_policy_configuration_7_0','audio_effects'):
            names.append('etc/'+xml+'.xml')
        for f in (src/'lib64/soundfx').glob('*.so'):
            names.append(f.relative_to(src).as_posix())
        for name in names:
            inputs['vendor/'+name]=src/name
        with ZipFile(out,'w') as z:
            for name,file in sorted(inputs.items()):
                if not file.is_file() or file.is_symlink(): raise ValueError(name)
                entry=ZipInfo(name)
                entry.external_attr=0o100644 << 16
                z.writestr(entry,file.read_bytes(),compress_type=ZIP_DEFLATED,compresslevel=1)
    print(out.stat().st_size,sha256(out.read_bytes()).hexdigest())


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    for key in ['stage','image','readimg','out']: p.add_argument(key,type=Path)
    make(**vars(p.parse_args()))
