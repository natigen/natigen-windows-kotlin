import tempfile
import unittest
from pathlib import Path

from tools.generate_win32 import configuration


class ConfigTests(unittest.TestCase):
    version = "10.0.26100.0"

    def test_explicit_windows_target_and_sdk_inputs(self):
        with tempfile.TemporaryDirectory(prefix="Windows Kits ") as root:
            include = Path(root)
            sdk = include / self.version
            for area in ("shared", "um", "ucrt"):
                (sdk / area).mkdir(parents=True)
            (sdk / "um/windows.h").touch()
            data = configuration(include, self.version)
            entry = data["platforms"]["windows"]
            self.assertEqual(entry["driver"], "c")
            self.assertEqual(entry["headers"], [(sdk / "um/windows.h").resolve().as_posix()])
            self.assertIn("--target=x86_64-pc-windows-msvc", entry["compiler_options"])
            self.assertIn("-I" + (sdk / "shared").resolve().as_posix(), entry["compiler_options"])

    def test_does_not_fall_back_to_other_headers(self):
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaisesRegex(ValueError, "Microsoft Windows SDK input missing"):
                configuration(Path(root), self.version)

    def test_rejects_unpinned_versions(self):
        with self.assertRaisesRegex(ValueError, "exact Windows SDK version"):
            configuration(Path("."), "latest")
