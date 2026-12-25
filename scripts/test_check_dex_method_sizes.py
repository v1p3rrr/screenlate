"""Exercise the DEX checker on the same multi-APK input used by the release workflow."""

import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

CHECKER = Path(__file__).with_name("check-dex-method-sizes.py")


def dex_with_one_method(units):
    """Make a synthetic DEX with one direct method and enough layout for the size reader."""
    string_ids, type_ids, method_ids, class_defs = 112, 120, 124, 132
    type_name, method_name, class_data, code = 164, 170, 176, 184
    data = bytearray(code + 16 + units * 2)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<I", data, 40, 0x12345678)
    struct.pack_into("<II", data, 56, 2, string_ids)
    struct.pack_into("<II", data, 64, 1, type_ids)
    struct.pack_into("<II", data, 88, 1, method_ids)
    struct.pack_into("<II", data, 96, 1, class_defs)
    struct.pack_into("<II", data, string_ids, type_name, method_name)
    struct.pack_into("<HHI", data, method_ids, 0, 0, 1)
    struct.pack_into("<I", data, class_defs + 24, class_data)
    data[type_name:type_name + 5] = b"\x03LC;\0"
    data[method_name:method_name + 3] = b"\x01f\0"
    # No fields, one direct method, no virtual methods, method index 0, public, code offset 184.
    data[class_data:code] = bytes([0, 0, 1, 0, 0, 1, code & 0x7F | 0x80, code >> 7])
    struct.pack_into("<I", data, code + 12, units)
    return data


class DexSizeTest(unittest.TestCase):
    def test_checks_every_release_apk_and_names_the_oversized_split(self):
        with tempfile.TemporaryDirectory() as directory:
            apks = []
            for abi, units in (("arm64-v8a", 32768), ("armeabi-v7a", 72342), ("x86_64", 32)):
                apk = Path(directory) / f"app-{abi}-release.apk"
                with zipfile.ZipFile(apk, "w") as archive:
                    archive.writestr("classes2.dex", dex_with_one_method(units))
                apks.append(apk)

            result = subprocess.run([sys.executable, CHECKER, *apks], capture_output=True, text=True)
            self.assertEqual(result.returncode, 1)
            self.assertIn(f"{apks[1]}:classes2.dex:  72342", result.stderr)
            self.assertIn(f"OK: all DEX methods in {apks[0]}", result.stdout)
            self.assertIn(f"OK: all DEX methods in {apks[2]}", result.stdout)

    def test_ignores_nested_dex_and_reports_corrupt_apk_without_aborting(self):
        with tempfile.TemporaryDirectory() as directory:
            nested = Path(directory) / "app-nested.apk"
            with zipfile.ZipFile(nested, "w") as archive:
                archive.writestr("classes.dex", dex_with_one_method(64))
                archive.writestr("assets/not-a-dex.dex", b"not a dex header")
            corrupt = Path(directory) / "app-corrupt.apk"
            corrupt.write_bytes(b"not a zip")
            truncated = Path(directory) / "app-truncated.apk"
            with zipfile.ZipFile(truncated, "w") as archive:
                archive.writestr("classes.dex", dex_with_one_method(32)[:178])
            good = Path(directory) / "app-good.apk"
            with zipfile.ZipFile(good, "w") as archive:
                archive.writestr("classes.dex", dex_with_one_method(32))

            result = subprocess.run([sys.executable, CHECKER, nested, corrupt, truncated, good], capture_output=True, text=True)
            self.assertEqual(result.returncode, 1)
            self.assertIn(f"OK: all DEX methods in {nested}", result.stdout)
            self.assertIn(f"ERROR {corrupt}: failed to inspect DEX files", result.stderr)
            self.assertIn(f"ERROR {truncated}: failed to inspect DEX files", result.stderr)
            self.assertIn(f"OK: all DEX methods in {good}", result.stdout)


if __name__ == "__main__":
    unittest.main()
