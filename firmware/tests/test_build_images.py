"""Checks for the release image matrix in scripts/build_images.py and images.json.

Run with: python3 -m unittest discover -s tests -p 'test_build_images.py'
"""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('build_images', ROOT / 'scripts/build_images.py')
build_images = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build_images)
CATALOG = json.loads((ROOT / 'images.json').read_text())


class ImageMatrix(unittest.TestCase):
    def test_xiao_standard_keeps_the_legacy_file_name(self):
        self.assertEqual(build_images.image_file_name('cits-to-go', 'xiao-esp32c5', '2.72.0'),
                         'CITS-to-go-firmware-v2.72.0.bin')

    def test_other_names_carry_variant_and_board(self):
        self.assertEqual(build_images.image_file_name('cits-to-go', 'otm-i5r-r1', '1.0.0'),
                         'CITS-to-go-firmware-otm-i5r-r1-v1.0.0.bin')
        self.assertEqual(build_images.image_file_name('special', 'xiao-esp32c5', '1.0.0'),
                         'CITS-to-go-firmware-special-xiao-esp32c5-v1.0.0.bin')

    def test_catalog_expands_and_every_board_has_a_profile(self):
        jobs = build_images.plan(CATALOG, '1.0.0')
        self.assertEqual(len(jobs), len(CATALOG['boards']))
        for board in CATALOG['boards']:
            self.assertTrue((ROOT / 'boards' / f"{board['id']}.defaults").is_file(), board['id'])

    def test_unknown_board_in_catalog_is_rejected(self):
        bad = {'boards': [], 'firmwares': [{'id': 'x', 'boards': ['ghost']}]}
        with self.assertRaises(SystemExit):
            build_images.plan(bad, '1.0.0')

    def test_ignored_board_settings_are_detected(self):
        with tempfile.TemporaryDirectory() as temp:
            sdkconfig = Path(temp) / 'sdkconfig'
            sdkconfig.write_text('CONFIG_ESPTOOLPY_FLASHSIZE_8MB=y\n')
            fragment = ROOT / 'boards/waveshare-c5-zero.defaults'
            with self.assertRaises(SystemExit):
                build_images.check_sdkconfig(sdkconfig, [fragment])
            sdkconfig.write_text('\n'.join(build_images.expected_settings([fragment])) + '\n')
            build_images.check_sdkconfig(sdkconfig, [fragment])


if __name__ == '__main__':
    unittest.main()
