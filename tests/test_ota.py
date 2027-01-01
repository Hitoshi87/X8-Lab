import hashlib
import io
import os
from pathlib import Path
import sys
import tempfile
import unittest
import bz2
import lzma

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
from ota import extract, fields, manifest, sha, pack


class Decode(unittest.TestCase):
    def test_wire(self):
        data = b'\x08\x96\x01\x12\x03abc'
        self.assertEqual(list(fields(data)), [(1,150),(2,b'abc')])
        for damaged in (b'\x80', b'\x12\x03a', b'\x03', b'\xff' * 15):
            with self.assertRaises(ValueError):
                list(fields(damaged))

    def test_partition(self):
        raw = b'abcd'
        bz = bz2.compress(b'ef')
        xz = lzma.compress(b'gh')
        data = io.BytesIO(raw + bz + xz)
        operations = [(0, 0, 4, sha(raw), [(0,2), (4,2)]),
                      (6, 0, 0, '', [(2,2)]),
                      (1, 4, len(bz), sha(bz), [(6,2)]),
                      (8, 4+len(bz), len(xz), sha(xz), [(8,2)])]
        target = b'ab\0\0cdefgh'
        part = (len(target), sha(target), operations)
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / 'test.img'
            extract(data, part, path)
            self.assertEqual(path.read_bytes(), target)
            with self.assertRaises(ValueError):
                extract(data, (10,'bad',operations), path)
            with self.assertRaises(ValueError):
                extract(io.BytesIO(b'bad data'), part, Path(td) / 'bad.img')
            self.assertFalse((Path(td) / 'bad.img').exists())

    @unittest.skipUnless(os.environ.get('X8_OTA'), 'set X8_OTA for the real OTA package')
    def test_real_package(self):
        with Path(os.environ['X8_OTA']).open('rb') as src, tempfile.TemporaryDirectory() as td:
            parts = manifest(src)
            self.assertEqual(len(parts), 47)
            self.assertEqual(parts['system'][0], 816295936)
            img = Path(td) / 'my_manifest.img'
            extract(src, parts['my_manifest'], img)
            self.assertEqual(img.stat().st_size, 667648)
            mini = Path(td) / 'lab.x8'
            pack(src, mini)
            self.assertEqual(hashlib.sha256(mini.read_bytes()).hexdigest(),
                             'cd686d9b08a5e9291e7037c22ca80d0060fb8ecd38b3914af4c01d82ecd5dc42')


if __name__ == '__main__':
    unittest.main()
