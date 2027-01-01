import contextlib
import io
import json
import os
from pathlib import Path
import struct
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'tools'))
import servicemanager_audit as auditlib  # noqa: E402


def make_elf(interpreter=None, needed=(), soname=None, runpath=None,
             machine=183, e_type=3, flags_1=0):
    """Build a small ELF64 in memory so parser tests need no compiler or ROM."""
    strings = bytearray(b'\0')

    def add(text):
        offset = len(strings)
        strings.extend(text.encode('utf-8') + b'\0')
        return offset

    needed_offsets = [add(name) for name in needed]
    soname_offset = add(soname) if soname is not None else None
    runpath_offset = add(runpath) if runpath is not None else None
    interp_bytes = (interpreter.encode('utf-8') + b'\0') if interpreter else b''
    dynamic_count = (2 + len(needed_offsets) + (soname is not None) +
                     (runpath is not None) + (1 if flags_1 else 0) + 1)
    phnum = 3 if interpreter else 2
    cursor = 64 + 56 * phnum
    interp_offset = cursor
    cursor += len(interp_bytes)
    cursor = (cursor + 7) & ~7
    dynamic_offset = cursor
    cursor += dynamic_count * 16
    strings_offset = cursor
    total = strings_offset + len(strings)

    dynamic = [(5, strings_offset), (10, len(strings))]  # DT_STRTAB, DT_STRSZ
    if flags_1:
        dynamic.append((0x6ffffffb, flags_1))              # DT_FLAGS_1
    dynamic.extend((1, offset) for offset in needed_offsets)  # DT_NEEDED
    if soname_offset is not None:
        dynamic.append((14, soname_offset))                # DT_SONAME
    if runpath_offset is not None:
        dynamic.append((29, runpath_offset))               # DT_RUNPATH
    dynamic.append((0, 0))                                 # DT_NULL
    assert len(dynamic) == dynamic_count

    ident = b'\x7fELF' + bytes([2, 1, 1, 0]) + b'\0' * 8
    image = bytearray(total)
    struct.pack_into('<16sHHIQQQIHHHHHH', image, 0, ident, e_type, machine, 1, 0,
                     64, 0, 0, 64, 56, phnum, 0, 0, 0)
    phdrs = [(1, 5, 0, 0, 0, total, total, 0x1000)]      # PT_LOAD
    if interpreter:
        phdrs.append((3, 4, interp_offset, interp_offset, interp_offset,
                      len(interp_bytes), len(interp_bytes), 1))  # PT_INTERP
    phdrs.append((2, 6, dynamic_offset, dynamic_offset, dynamic_offset,
                  len(dynamic) * 16, len(dynamic) * 16, 8))       # PT_DYNAMIC
    for index, phdr in enumerate(phdrs):
        struct.pack_into('<IIQQQQQQ', image, 64 + 56 * index, *phdr)
    image[interp_offset:interp_offset + len(interp_bytes)] = interp_bytes
    for index, (tag, value) in enumerate(dynamic):
        struct.pack_into('<qQ', image, dynamic_offset + index * 16, tag, value)
    image[strings_offset:strings_offset + len(strings)] = strings
    return bytes(image)


WRONG_ARM32 = (b'\x7fELF\x01\x01\x01' + b'\0' * 9 +
               struct.pack('<HHI', 3, 40, 1) + b'\0' * 32)


def write_elf(path, **kwargs):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(make_elf(**kwargs))


class ElfParsing(unittest.TestCase):
    def test_reads_needed_interpreter_and_metadata(self):
        data = make_elf(interpreter='/system/bin/bootstrap/linker64',
                        needed=('libalpha.so', 'libc.so', 'libalpha.so'),
                        soname='libfixture.so', runpath='/system/lib64:/vendor/lib64',
                        flags_1=0x08000000)
        info = auditlib.parse_elf64_blob(data, 'fixture')
        self.assertTrue(info.architecture_ok)
        self.assertTrue(info.position_independent)
        self.assertEqual(info.e_type, 3)
        self.assertEqual(info.interpreter, '/system/bin/bootstrap/linker64')
        self.assertEqual(info.needed, ('libalpha.so', 'libc.so'))
        self.assertEqual(info.soname, 'libfixture.so')
        self.assertEqual(info.runpaths, ('/system/lib64', '/vendor/lib64'))
        self.assertEqual(info.max_load_align, 0x1000)

    def test_rejects_truncated_and_non_elf64(self):
        good = make_elf(interpreter='/system/bin/bootstrap/linker64', needed=('libc.so',))
        for data in (b'', b'not an elf', good[:80], WRONG_ARM32):
            with self.assertRaises(auditlib.ElfError):
                auditlib.parse_elf64_blob(data, 'bad')


class ClosureAudit(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.stage = Path(self.temp.name)
        self.system = self.stage / 'system'
        self.binary = self.system / 'system/bin/servicemanager'
        self.interp = self.system / 'system/bin/bootstrap/linker64'
        self.lib64 = self.system / 'system/lib64'
        write_elf(self.interp, needed=())
        write_elf(self.binary, interpreter='/system/bin/bootstrap/linker64',
                  needed=('libalpha.so', 'libc.so'))

    def tearDown(self):
        self.temp.cleanup()

    def test_closure_finds_32bit_trap_without_accepting_it(self):
        write_elf(self.lib64 / 'libalpha.so', needed=('libbeta.so', 'libc.so'),
                  soname='libalpha.so')
        write_elf(self.lib64 / 'libbeta.so', needed=('libc.so',), soname='libbeta.so')
        apex_target = '/apex/com.android.runtime/lib64/bionic/libc.so'
        (self.lib64 / 'libc.so').symlink_to(apex_target)
        wrong = self.system / 'system/lib/bootstrap/libc.so'
        wrong.parent.mkdir(parents=True, exist_ok=True)
        wrong.write_bytes(WRONG_ARM32)
        rc = self.system / 'system/etc/init/servicemanager.rc'
        rc.parent.mkdir(parents=True, exist_ok=True)
        rc.write_text('service servicemanager /system/bin/servicemanager\n', encoding='utf-8')

        report = auditlib.audit(self.stage)
        self.assertFalse(report['ok'])
        self.assertEqual(report['executed_rom_binary'], False)
        self.assertEqual([item['name'] for item in report['resolved']],
                         ['libalpha.so', 'libbeta.so'])
        self.assertEqual([item['name'] for item in report['missing']], ['libc.so'])
        self.assertEqual([item['name'] for item in report['invalid_candidates']], ['libc.so'])
        invalid = report['invalid_candidates'][0]
        self.assertEqual((invalid['class'], invalid['architecture']), ('ELF32', 'ARM'))
        self.assertIn(apex_target, [item['target'] for item in report['dangling_links']])
        by_name = {item['name']: item for item in report['resolved']}
        self.assertEqual(by_name['libalpha.so']['requested_by'],
                         ['/system/bin/servicemanager'])
        self.assertEqual(by_name['libbeta.so']['requested_by'], ['libalpha.so'])
        self.assertIn('libc.so', by_name['libalpha.so']['elf']['needed'])
        self.assertEqual(report['service_files'][0]['status'], 'file')
        text = auditlib.render(report)
        self.assertIn('Wrong-ABI/invalid staging candidates: 1', text)
        self.assertIn('[ELF32 ARM]', text)
        self.assertIn('RESULT: prerequisites missing/invalid', text)

    def test_complete_closure_cli_json_and_read_only_contract(self):
        write_elf(self.lib64 / 'libalpha.so', needed=('libbeta.so', 'libc.so'))
        write_elf(self.lib64 / 'libbeta.so', needed=('libc.so',))
        write_elf(self.lib64 / 'libc.so', needed=())
        output = self.stage / 'report.json'
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = auditlib.main(['--stage', str(self.stage), '--json', str(output)])
        self.assertEqual(status, 0)
        report = json.loads(output.read_text(encoding='utf-8'))
        self.assertTrue(report['ok'])
        self.assertEqual(report['missing'], [])
        self.assertEqual(report['invalid_candidates'], [])
        self.assertEqual({item['name'] for item in report['resolved']},
                         {'libalpha.so', 'libbeta.so', 'libc.so'})
        self.assertEqual(report['mode'], 'static-read-only')
        self.assertFalse(report['executed_rom_binary'])
        self.assertTrue(all(len(item['sha256']) == 64 for item in report['resolved']))
        self.assertIn('RESULT: static DT_NEEDED closure complete', stdout.getvalue())
        # Optional service files were absent in this fixture, yet the ELF closure passed.
        self.assertTrue(any(item['status'] == 'missing' for item in report['service_files']))

    def test_overlay_supplies_runtime_libraries_without_mutating_base(self):
        write_elf(self.lib64 / 'libalpha.so', needed=('libbeta.so', 'libc.so'))
        write_elf(self.lib64 / 'libbeta.so', needed=('libc.so',))
        base_link = self.lib64 / 'libc.so'
        base_link.symlink_to('/apex/com.android.runtime/lib64/bionic/libc.so')
        before = auditlib.audit(self.stage)
        self.assertFalse(before['ok'])
        self.assertIsNone(before['overlay'])
        self.assertEqual([item['name'] for item in before['missing']], ['libc.so'])
        overlay = self.stage / 'separate-overlay'
        overlay_libc = overlay / 'system/system/lib64/libc.so'
        write_elf(overlay_libc, needed=())
        after = auditlib.audit(self.stage, overlay_root=overlay)
        self.assertTrue(after['ok'])
        self.assertEqual(after['overlay'], str(overlay))
        self.assertEqual(after['missing'], [])
        resolved = {item['name']: item for item in after['resolved']}
        self.assertEqual(resolved['libc.so']['physical'], str(overlay_libc))
        self.assertTrue(base_link.is_symlink())
        self.assertEqual(os.readlink(str(base_link)),
                         '/apex/com.android.runtime/lib64/bionic/libc.so')
        self.assertEqual([item['name'] for item in auditlib.audit(self.stage)['missing']],
                         ['libc.so'])
        self.assertIn('Overlay: %s' % overlay, auditlib.render(after))

    def test_overlay_can_be_the_target_of_existing_system_symlinks(self):
        write_elf(self.lib64 / 'libalpha.so', needed=('libbeta.so', 'libc.so'))
        write_elf(self.lib64 / 'libbeta.so', needed=('libc.so',))
        (self.lib64 / 'libc.so').symlink_to('/apex/com.android.runtime/lib64/bionic/libc.so')
        (self.system / 'system/bin/linker64').symlink_to('/apex/com.android.runtime/bin/linker64')
        overlay = self.stage / 'junction-overlay'
        overlay_libc = overlay / 'system/apex/com.android.runtime/lib64/bionic/libc.so'
        overlay_linker = overlay / 'system/apex/com.android.runtime/bin/linker64'
        write_elf(overlay_libc, needed=())
        write_elf(overlay_linker, needed=())
        self.assertFalse(auditlib.audit(self.stage)['ok'])
        report = auditlib.audit(self.stage, overlay_root=overlay)
        self.assertTrue(report['ok'])
        resolved = {item['name']: item for item in report['resolved']}
        self.assertEqual(resolved['libc.so']['virtual'],
                         '/apex/com.android.runtime/lib64/bionic/libc.so')
        self.assertEqual(resolved['libc.so']['symlink_virtual'], '/system/lib64/libc.so')
        self.assertEqual(resolved['libc.so']['physical'], str(overlay_libc))
        linker = next(item for item in report['service_files']
                      if item['path'] == '/system/bin/linker64')
        self.assertEqual(linker['status'], 'file')
        self.assertEqual(linker['physical'], str(overlay_linker))
        self.assertTrue((self.lib64 / 'libc.so').is_symlink())

    def test_wrong_architecture_elf64_is_not_resolved(self):
        write_elf(self.binary, interpreter='/system/bin/bootstrap/linker64',
                  needed=('libwrong.so',))
        write_elf(self.lib64 / 'libwrong.so', needed=(), machine=62)  # x86-64
        report = auditlib.audit(self.stage)
        self.assertFalse(report['ok'])
        self.assertEqual(report['resolved'], [])
        self.assertEqual([item['name'] for item in report['missing']], ['libwrong.so'])
        bad = report['invalid_candidates'][0]
        self.assertEqual(bad['elf']['architecture'], '0x3e')
        self.assertIn('wrong ABI', bad['error'])

    def test_missing_entry_returns_invocation_level_failure_not_runtime_claim(self):
        self.binary.unlink()
        report = auditlib.audit(self.stage)
        self.assertFalse(report['ok'])
        self.assertEqual(report['binary']['status'], 'missing')
        self.assertTrue(any('entry is not a regular file' in item for item in report['errors']))
        self.assertEqual(report['missing'], [])


if __name__ == '__main__':
    unittest.main()
