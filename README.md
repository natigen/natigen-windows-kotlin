# Natigen Windows Kotlin

Kotlin/Native bindings generated from Microsoft's Win32 C headers using [Natigen](https://github.com/natigen/natigen-cli) and its [Kotlin backend](https://github.com/natigen/natigen-kotlin).

**Status:** bootstrap. No generated package or Windows runtime support has been verified yet.

The first target is Kotlin/Native `mingwX64`. The first module is a small Kernel32 slice, beginning with uptime via `GetTickCount64`. Broader Win32 coverage will be added in verified modules. This repository is not the Windows SDK and does not redistribute Microsoft SDK headers, import libraries, metadata, or binaries.

See [the implementation plan](plan.md).

## T1: Win32 SDK inventory and C binding pilot

This pilot follows natigen-macos-kotlin's T1. It generates only Win32 C headers that Kotlin/Native does not already ship, and it reuses `platform.windows` types (`HANDLE`, `DWORD`) rather than duplicating them.

| Module | Header | Import library | Binding source | mingwX64 evidence |
| --- | --- | --- | --- | --- |
| `toolhelp` | `tlhelp32.h` | kernel32 | natigen-kotlin Windows target + cinterop | generated, cinterop, compiled, linked; PE imports verified |
| `psapi` | `psapi.h` (`PSAPI_VERSION=2`, `K32*` exports) | kernel32 | natigen-kotlin Windows target + cinterop | generated, cinterop, compiled, linked; PE imports verified |
| `sample` | consumer | | `platform.windows` + both modules | `sample.exe` (PE32+ x86-64) links; **runtime not exercised** (no Windows host) |

The generator is the Windows target in [natigen-kotlin#9](https://github.com/natigen/natigen-kotlin/pull/9), not yet merged. A `platforms.windows` request is parsed for `x86_64-w64-mingw32` against Kotlin/Native's own MinGW-w64 sysroot (`~/.konan/dependencies/msys2-mingw-w64-x86_64-*`), the same headers cinterop compiles against. `natigen-cli` is still a scaffold, so `tools/generate_module.py` calls `natigen-kotlin --worker` directly with a contract-version-1 request.

### Reproduce locally

You need Kotlin/Native 2.5.0 with its MinGW-w64 sysroot (any mingwX64 build downloads it), Python 3, and the `mise` tools. Build natigen-kotlin from the PR branch first; its binary is `cli/build/bin/macosArm64/debugExecutable/natigen.kexe`.

```sh
mise install
mise x -- gradle :sample:linkReleaseExecutableMingwX64 -PnatigenKotlin=/path/to/natigen.kexe
python3 tools/verify_imports.py sample/build/bin/mingwX64/releaseExecutable/sample.exe --objdump "$(brew --prefix llvm)/bin/llvm-objdump"
python3 tools/generate_module.py --module toolhelp --natigen-kotlin /path/to/natigen.kexe --output .build/toolhelp.def --check
python3 -m unittest discover -s tools -p 'test_*.py' -v
```

Each build regenerates the definition with `--check` (two runs, byte-identical). Generated definitions and KLIBs stay in `build/`. The `sample.exe` prints `PASS: Toolhelp found process ...; PSAPI working set ... bytes` when run on Windows x64, which has not been done yet.

### Inventory

```sh
python3 tools/inventory_sdk.py --sysroot ~/.konan/dependencies/msys2-mingw-w64-x86_64-2   --native-home ~/.konan/kotlin-native-prebuilt-macos-aarch64-2.5.0   --clang "$(brew --prefix llvm)/bin/clang" --output .build/inventory.json
cmp inventory/mingw-w64-7.0.0-kn-2.5.0.json .build/inventory.json
```

The snapshot covers MinGW-w64 7.0.0 (Kotlin/Native 2.5.0 `msys2-mingw-w64-x86_64-2`). It holds relative header names, import-library names, and which Kotlin/Native `mingw_x64` platform library provides each header, either directly (named in its `.def`) or transitively (reached by `clang -M` and allowed by its `headerFilter`). It has no header contents and no local paths. Counts: 1475 headers, 52 provided directly, 191 transitively, 1232 candidates; 857 import libraries. Candidate status does not establish that an API is public, available on a given Windows version, ABI-correct, or bindable.

### Limitations

- Headers are MinGW-w64's, not the Microsoft Windows SDK. Kotlin/Native links `mingwX64` against MinGW-w64 import libraries, so these match the linker. APIs newer than MinGW-w64 7.0.0 are absent. The generation experiment from #1 (see below) explores the MSVC/Microsoft SDK route separately.
- x86_64 only. Kotlin/Native has no Windows ARM64 target.
- No runtime acceptance: there is no Windows host or CI runner here, and Wine is not installed. Linking and the PE import table are the only evidence.
- CI runs the tool unit tests and checks for workflow drift only. Native generation needs the unmerged natigen-kotlin Windows target and a K/N MinGW sysroot, so it stays local for now.
- No WinMD/WinRT and no COM classes. Unicode `W` entry points are used (`-DUNICODE`).
## Generation experiment

Install Microsoft's Windows SDK and provide the native Natigen CLI and Kotlin worker binaries for the generation host. Use a pinned SDK version and explicit paths. For example, in PowerShell:

```powershell
python tools/generate_win32.py --sdk-include 'C:/Program Files (x86)/Windows Kits/10/Include' --sdk-version 10.0.26100.0 --cli ./natigen-cli.exe --worker ./natigen-kotlin.exe
```

The command uses SDK C headers and the MSVC target for parsing, and writes a local `.def` to `.natigen-work/generated/windows/`. Re-run with `--check` after generation. The example requires compatible Windows executables; it does not establish availability of an upstream Windows worker. The generated definition and its SDK-dependent flags are experimental until verified by Kotlin/Native cinterop and a Windows runtime test. Do not commit the work directory.

Run the platform-independent launcher configuration tests with `python -m unittest discover -s tests`.
