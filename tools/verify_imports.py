#!/usr/bin/env python3
"""Check that a linked mingwX64 executable imports the Win32 functions the sample binds.

Cross-link evidence only: it reads the PE import table with llvm-objdump and runs nothing.
"""
import argparse
import re
import subprocess
import sys

EXPECTED = {
    "KERNEL32.dll": ["CreateToolhelp32Snapshot", "Process32FirstW", "Process32NextW", "K32GetProcessMemoryInfo"],
    "ADVAPI32.dll": ["ConvertStringSidToSidW", "ConvertSidToStringSidW", "GetNamedSecurityInfoW"],
    "IPHLPAPI.DLL": ["GetNumberOfInterfaces"],
    "pdh.dll": ["PdhOpenQueryW", "PdhCloseQuery"],
    "POWRPROF.dll": ["GetPwrCapabilities"],
    "USERENV.dll": ["GetProfilesDirectoryW"],
    "wevtapi.dll": ["EvtOpenChannelEnum", "EvtClose"],
    "WTSAPI32.dll": ["WTSQuerySessionInformationW", "WTSFreeMemory"],
}


def parse_imports(text):
    """{dll: {function, ...}} from `llvm-objdump -p` output."""
    imports = {}
    current = None
    for line in text.splitlines():
        match = re.match(r"\s*DLL Name:\s*(\S+)", line)
        if match:
            current = imports.setdefault(match.group(1), set())
            continue
        match = re.match(r"\s+\d+\s+(\w+)\s*$", line)
        if match and current is not None:
            current.add(match.group(1))
    return imports


def missing(imports, expected=EXPECTED):
    lowered = {dll.lower(): names for dll, names in imports.items()}
    return [f"{dll}!{name}" for dll, names in expected.items() for name in names if name not in lowered.get(dll.lower(), set())]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("executable")
    parser.add_argument("--objdump", default="llvm-objdump")
    args = parser.parse_args(argv)
    text = subprocess.run([args.objdump, "-p", args.executable], capture_output=True, text=True, check=True).stdout
    absent = missing(parse_imports(text))
    if absent:
        print("missing imports: " + ", ".join(absent), file=sys.stderr)
        return 1
    print("PASS: " + ", ".join(f"{d}!{n}" for d, ns in EXPECTED.items() for n in ns))
    return 0


if __name__ == "__main__":
    sys.exit(main())
