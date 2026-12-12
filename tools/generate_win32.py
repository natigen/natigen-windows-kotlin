"""Generate a first Win32 .def with Natigen; no SDK sources are copied."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import sys


def configuration(sdk_include: Path, version: str) -> dict:
    if not re.fullmatch(r"10\.0\.\d+\.\d+", version):
        raise ValueError("pass an exact Windows SDK version, e.g. 10.0.26100.0")
    sdk = sdk_include.resolve() / version
    shared, um, ucrt = (sdk / name for name in ("shared", "um", "ucrt"))
    for p in (shared, ucrt, um / "windows.h"):
        if not (p.is_file() if p.name == "windows.h" else p.is_dir()):
            raise ValueError(f"required Microsoft Windows SDK input missing: {p}")
    return {
        "name": "natigen_win32",
        "output": "generated",
        "platforms": {
            "windows": {
                "driver": "c",
                "headers": [(um / "windows.h").as_posix()],
                "compiler_options": [
                    "--target=x86_64-pc-windows-msvc",
                    "-fms-extensions",
                    "-DWIN32_LEAN_AND_MEAN",
                    "-DNOMINMAX",
                    *("-I" + p.as_posix() for p in (um, shared, ucrt)),
                ],
            }
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk-include", type=Path, required=True, help="Windows Kits/10/Include")
    parser.add_argument("--sdk-version", required=True)
    parser.add_argument("--cli", type=Path, required=True)
    parser.add_argument("--worker", type=Path, required=True)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    for tool in (args.cli, args.worker):
        if not tool.is_file():
            parser.error(f"executable not found: {tool}")
    try:
        config = configuration(args.sdk_include, args.sdk_version)
    except ValueError as exc:
        parser.error(str(exc))
    work = Path(__file__).resolve().parents[1] / ".natigen-work"
    path = work / "natigen.json"
    encoded = json.dumps(config, indent=2, ensure_ascii=True) + "\n"
    if args.check:
        if not path.is_file() or path.read_text(encoding="utf-8") != encoded:
            parser.error("the local SDK configuration differs; generate before checking")
    else:
        work.mkdir(exist_ok=True)
        path.write_text(encoded, encoding="utf-8")
    command = [
        str(args.cli.resolve()), "generate", "--backend", "kotlin",
        "--backend-path", str(args.worker.resolve()), "--platform", "windows",
        "--config", path.name,
    ]
    if args.check:
        command.append("--check")
    try:
        result = subprocess.run(command, cwd=work, check=False)
    except OSError as exc:
        print(f"could not execute natigen-cli: {exc}", file=sys.stderr)
        return 1
    if result.returncode:
        return result.returncode
    output = work / "generated/windows/natigen_win32.def"
    if not output.is_file() or not output.stat().st_size:
        print(f"Natigen did not produce the expected non-empty definition: {output}", file=sys.stderr)
        return 1
    print(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
