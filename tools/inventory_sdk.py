#!/usr/bin/env python3
"""Metadata-only inventory of the Win32 C headers Kotlin/Native mingwX64 can see.

Lists relative header names and import libraries of Kotlin/Native's MinGW-w64 sysroot and
which headers Kotlin/Native's own mingw_x64 platform libraries (platform.windows, ...)
already provide, directly (named in the platform .def) or transitively (included by them,
measured with clang -M for x86_64-w64-mingw32). No header contents or local paths are written.
"""
import argparse
import fnmatch
import json
import re
import subprocess
import sys
from pathlib import Path

MINGW_TRIPLE = "x86_64-w64-mingw32"
SCHEMA = 1


def parse_def(text):
    """The key = value properties of a cinterop .def (before ---), with line continuations joined."""
    head = text.split("\n---", 1)[0]
    joined = re.sub(r"\\\n", " ", head)
    props = {}
    for line in joined.splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            props[key.strip()] = value.split()
    return props


def mingw_version(include):
    text = (include / "_mingw_mac.h").read_text(errors="replace")
    parts = [re.search(rf"#define __MINGW64_VERSION_{p} (\d+)", text) for p in ("MAJOR", "MINOR", "BUGFIX")]
    return ".".join(m.group(1) for m in parts) if all(parts) else "unknown"


def transitive_headers(clang, sysroot, headers, options):
    include = sysroot / MINGW_TRIPLE / "include"
    source = "".join(f"#include <{h}>\n" for h in headers)
    result = subprocess.run(
        [clang, "-target", MINGW_TRIPLE, f"--sysroot={sysroot}", "-x", "c", "-M", "-w", *options, "-"],
        input=source, capture_output=True, text=True, check=False,
    )
    if result.returncode != 0:
        return None, result.stderr.strip().splitlines()[:3]
    deps = re.sub(r"\\\n", " ", result.stdout).split(":", 1)[-1].split()
    prefix = str(include) + "/"
    return sorted({d[len(prefix):] for d in deps if d.startswith(prefix)}), []


def inventory(sysroot, native_home, clang):
    include = sysroot / MINGW_TRIPLE / "include"
    lib = sysroot / MINGW_TRIPLE / "lib"
    headers = sorted(p.relative_to(include).as_posix() for p in include.rglob("*") if p.suffix.lower() in (".h", ".hpp") and p.is_file())
    import_libs = sorted(p.name[3:-2] for p in lib.glob("lib*.a"))
    providers = {}
    platform_libs = []
    for definition in sorted((native_home / "konan" / "platformDef" / "mingw_x64").glob("*.def")):
        props = parse_def(definition.read_text())
        named = [h for h in props.get("headers", []) if h]
        package = (props.get("package") or [definition.stem])[0]
        options = [o for o in props.get("compilerOpts", []) if o.startswith("-D")]
        reached, problems = transitive_headers(clang, sysroot, named, options) if named else ([], [])
        platform_libs.append({"package": package, "headers": named, "transitive_count": len(reached or []), "problems": problems})
        filters = props.get("headerFilter")
        for h in reached or []:
            if filters is not None and not any(fnmatch.fnmatch(h, f) for f in filters):
                continue  # parsed for this library but filtered out of it, so not provided by it
            how = "direct" if h in named else "transitive"
            if h not in providers or (how == "direct" and providers[h]["how"] != "direct"):
                providers[h] = {"package": package, "how": how}
    rows = [{"header": h, "provider": providers.get(h)} for h in headers]
    uncovered = [r["header"] for r in rows if r["provider"] is None]
    return {
        "schema": SCHEMA,
        "target": "mingw_x64",
        "triple": MINGW_TRIPLE,
        "sysroot": sysroot.name,
        "mingw_w64_version": mingw_version(include),
        "kotlin_native": native_home.name.rsplit("-", 1)[-1],
        "counts": {
            "headers": len(headers),
            "import_libraries": len(import_libs),
            "provided_direct": sum(1 for r in rows if r["provider"] and r["provider"]["how"] == "direct"),
            "provided_transitive": sum(1 for r in rows if r["provider"] and r["provider"]["how"] == "transitive"),
            "candidates": len(uncovered),
        },
        "platform_libraries": platform_libs,
        "import_libraries": import_libs,
        "headers": rows,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--sysroot", required=True, type=Path, help="Kotlin/Native msys2-mingw-w64-x86_64-* directory")
    parser.add_argument("--native-home", required=True, type=Path, help="Kotlin/Native distribution")
    parser.add_argument("--clang", default="clang")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args(argv)
    doc = inventory(args.sysroot, args.native_home, args.clang)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(doc, indent=1, sort_keys=False) + "\n")
    print(json.dumps(doc["counts"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
