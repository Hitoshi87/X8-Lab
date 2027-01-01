"""Private services and minimum packages for the optional framework profile."""
import argparse
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
from ota import fields


def make(stage, out):
    files = {
        'system/etc/llndk.libraries.txt':stage/'system/system/etc/llndk.libraries.txt',
        'system/bin/hw/android.system.suspend-service':
            stage/'system/system/bin/hw/android.system.suspend-service',
        'apex/com.android.art/bin/artd':stage/'apex/com.android.art/bin/artd',
        'vendor/bin/hw/android.hardware.health-service.example':
            stage/'vendor/bin/hw/android.hardware.health-service.example',
    }
    for kind in ('power@1.0','sensors@1.0','light@2.0'):
        file = 'bin/hw/android.hardware.'+kind+'-service.waydroid'
        files['vendor/'+file] = stage/'waydroid-vendor'/file
    apps={
        'system/priv-app':'IntentResolver Shell ExternalStorageProvider DocumentsUI InputDevices '
                          'ProxyHandler DownloadProviderUi FusedLocation MediaProviderLegacy '
                          'UserDictionaryProvider LocalTransport StatementService NetworkStack',
        'system/app':'CompanionDeviceManager',
        'system_ext/priv-app':'OppoPackageInstaller Settings SettingsProvider DownloadProvider ContactsProvider '
                              'CalendarProvider TelephonyProvider OplusAppPlatform',
        'system_ext/app':'KeyChain CertInstaller HTMLViewer mediatek-res',
        'product/app':'ModuleMetadata',
    }
    for folder, names in apps.items():
        for name in names.split():
            key=folder+'/'+name+'/'+name+'.apk'
            files[key]=stage/('system/'+key if key.startswith('system/') else key)
    ext='app/GoogleExtShared/GoogleExtShared.apk'
    files['product/'+ext]=stage/'my_product/non_overlay'/ext
    # The physical device's my_product overlays are not scanned by the
    # guest's minimal init. ColorDisplayService needs this ROM's mode 303.
    display='overlay/android_framework_res_overlay.display.product.23101.apk'
    files['product/'+display]=stage/'my_product'/display
    # Stock launchable tools and full OPPO Find X8 ColorOS 15 app suite.
    def add_app(src_dir, dst_dir, apk_name=None):
        apk = apk_name or (src_dir.name + '.apk')
        files[dst_dir + '/' + apk] = src_dir / apk
        lib64 = src_dir / 'lib' / 'arm64'
        if lib64.is_dir():
            for so in sorted(lib64.glob('*.so')):
                if so.is_file() and not so.is_symlink():
                    files[dst_dir + '/lib/arm64/' + so.name] = so

    for name in ('Calculator2','Clock','Calendar','FileManager',
                 'OppoNote2','OppoWeather2','NewSoundRecorder','OppoCompass2',
                 'Music','BrowserVideo','OplusDocumentsReader','KeKeThemeSpace'):
        add_app(stage/'my_stock/del-app'/name, 'product/app/' + name)
    for name in ('OppoGallery2','GlobalSearch','Contacts','Mms','PhoneManager','Wallpapers'):
        add_app(stage/'my_stock/priv-app'/name, 'system_ext/priv-app/' + name)
    add_app(stage/'system_ext/app/WallpaperChooser', 'system_ext/app/WallpaperChooser')
    add_app(stage/'my_stock/app/Browser', 'product/app/Browser')
    add_app(stage/'my_stock/app/SmartSideBar', 'product/app/SmartSideBar')
    add_app(stage/'my_product/app/OplusCamera', 'product/app/OplusCamera')
    # System WebView (Trichrome + WebViewGoogle CN) for Browser, hybrid apps & third-party APKs.
    add_app(stage/'my_product/app/TrichromeLibrary64CN', 'product/app/TrichromeLibrary64CN')
    add_app(stage/'my_product/app/WebViewGoogle64CN', 'product/app/WebViewGoogle64CN')
    # Stock ColorOS Chinese keyboard (IME).
    add_app(stage/'my_product/app/SogouInput_U_Product', 'product/app/SogouInput_U_Product')
    # Stock ColorOS 15 Setup Wizard (OplusBootReg) + FindMyPhone provider for fresh live setup.
    files['system_ext/etc/x8-bootreg.apk']=stage/'my_stock/priv-app/OplusBootReg/OplusBootReg.apk'
    files['system_ext/etc/x8-findmyphone.apk']=stage/'my_stock/priv-app/FindMyPhone/FindMyPhone.apk'
    # Keep the real container archives and resource APK paths for modules
    # whose framework clients resolve resources by their APEX source path.
    for short in ('wifi','tethering'):
        module='com.android.'+short
        info=dict(fields((stage/'apex'/module/'apex_manifest.pb').read_bytes()))
        if info[1].decode()!=module or info[2]!=352090000: raise ValueError(module)
        files['system/etc/x8-modules/'+module+'.apex']=stage/'system/system/apex'/(module+'.apex')
        for source in (stage/'apex'/module/'priv-app').glob('*/*.apk'):
            files[source.relative_to(stage).as_posix()]=source
    # Other required APKs are built-in packages inside the disposable guest.
    for name in ('PermissionController','SafetyCenterResources','SdkSandbox','ExtServices-sminus',
                 'MediaProvider','DeviceConfigServiceResources'):
        src,=(stage/'apex').glob('*/**/'+name+'.apk')
        files['system/'+src.parent.parent.name+'/'+name+'/'+name+'.apk']=src
    with ZipFile(out,'w') as z:
        for name, src in sorted(files.items()):
            if src.is_symlink() or not src.resolve().is_relative_to(stage.resolve()):
                raise ValueError(name)
            data = src.read_bytes()
            if name=='system/etc/llndk.libraries.txt':
                if 'libc.so' not in data.decode('ascii').splitlines():
                    raise ValueError(name)
            elif name.endswith(('.apk','.apex')):
                if data[:4]!=b'PK\x03\x04': raise ValueError('expected APK: '+name)
            elif data[:5]!=b'\x7fELF\x02' or data[18:20]!=b'\xb7\0':
                raise ValueError('expected an ARM64 ELF: '+name)
            entry=ZipInfo(name)
            entry.external_attr=0o100755 << 16
            z.writestr(entry,data,compress_type=ZIP_DEFLATED,compresslevel=1)
    print(out.stat().st_size,sha256(out.read_bytes()).hexdigest())


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('stage',type=Path)
    p.add_argument('out',type=Path)
    args=p.parse_args()
    make(args.stage,args.out)
