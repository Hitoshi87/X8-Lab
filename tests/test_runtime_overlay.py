import hashlib
import os
from pathlib import Path
import stat
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import runtime_overlay  # noqa: E402


def digest(data):
    return hashlib.sha256(data).hexdigest()


class RuntimeOverlay(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.runtime = self.root / 'runtime-root'
        self.values = {
            'system/bin/linker64': b'RUNTIME-LINKER-FIXTURE',
            'system/lib64/libc.so': b'LIBC-FIXTURE',
            'system/lib64/libdl.so': b'LIBDL-FIXTURE',
            'system/lib64/libm.so': b'LIBM-FIXTURE',
            'system/lib64/libdl_android.so': b'LIBDL-ANDROID-FIXTURE',
        }
        relative = dict(runtime_overlay.EXTRACTED)
        lines = ['ota 0']
        runtime = b'RUNTIME-APEX-FIXTURE'
        lines.append('file @runtime %d %s' % (len(runtime), digest(runtime)))
        for virtual, content in self.values.items():
            path = self.runtime / relative[virtual]
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
            lines.append('file %s %d %s' % (virtual, len(content), digest(content)))
        self.map = self.root / 'fixture.map'
        self.map.write_text('\n'.join(lines) + '\n', encoding='ascii')
        self.overlay = self.root / 'isolated-overlay'

    def tearDown(self):
        self.temp.cleanup()

    def test_stages_verified_files_at_apex_virtual_paths(self):
        entries = runtime_overlay.stage_overlay(self.runtime, self.map, self.overlay)
        self.assertEqual(len(entries), 5)
        by_virtual = {entry['virtual']: entry for entry in entries}
        libc = by_virtual['/apex/com.android.runtime/lib64/bionic/libc.so']
        target = self.overlay / 'system/apex/com.android.runtime/lib64/bionic/libc.so'
        self.assertEqual(Path(libc['overlay']), target)
        self.assertEqual(target.read_bytes(), self.values['system/lib64/libc.so'])
        self.assertEqual(stat.S_IMODE(target.stat().st_mode) & 0o222, 0)
        linker = self.overlay / 'system/apex/com.android.runtime/bin/linker64'
        self.assertEqual(linker.read_bytes(), self.values['system/bin/linker64'])
        self.assertEqual(by_virtual['/apex/com.android.runtime/lib64/bionic/libc.so']['mapping'],
                         'system/lib64/libc.so')

    def test_hash_mismatch_refuses_before_creating_overlay(self):
        (self.runtime / 'lib64/bionic/libm.so').write_bytes(b'CORRUPTED-IN-PLACE')
        with self.assertRaisesRegex(runtime_overlay.StageError, 'hash mismatch'):
            runtime_overlay.stage_overlay(self.runtime, self.map, self.overlay)
        self.assertFalse(os.path.lexists(str(self.overlay)))

    def test_existing_overlay_is_never_overwritten(self):
        self.overlay.mkdir()
        marker = self.overlay / 'keep.txt'
        marker.write_text('original', encoding='ascii')
        with self.assertRaisesRegex(runtime_overlay.StageError, 'refusing to overwrite'):
            runtime_overlay.stage_overlay(self.runtime, self.map, self.overlay)
        self.assertEqual(marker.read_text(encoding='ascii'), 'original')
        self.assertFalse((self.overlay / 'system').exists())

    def test_mapping_must_cover_every_required_runtime_file(self):
        lines = self.map.read_text(encoding='ascii').splitlines()
        self.map.write_text('\n'.join(line for line in lines if 'libdl_android.so' not in line) + '\n',
                            encoding='ascii')
        with self.assertRaisesRegex(runtime_overlay.StageError, 'no record for system/lib64/libdl_android.so'):
            runtime_overlay.stage_overlay(self.runtime, self.map, self.overlay)
        self.assertFalse(os.path.lexists(str(self.overlay)))


if __name__ == '__main__':
    unittest.main()
