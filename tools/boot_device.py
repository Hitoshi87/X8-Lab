"""Provision the private debugger package on one named target, run a bounded trial."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import time

PKG='org.x8lab.boot'
OUT=Path(__file__).resolve().parents[1]/'build/boot-local'
PINS={'screen.zip':'033f1f78e7d8179a6f20a5b4e6544d334639dff50108f2bc8e883bd614070b38',
      'audio.zip':'0bf810d40a815734df3915804ed038625056c68c44a0d46a07bf752b99c743f7',
      'framework.zip':'46f2930ae277106d2c4c4107cb9e0df06da276829545badcc9bbd2d43ba47e6a',
      'services.zip':'421366e826b204894318ce745a46f013828d35a7483de2e2f4f69de96ca8c603'}


def digest(path):
    h=hashlib.sha256()
    with path.open('rb') as src:
        for chunk in iter(lambda:src.read(1<<20),b''): h.update(chunk)
    return h.hexdigest()


def classify(report,mode):
    # A service mentioned in a crash or a stack trace is not a live service.
    listing=re.search(r'^services rc=0\n(?:Found \d+ services:\n)?((?:\d+[ \t]+[^\n]+\n)+)', report,re.M)
    services=listing[1] if listing else ''
    def present(name,iface=''):
        return bool(re.search(r'^\d+[ \t]+'+re.escape(name)+r': \['+re.escape(iface),services,re.M))
    checks={'cleanup':'STOP · 0 guest\n' in report and report.endswith('END\n')
                     and not re.search(r'^ERROR ',report,re.M),
            'model':'ro.product.model rc=0\nPKB110\n' in report,
            'init':'init alive\n' in report and 'InitFatalReboot' not in report and 'FAIL · init' not in report,
            'binder':('servicemanager.ready rc=0\ntrue\n' in report and
                      present('manager','android.os.IServiceManager]')),
            'log':'logcat rc=0' in report and 'init.svc.logd rc=0\nrunning' in report}
    if mode!='services':
        frames=re.search(r'^Wayland frames=(\d+)$',report,re.M)
        content=re.search(r'^Display varied=(\d+)$',report,re.M)
        checks.update(surface=present('SurfaceFlinger','android.ui.ISurfaceComposer]') and 'display rc=0' in report,
                      frames=bool(frames and int(frames[1])>0),
                      image=bool(content and int(content[1])>0))
        if mode=='graphics':
            checks['bootanim']=present('BootAnimService') and 'init.svc.bootanim rc=0\nrunning' in report
    if mode=='framework':
        events=report.partition('\napp-events rc=0\n')[2].partition('\nprocess-log ')[0]
        processes=report.partition('\nprocess-log rc=0\n')[2].partition('\nsys-errors ')[0]
        windows=report.partition('\nwindows rc=0\n')[2].partition('\nactivities ')[0]
        activities=report.partition('\nactivities rc=0\n')[2].partition('\ndrivers ')[0]
        checks.update(zygote='init.svc.zygote rc=0\nrunning' in report,
                      server=present('system_server_dumper') and 'Entered the Android system server!' in report
                          and 'FATAL EXCEPTION IN SYSTEM PROCESS' not in report,
                      apex=present('apexservice','android.apex.IApexService]'),
                      installd=present('installd','android.os.IInstalld]'),
                      power=present('power','android.os.IPowerManager]'),
                      display=present('display','android.hardware.display.IDisplayManager]'),
                      tasks=present('activity_task','android.app.IActivityTaskManager]'),
                      package=present('package','android.content.pm.IPackageManager]'),
                      audio=present('media.audio_policy','android.media.IAudioPolicyService]') and
                        present('media.audio_flinger','android.media.IAudioFlingerService]'),
                      gatekeeper=present('android.service.gatekeeper.IGateKeeperService',
                          'android.service.gatekeeper.IGateKeeperService]'),
                      keystore=present('android.system.keystore2.IKeystoreService/default',
                          'android.system.keystore2.IKeystoreService]'),
                      framework=present('activity','android.app.IActivityManager]'),
                      launcher_started=bool(re.search(r'^I/am_proc_start\( *\d+\): \[0,\d+,\d+,com\.android\.launcher,'
                          r'top-activity,\{com\.android\.launcher/(?:com\.android\.launcher)?\.Launcher\}',events,re.M)
                          or re.search(r'^I/ActivityTaskManager\( *\d+\): Displayed com\.android\.launcher/'
                              r'(?:com\.android\.launcher)?\.Launcher for user 0:',processes,re.M)),
                      launcher_focus=present('window','android.view.IWindowManager]') and
                        bool(re.search(r'^[ \t]*mCurrentFocus=Window\{[^}\n]*\bu0 com\.android\.launcher/'
                            r'(?:com\.android\.launcher)?\.Launcher\}',windows,re.M)),
                      resumed=bool(re.search(r'^[ \t]*ResumedActivity: ActivityRecord\{[^}\n]*\bu0 com\.android\.launcher/'
                            r'(?:com\.android\.launcher)?\.Launcher\b',activities,re.M)),
                      no_launcher_anr=not re.search(r'^E/ActivityManager\( *\d+\): ANR in com\.android\.launcher(?:\s|$)',report,re.M),
                      boot_completed='sys.boot_completed rc=0\n1\n' in report)
    return checks


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('target',help='ADB serial of the test device')
    parser.add_argument('mode',choices=['services','graphics','framework'])
    parser.add_argument('--provision',action='store_true',help='install/update the test APK and copy private bundles')
    parser.add_argument('--log',type=Path,help='new local report path, do not publish raw logs')
    parser.add_argument('--probe',action='store_true',help='probe example.com DNS/TCP and muted audio from the guest')
    a=parser.parse_args()
    if a.probe and a.mode!='framework': parser.error('use --probe with framework')
    if a.log and a.log.exists(): raise SystemExit('Choose an unused report filename')
    def adb(*args,src=None,strict=True):
        proc=subprocess.run(['adb','-s',a.target,*args],stdin=src,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=240)
        if strict and proc.returncode: raise SystemExit('ADB failed: '+args[0])
        return proc.stdout.decode('utf-8',errors='replace').replace('\r','')
    def shell(*args,**opts): return adb('shell','-T',*args,**opts)
    def app(*args,**opts): return shell('run-as',PKG,*args,**opts)
    if adb('get-state').strip()!='device': raise SystemExit('Target not connected')
    model=shell('getprop','ro.product.model').strip()
    print(model,shell('getprop','ro.build.version.sdk').strip(),shell('getenforce').strip())
    if shell('getprop','ro.product.cpu.abi').strip()!='arm64-v8a' or shell('getconf','PAGE_SIZE').strip()!='4096':
        raise SystemExit('This lab profile requires ARM64 with 4096-byte pages')
    if a.provision:
        bundles=['screen.zip']+(['framework.zip','services.zip','audio.zip'] if a.mode=='framework' else [])
        if 'Success' not in adb('install','-r','--user','0',str(OUT/'X8-Boot-Lab.apk')):
            raise SystemExit('APK install failed')
        app('mkdir','-p','files')
        for name in bundles:
            dest='files/a90.zip' if name=='screen.zip' else 'files/'+name
            if app('sha256sum',dest,strict=False).startswith(PINS[name]): continue
            if digest(OUT/name)!=PINS[name]: raise SystemExit('Local digest mismatch: '+name)
            with (OUT/name).open('rb') as src:
                app('dd','of='+dest+'.part','bs=262144',src=src)
            if not app('sha256sum',dest+'.part').startswith(PINS[name]): raise SystemExit('Transfer failed')
            app('mv',dest+'.part',dest)
    previous=app('head','-1','files/report.txt',strict=False)
    result=shell('am','start','-W','-S','-n',PKG+'/.TestActivity','--ez','init',
                 str(a.mode!='services').lower(),'--ez','framework',str(a.mode=='framework').lower(),'--ez','probe',str(a.probe).lower())
    if 'Status: ok' not in result: raise SystemExit('Activity did not start')
    until=time.monotonic()+150
    while time.monotonic()<until:
        time.sleep(1)
        first=app('head','-1','files/report.txt',strict=False)
        if not first or first==previous or first=='RUNNING\n': continue
        report=app('cat','files/report.txt')
        if report.endswith('END\n'): break
    else:
        shell('am','force-stop',PKG)
        raise SystemExit('Trial timed out. Stopped test app.')
    if a.log:
        with a.log.open('x') as out: out.write(report)
    checks=classify(report,a.mode)
    if a.probe:
        checks.update(network=bool(re.search(r'^Guest probe dns=[1-9]\d* tcp=connected',report,re.M)),
                      pcm=bool(re.search(r'^PCM bytes=[1-9]\d* nonzero=[1-9]\d* playedFrames=[1-9]',report,re.M)))
    print(' '.join(k+'='+('PASS' if v else 'FAIL') for k,v in checks.items()))
    for line in report.splitlines():
        if line.startswith(('DNS replies=', 'PCM bytes=', 'Guest probe ', 'Wayland frames=','Display varied=','Found ','ERROR ','FAIL ·','STOP ·')): print(line[:150])
    if a.mode=='framework' and not all(checks.values()):
        fatal=re.search(r'^E/AndroidRuntime\( *(\d+)\): \*\*\* FATAL EXCEPTION IN SYSTEM PROCESS',report,re.M)
        if fatal:
            stack=re.findall(r'^E/AndroidRuntime\( *'+fatal[1]+r'\): (.+)$',report[fatal.start():],re.M)
            causes=[s for s in stack if s.startswith('Caused by: ')]
            if len(stack)>1:
                print('system_server:',stack[1][:200])
            if causes: print(causes[-1][:200])
    if not all(checks.values()): raise SystemExit(1)


if __name__=='__main__': main()
