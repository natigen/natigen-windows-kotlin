import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import generate_module  # noqa: E402
import inventory_sdk  # noqa: E402
import verify_imports  # noqa: E402


class GenerateModuleTest(unittest.TestCase):
    def test_request_uses_the_windows_platform_and_forced_prelude(self):
        entry = {"header": "tlhelp32.h", "prelude": ["windows.h"], "defines": ["-DUNICODE"]}
        request = generate_module.build_request("toolhelp", entry, Path("/k/msys2-mingw-w64-x86_64-2"), Path("/tmp/b"))
        self.assertEqual(1, request["contract_version"])
        windows = request["platforms"]["windows"]
        self.assertEqual("c", windows["driver"])
        self.assertEqual(["/k/msys2-mingw-w64-x86_64-2/x86_64-w64-mingw32/include/tlhelp32.h"], windows["headers"])
        self.assertEqual(["-include", "windows.h", "-DUNICODE"], windows["compiler_options"])
        self.assertEqual(["windows"], list(request["platforms"]))

    def test_newest_sysroot_with_headers_wins(self):
        with tempfile.TemporaryDirectory() as d:
            deps = Path(d)
            for name, with_include in [("msys2-mingw-w64-x86_64-1", True), ("msys2-mingw-w64-x86_64-2", True), ("msys2-mingw-w64-x86_64-10", False)]:
                (deps / name / ("x86_64-w64-mingw32/include" if with_include else "bin")).mkdir(parents=True)
            self.assertEqual("msys2-mingw-w64-x86_64-2", generate_module.find_sysroot(deps).name)
            self.assertIsNone(generate_module.find_sysroot(deps / "missing"))

    def test_catalog_entries_are_complete(self):
        catalog = json.loads(generate_module.CATALOG.read_text())
        for module, entry in catalog.items():
            self.assertRegex(module, r"^[a-z][a-z0-9]*$")
            self.assertTrue(entry["header"].endswith(".h"))
            self.assertIn("windows.h", entry["prelude"])
            self.assertTrue(entry["reason"])


class InventoryTest(unittest.TestCase):
    def test_def_properties_join_continuations_and_stop_at_separator(self):
        text = "package = platform.windows\nheaders = a.h b.h \\\n    c.h\nheaderFilter = c.h\n---\nheaders = nope.h\n"
        props = inventory_sdk.parse_def(text)
        self.assertEqual(["a.h", "b.h", "c.h"], props["headers"])
        self.assertEqual(["c.h"], props["headerFilter"])
        self.assertEqual(["platform.windows"], props["package"])

    def test_snapshot_is_metadata_only_and_marks_the_pilot_headers_uncovered(self):
        snapshot = Path(__file__).resolve().parent.parent / "inventory" / "mingw-w64-7.0.0-kn-2.5.0.json"
        doc = json.loads(snapshot.read_text())
        self.assertEqual("x86_64-w64-mingw32", doc["triple"])
        self.assertNotIn("/Users/", snapshot.read_text())
        rows = {r["header"]: r["provider"] for r in doc["headers"]}
        self.assertIsNone(rows["tlhelp32.h"])
        self.assertIsNone(rows["psapi.h"])
        self.assertEqual("platform.windows", rows["windows.h"]["package"])
        counts = doc["counts"]
        self.assertEqual(counts["headers"], counts["provided_direct"] + counts["provided_transitive"] + counts["candidates"])


class VerifyImportsTest(unittest.TestCase):
    SAMPLE = """
  DLL Name: KERNEL32.dll
  vma:  Hint/Ord Member-Name Bound-To
        261  CreateToolhelp32Snapshot
        963  K32GetProcessMemoryInfo
       1098  Process32FirstW
       1100  Process32NextW
  DLL Name: msvcrt.dll
         10  malloc
"""

    def test_parses_the_import_table(self):
        imports = verify_imports.parse_imports(self.SAMPLE)
        self.assertIn("CreateToolhelp32Snapshot", imports["KERNEL32.dll"])
        self.assertEqual({"malloc"}, imports["msvcrt.dll"])
        self.assertEqual([], verify_imports.missing(imports))

    def test_reports_missing_imports(self):
        imports = verify_imports.parse_imports(self.SAMPLE.replace("Process32NextW", "Other"))
        self.assertEqual(["KERNEL32.dll!Process32NextW"], verify_imports.missing(imports))


if __name__ == "__main__":
    unittest.main()
