#!/usr/bin/env python3
"""Generate a Kotlin/Native cinterop definition for one Win32 module with natigen-kotlin.

The module catalog is tools/modules.json. The script writes one natigen worker request
(contract version 1, platform "windows", driver "c") and runs `natigen-kotlin --worker`.
natigen-kotlin parses the header for Kotlin/Native mingwX64 (x86_64-w64-mingw32) against
Kotlin/Native's own MinGW-w64 sysroot, the same headers cinterop compiles against.
The generated definition is never edited by hand.
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "tools" / "modules.json"
MINGW_TRIPLE = "x86_64-w64-mingw32"
SYSROOT_PREFIX = "msys2-mingw-w64-x86_64-"
CONTRACT_VERSION = 1


def konan_dependencies(env=os.environ):
    data = env.get("KONAN_DATA_DIR") or str(Path(env.get("HOME", "~")).expanduser() / ".konan")
    return Path(data) / "dependencies"


def find_sysroot(dependencies):
    """Newest Kotlin/Native MinGW-w64 sysroot that has Win32 headers, or None."""
    if not dependencies.is_dir():
        return None
    candidates = [p for p in dependencies.iterdir() if p.name.startswith(SYSROOT_PREFIX) and (p / MINGW_TRIPLE / "include").is_dir()]
    candidates.sort(key=lambda p: [int(x) if x.isdigit() else x for x in p.name[len(SYSROOT_PREFIX):].split("-")], reverse=True)
    return candidates[0] if candidates else None


def build_request(module, entry, sysroot, base_dir):
    options = []
    for prelude in entry.get("prelude", []):
        options += ["-include", prelude]
    options += entry.get("defines", [])
    header = sysroot / MINGW_TRIPLE / "include" / entry["header"]
    return {
        "contract_version": CONTRACT_VERSION,
        "base_dir": base_dir.as_posix(),
        "name": module,
        "output": "gen",
        "platforms": {"windows": {"driver": "c", "headers": [header.as_posix()], "compiler_options": options}},
    }


def run_worker(natigen_kotlin, request):
    result = subprocess.run([natigen_kotlin, "--worker"], input=json.dumps(request), capture_output=True, text=True, check=False)
    try:
        response = json.loads(result.stdout)
    except json.JSONDecodeError:
        raise SystemExit(f"natigen-kotlin exited {result.returncode} without a JSON response: {result.stderr.strip()}")
    errors = [d for d in response.get("diagnostics", []) if d.get("severity") == "error"]
    if result.returncode != 0 or errors:
        lines = [f"{d.get('file', '')}:{d.get('line', '')}: {d['message']}" for d in errors]
        raise SystemExit(f"natigen-kotlin exited {result.returncode}:\n" + "\n".join(lines))
    return response


def generate(module, natigen_kotlin, sysroot):
    catalog = json.loads(CATALOG.read_text())
    if module not in catalog:
        raise SystemExit(f"unknown module {module}; known: {', '.join(sorted(catalog))}")
    entry = catalog[module]
    if not (sysroot / MINGW_TRIPLE / "include" / entry["header"]).is_file():
        raise SystemExit(f"{entry['header']} is not in {sysroot}")
    with tempfile.TemporaryDirectory() as base:
        response = run_worker(natigen_kotlin, build_request(module, entry, sysroot, Path(base)))
    files = response["files"]
    if len(files) != 1 or files[0]["path"] != f"gen/windows/{module}.def":
        raise SystemExit(f"unexpected worker files: {[f['path'] for f in files]}")
    content = files[0]["content"]
    if str(sysroot) in content:
        raise SystemExit("the generated definition contains a local sysroot path")
    expected = f"headerFilter = {entry['header']}"
    if expected not in content.splitlines():
        raise SystemExit(f"the generated definition does not filter to {entry['header']}")
    warnings = [d["message"] for d in response.get("diagnostics", []) if d.get("severity") == "warning"]
    return with_import_library(content, entry["import_library"]), warnings


def with_import_library(content, import_library):
    """Add the module's import library as cinterop linkerOpts.

    The natigen request schema has no linker options yet, and cinterop ignores linker options
    passed on its command line, so the catalog's import library is added to the definition's
    properties (before any --- separator). The KLIB then carries it to every consumer's link.
    """
    if any(line.startswith("linkerOpts") for line in content.splitlines()):
        raise SystemExit("the generated definition already has linkerOpts; drop with_import_library")
    lines = content.splitlines(keepends=True)
    end = next((i for i, line in enumerate(lines) if line.strip() == "---"), len(lines))
    if end == len(lines) and lines and not lines[-1].endswith("\n"):
        lines[-1] += "\n"
    lines.insert(end, f"linkerOpts = -l{import_library}\n")
    return "".join(lines)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--module", required=True)
    parser.add_argument("--natigen-kotlin", required=True, help="natigen-kotlin executable (natigen.kexe) with the Windows target")
    parser.add_argument("--sysroot", help="MinGW-w64 sysroot; default: newest Kotlin/Native msys2-mingw-w64-x86_64-*")
    parser.add_argument("--output", required=True)
    parser.add_argument("--check", action="store_true", help="generate twice and fail unless both runs are identical")
    args = parser.parse_args(argv)
    sysroot = Path(args.sysroot) if args.sysroot else find_sysroot(konan_dependencies())
    if sysroot is None:
        raise SystemExit("no Kotlin/Native MinGW-w64 sysroot; build any Kotlin/Native mingwX64 target once, or pass --sysroot")
    content, warnings = generate(args.module, args.natigen_kotlin, sysroot)
    if args.check:
        again, _ = generate(args.module, args.natigen_kotlin, sysroot)
        if again != content:
            raise SystemExit("generation is not deterministic")
    Path(args.output).parent.mkdir(parents=True, exist_ok=True)
    Path(args.output).write_text(content)
    for message in warnings:
        print(f"warning: {message}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
