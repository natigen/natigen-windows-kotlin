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

    def test_import_library_becomes_linker_opts_before_the_separator(self):
        plain = "headers = windows.h pdh.h\nheaderFilter = pdh.h\npackage = pdh\n"
        self.assertEqual(plain + "linkerOpts = -lpdh\n", generate_module.with_import_library(plain, "pdh"))
        separated = "package = x\n---\nstatic int f(void) { return 0; }\n"
        self.assertEqual("package = x\nlinkerOpts = -lx\n---\nstatic int f(void) { return 0; }\n", generate_module.with_import_library(separated, "x"))
        with self.assertRaises(SystemExit):
            generate_module.with_import_library("linkerOpts = -lx\n", "x")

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


class IntegrationHarnessTest(unittest.TestCase):
    SOURCES = generate_module.ROOT / "integration" / "src" / "mingwX64Main" / "kotlin" / "dev" / "natigen" / "windows" / "integration"

    def test_harness_lists_every_catalog_module(self):
        import re
        harness = (self.SOURCES / "Harness.kt").read_text()
        listed = re.search(r"val GENERATED_MODULES = listOf\((.*?)\)", harness).group(1)
        self.assertEqual(sorted(json.loads(generate_module.CATALOG.read_text())), sorted(re.findall(r'"([a-z0-9]+)"', listed)))

    def test_every_module_has_a_cases_file_and_enough_cases(self):
        import re
        for module in json.loads(generate_module.CATALOG.read_text()):
            source = (self.SOURCES / (module.capitalize() + "Cases.kt")).read_text()
            self.assertIn(f'suite("{module}")', source)
            self.assertGreaterEqual(len(re.findall(r"^    case\(", source, re.M)), 5, module)

    def test_cases_are_registered_in_the_harness(self):
        harness = (self.SOURCES / "Harness.kt").read_text()
        for module in json.loads(generate_module.CATALOG.read_text()):
            self.assertIn(f"{module}Cases()", harness)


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
    KERNEL32 = {"KERNEL32.dll": verify_imports.EXPECTED["KERNEL32.dll"]}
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
        self.assertEqual([], verify_imports.missing(imports, self.KERNEL32))
        self.assertIn("pdh.dll!PdhOpenQueryW", verify_imports.missing(imports))

    def test_reports_missing_imports(self):
        imports = verify_imports.parse_imports(self.SAMPLE.replace("Process32NextW", "Other"))
        self.assertEqual(["KERNEL32.dll!Process32NextW"], verify_imports.missing(imports, self.KERNEL32))

    def test_every_catalog_import_library_is_checked(self):
        catalog = json.loads(generate_module.CATALOG.read_text())
        checked = {dll.lower().removesuffix(".dll") for dll in verify_imports.EXPECTED}
        for module, entry in catalog.items():
            self.assertIn(entry["import_library"], checked, module)


if __name__ == "__main__":
    unittest.main()
