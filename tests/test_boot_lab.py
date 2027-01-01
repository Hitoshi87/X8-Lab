"""Check that boot reports cannot equate the animation with home readiness."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
from boot_device import classify, PINS

SAMPLE="""init alive
ro.product.model rc=0
PKB110
init.svc.logd rc=0
running
servicemanager.ready rc=0
true
init.svc.bootanim rc=0
running
services rc=0
0 manager: [android.os.IServiceManager]
1 SurfaceFlinger: [android.ui.ISurfaceComposer]
2 BootAnimService: [android.bootanimservice.IBootAnimService]
logcat rc=0
display rc=0
Wayland frames=100
STOP · 0 guest
Display varied=80
END
"""

class Reports(unittest.TestCase):
    def test_private_data_pins_match(self):
        root=Path(__file__).resolve().parents[1]
        trial=(root/'boot-lab/Trial.java').read_text()
        docs=(root/'docs/boot-lab.md').read_text()
        self.assertEqual(set(PINS),{'screen.zip','framework.zip','services.zip','audio.zip'})
        for name,sha in PINS.items():
            with self.subTest(name=name):
                self.assertRegex(sha,r'^[0-9a-f]{64}$')
                self.assertIn('"'+sha+'"',trial)
                self.assertIn(sha,docs)

    def test_framework_services_without_activity(self):
        report=SAMPLE.replace('logcat','3 activity_task: [android.app.IActivityTaskManager]\n'
                              '4 package: [android.content.pm.IPackageManager]\nlogcat')
        result=classify(report,'framework')
        self.assertTrue(result['tasks'] and result['package'])
        self.assertFalse(result['framework'] or result['launcher_focus'])

    def test_graphics_is_not_boot(self):
        self.assertTrue(all(classify(SAMPLE,'graphics').values()))
        self.assertFalse(any(classify(SAMPLE,'framework')[key] for key in ('zygote','framework','boot_completed')))

    def test_virtual_hal_registration(self):
        gk='android.service.gatekeeper.IGateKeeperService'
        report=SAMPLE.replace('logcat','3 media.audio_policy: [android.media.IAudioPolicyService]\n'
                              '4 '+gk+': ['+gk+']\nlogcat')
        self.assertTrue(classify(report,'framework')['gatekeeper'])
        flinger='5 media.audio_flinger: [android.media.IAudioFlingerService]\n'
        self.assertFalse(classify(report+flinger,'framework')['audio'])
        self.assertTrue(classify(report.replace('logcat',flinger+'logcat'),'framework')['audio'])

    def test_zero_frames(self):
        self.assertFalse(classify(SAMPLE.replace('frames=100','frames=0'),'graphics')['frames'])

    def test_black_display(self):
        self.assertFalse(classify(SAMPLE.replace('varied=80','varied=0'),'graphics')['image'])
        self.assertFalse(classify(SAMPLE.replace('Display varied=80\n',''),'graphics')['image'])

    def test_server_crash(self):
        report='Entered the Android system server!\n'+SAMPLE
        self.assertFalse(classify(report,'framework')['server'])
        self.assertFalse(classify('4 system_server_dumper: []\n'+report,'framework')['server'])
        self.assertTrue(classify(report.replace('logcat','3 system_server_dumper: []\nlogcat'),'framework')['server'])
        died=report.replace('logcat','3 system_server_dumper: []\nlogcat')+'E/AndroidRuntime: *** FATAL EXCEPTION IN SYSTEM PROCESS: main\n'
        self.assertFalse(classify(died,'framework')['server'])

    def test_scanned_launcher_is_not_home(self):
        report=SAMPLE.replace('logcat','3 window: [android.view.IWindowManager]\nlogcat')
        report+='windows rc=0\ncom.android.launcher\nsys.boot_completed rc=0\n1\n'
        self.assertFalse(classify(report,'framework')['launcher_focus'])
        report+='  mCurrentFocus=Window{123 u0 com.android.launcher/.Launcher}\n'
        self.assertTrue(classify(report,'framework')['launcher_focus'])
        self.assertFalse(classify(report.replace('/.Launcher}', '/.Settings}'),'framework')['launcher_focus'])
        self.assertFalse(classify(report,'framework')['resumed'])
        report+='activities rc=0\n  ResumedActivity: ActivityRecord{7ff u0 com.android.launcher/.Launcher t2}\n'
        self.assertTrue(classify(report,'framework')['resumed'])

    def test_start_event_is_not_focus(self):
        line=('I/am_proc_start(31000): [0,31012,10018,com.android.launcher,top-activity,'
              '{com.android.launcher/com.android.launcher.Launcher},NULL]\n')
        report=SAMPLE+'app-events rc=0\n'+line+'process-log rc=0\n'
        result=classify(report,'framework')
        self.assertTrue(result['launcher_started'])
        self.assertFalse(result['launcher_focus'] or result['boot_completed'])
        self.assertFalse(classify(SAMPLE+line,'framework')['launcher_started'])

    def test_quickstep_process_needs_displayed_event(self):
        report=SAMPLE+('app-events rc=0\nI/am_proc_start(100): [0,120,10012,com.android.launcher,'
              'service,{com.android.launcher/com.android.quickstep.TouchInteractionService}]\nprocess-log rc=0\n')
        self.assertFalse(classify(report,'framework')['launcher_started'])
        line='I/ActivityTaskManager( 100): Displayed com.android.launcher/.Launcher for user 0: +7s299ms\n'
        self.assertTrue(classify(report+line,'framework')['launcher_started'])
        self.assertFalse(classify(report+line.replace('user 0','user 1'),'framework')['launcher_started'])
        self.assertFalse(classify(report+line,'framework')['launcher_focus'])

    def test_launcher_anr_after_boot(self):
        report=SAMPLE+'sys.boot_completed rc=0\n1\nE/ActivityManager( 1777): ANR in com.android.launcher (com.android.launcher/.Launcher)\n'
        checks=classify(report,'framework')
        self.assertTrue(checks['boot_completed'])
        self.assertFalse(checks['no_launcher_anr'])
        self.assertTrue(classify(report.replace('launcher (','launcher.other ('),'framework')['no_launcher_anr'])

    def test_error_after_stop(self):
        self.assertFalse(classify(SAMPLE.replace('END\n','ERROR disposal\nEND\n'),'services')['cleanup'])

    def test_no_clean_stop(self):
        self.assertFalse(classify(SAMPLE[:-4],'graphics')['cleanup'])

    def test_binder_before_fatal(self):
        self.assertFalse(classify('InitFatalReboot\n'+SAMPLE,'services')['init'])

if __name__=='__main__': unittest.main()
