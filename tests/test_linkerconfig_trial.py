from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import linkerconfig_trial as trial  # noqa: E402
import servicemanager_audit as auditlib  # noqa: E402


class LinkerConfigTrial(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.base = self.root / 'base'
        (self.base / 'system/system/lib64').mkdir(parents=True)
        self.runtime = self.root / 'runtime-overlay'
        self.bionic = self.runtime / 'system/apex/com.android.runtime/lib64/bionic'
        self.apex_bin = self.runtime / 'system/apex/com.android.runtime/bin'
        self.bionic.mkdir(parents=True)
        self.apex_bin.mkdir(parents=True)
        for name in ('libc.so', 'libdl.so', 'libm.so', 'libdl_android.so'):
            (self.bionic / name).write_bytes(b'fixture-' + name.encode())
        (self.apex_bin / 'linker64').write_bytes(b'fixture-linker')
        self.out = self.root / 'new-trial'

    def tearDown(self):
        self.temp.cleanup()

    def test_config_selects_lab_section_for_system_bin(self):
        parsed = trial.parse_config(trial.CONFIG)
        self.assertEqual(trial.choose_section(parsed, '/system/bin/servicemanager'), 'x8lab')
        self.assertEqual(trial.choose_section(parsed, '/system/bin/sh'), 'x8lab')
        self.assertIsNone(trial.choose_section(parsed, '/vendor/bin/anything'))

    def test_stage_trial_copies_runtime_overlay_and_adds_only_config(self):
        report = trial.stage_trial(self.base, self.runtime, self.out)
        self.assertTrue(report['ok'])
        overlay = Path(report['overlay'])
        self.assertTrue((overlay / 'system/apex/com.android.runtime/bin/linker64').is_file())
        self.assertTrue((overlay / 'system/apex/com.android.runtime/lib64/bionic/libc.so').is_file())
        cfg = overlay / 'system/linkerconfig/ld.config.txt'
        self.assertTrue(cfg.is_file())
        self.assertEqual(cfg.stat().st_mode & 0o222, 0)
        stage = auditlib.Stage(self.base, overlay)
        resolved = stage.resolve('/linkerconfig/ld.config.txt')
        self.assertEqual(resolved['status'], 'file')
        self.assertEqual(resolved['physical'], str(cfg))
        validation = report['path_validation']
        self.assertEqual(validation['search_paths'], [
            '/system/lib64', '/apex/com.android.runtime/lib64/bionic'])
        self.assertNotIn('/system/lib/bootstrap', validation['search_paths'])
        self.assertTrue(all(item['directory'] for item in validation['directories']))
        self.assertFalse(report['rom_linkerconfig_executed'])

    def test_missing_apex_bionic_directory_is_rejected(self):
        for child in self.bionic.iterdir():
            child.unlink()
        self.bionic.rmdir()
        with self.assertRaisesRegex(trial.ConfigError, 'path validation failed'):
            trial.stage_trial(self.base, self.runtime, self.out)
        report = __import__('json').loads((self.out / 'linkerconfig-trial.json').read_text())
        self.assertFalse(report['ok'])
        self.assertTrue(any('/apex/com.android.runtime/lib64/bionic' in e for e in report['path_validation']['errors']))

    def test_32bit_bootstrap_directory_cannot_enter_search_or_permitted(self):
        overlay = self.root / 'bad-overlay'
        (overlay / 'system/apex/com.android.runtime/lib64/bionic').mkdir(parents=True)
        (overlay / 'system/apex/com.android.runtime/bin').mkdir(parents=True)
        (self.base / 'system/system/lib/bootstrap').mkdir(parents=True)
        bad = trial.CONFIG.replace(
            'namespace.default.search.paths = /system/lib64:/apex/com.android.runtime/lib64/bionic',
            'namespace.default.search.paths = /system/lib64:/system/lib/bootstrap')
        result = trial.validate_paths(self.base, overlay, bad)
        self.assertFalse(result['ok'])
        self.assertTrue(any('32-bit' in e for e in result['errors']))
        self.assertTrue(any('missing /apex/com.android.runtime/lib64/bionic' in e for e in result['errors']))

    def test_existing_trial_directory_is_never_overwritten(self):
        self.out.mkdir()
        marker = self.out / 'keep.txt'
        marker.write_text('keep', encoding='ascii')
        with self.assertRaisesRegex(trial.ConfigError, 'refusing to overwrite'):
            trial.stage_trial(self.base, self.runtime, self.out)
        self.assertEqual(marker.read_text(encoding='ascii'), 'keep')
        self.assertFalse((self.out / 'overlay').exists())


if __name__ == '__main__':
    unittest.main()
