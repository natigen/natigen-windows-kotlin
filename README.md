# Natigen Windows Kotlin

Kotlin/Native bindings generated from Microsoft's Win32 C headers using [Natigen](https://github.com/natigen/natigen-cli) and its [Kotlin backend](https://github.com/natigen/natigen-kotlin).

**Status:** bootstrap. Ten generated modules cross-compile and link for `mingwX64`; CI runs the linked sample on a Windows x64 runner. No package is published yet.

The first target is Kotlin/Native `mingwX64`. The first module is a small Kernel32 slice, beginning with uptime via `GetTickCount64`. Broader Win32 coverage will be added in verified modules. This repository is not the Windows SDK and does not redistribute Microsoft SDK headers, import libraries, metadata, or binaries.

See [the implementation plan](plan.md).

## T1: Win32 SDK inventory and C binding pilot

This pilot follows natigen-macos-kotlin's T1. It generates only Win32 C headers that Kotlin/Native does not already ship, and it reuses `platform.windows` types (`HANDLE`, `DWORD`) rather than duplicating them.

| Module | Header | Import library | Binding source | mingwX64 evidence |
| --- | --- | --- | --- | --- |
| `toolhelp` | `tlhelp32.h` | kernel32 | natigen-kotlin Windows target + cinterop | generated, cinterop, compiled, linked; PE imports verified |
| `psapi` | `psapi.h` (`PSAPI_VERSION=2`, `K32*` exports) | kernel32 | natigen-kotlin Windows target + cinterop | generated, cinterop, compiled, linked; PE imports verified |
| `sample` | consumer | | `platform.windows` + all modules | `sample.exe` (PE32+ x86-64) links; run on Windows x64 by the CI `runtime` job |

The generator is the Windows target from [natigen-kotlin#9](https://github.com/natigen/natigen-kotlin/pull/9), merged as `bc85eb8`. A `platforms.windows` request is parsed for `x86_64-w64-mingw32` against Kotlin/Native's own MinGW-w64 sysroot (`~/.konan/dependencies/msys2-mingw-w64-x86_64-*`), the same headers cinterop compiles against. `natigen-cli` is still a scaffold, so `tools/generate_module.py` calls `natigen-kotlin --worker` directly with a contract-version-1 request.

## Batch 2: system services

The suggested core Kernel32 headers (`processthreadsapi.h`, `synchapi.h`, `fileapi.h`, `handleapi.h`, `errhandlingapi.h`, `sysinfoapi.h`, `memoryapi.h`, `libloaderapi.h`, `winreg.h`, `shellapi.h`) are **not** generated: `windows.h` already reaches them, so Kotlin/Native's `platform.windows` provides them (see the inventory). Generating them again would duplicate `platform.windows` declarations. Batch 2 instead covers commonly used Win32 headers that Kotlin/Native does not ship:

| Module | Header | Import library | Sample call |
| --- | --- | --- | --- |
| `iphlpapi` | `iphlpapi.h` (after `winsock2.h`) | iphlpapi | `GetNumberOfInterfaces` |
| `wtsapi` | `wtsapi32.h` | wtsapi32 | `WTSQuerySessionInformationW`, `WTSFreeMemory` |
| `userenv` | `userenv.h` | userenv | `GetProfilesDirectoryW` |
| `powrprof` | `powrprof.h` | powrprof | `GetPwrCapabilities` |
| `pdh` | `pdh.h` | pdh | `PdhOpenQueryW`, `PdhCloseQuery` |
| `sddl` | `sddl.h` | advapi32 | `ConvertStringSidToSidW`, `ConvertSidToStringSidW` |
| `aclapi` | `aclapi.h` | advapi32 | `GetNamedSecurityInfoW` |
| `winevt` | `winevt.h` | wevtapi | `EvtOpenChannelEnum`, `EvtClose` |

Every module is generated deterministically (`--check`), passes cinterop for `mingw_x64`, compiles, and is linked into `sample.exe`; `tools/verify_imports.py` checks each sample call in the PE import table. Each module's import library comes from `tools/modules.json` and is added to the definition as `linkerOpts` by `tools/generate_module.py`, because the natigen request schema has no linker options yet and cinterop ignores linker options on its command line.

Probed and not included:

- `dbghelp.h`, `lm.h`: thin wrappers that only include other headers, so the generated `headerFilter` (the requested header only) yields an empty binding. They need the generator to accept several filtered headers.
- `pathcch.h`: generates and passes cinterop, but MinGW-w64 7.0.0 has no `pathcch` import library, so nothing would link.
- `setupapi.h`, `winternl.h`, `versionhelpers.h`, `avrt.h`, `ntsecapi.h`: generate and pass cinterop; left for a later batch. `winternl.h` is mostly undocumented NT internals, and `versionhelpers.h` is static inline functions that Kotlin cannot call without a C shim.

### Reproduce locally

You need Kotlin/Native 2.5.0 with its MinGW-w64 sysroot (any mingwX64 build downloads it), Python 3, and the `mise` tools. Build natigen-kotlin from `main` (`gradle :cli:linkDebugExecutableMacosArm64`) first; its binary is `cli/build/bin/macosArm64/debugExecutable/natigen.kexe`.

```sh
mise install
mise x -- gradle :sample:linkReleaseExecutableMingwX64 -PnatigenKotlin=/path/to/natigen.kexe
python3 tools/verify_imports.py sample/build/bin/mingwX64/releaseExecutable/sample.exe --objdump "$(brew --prefix llvm)/bin/llvm-objdump"
python3 tools/generate_module.py --module toolhelp --natigen-kotlin /path/to/natigen.kexe --output .build/toolhelp.def --check
python3 -m unittest discover -s tools -p 'test_*.py' -v
```

Each build regenerates the definition with `--check` (two runs, byte-identical). Generated definitions and KLIBs stay in `build/`. On Windows x64, `sample.exe` prints `PASS: Toolhelp found process ...` and `PASS: IP Helper ... interfaces; ...`, and exits nonzero if any call fails.

### Inventory

```sh
python3 tools/inventory_sdk.py --sysroot ~/.konan/dependencies/msys2-mingw-w64-x86_64-2   --native-home ~/.konan/kotlin-native-prebuilt-macos-aarch64-2.5.0   --clang "$(brew --prefix llvm)/bin/clang" --output .build/inventory.json
cmp inventory/mingw-w64-7.0.0-kn-2.5.0.json .build/inventory.json
```

The snapshot covers MinGW-w64 7.0.0 (Kotlin/Native 2.5.0 `msys2-mingw-w64-x86_64-2`). It holds relative header names, import-library names, and which Kotlin/Native `mingw_x64` platform library provides each header, either directly (named in its `.def`) or transitively (reached by `clang -M` and allowed by its `headerFilter`). It has no header contents and no local paths. Counts: 1475 headers, 52 provided directly, 191 transitively, 1232 candidates; 857 import libraries. Candidate status does not establish that an API is public, available on a given Windows version, ABI-correct, or bindable.

### Limitations

- Headers are MinGW-w64's, not the Microsoft Windows SDK. Kotlin/Native links `mingwX64` against MinGW-w64 import libraries, so these match the linker. APIs newer than MinGW-w64 7.0.0 are absent. The generation experiment from #1 (see below) explores the MSVC/Microsoft SDK route separately.
- x86_64 only. Kotlin/Native has no Windows ARM64 target.
- Runtime acceptance is one smoke call per module, in CI on a GitHub-hosted `windows-2025` runner. There are no behavioral tests beyond those calls.
- CI builds natigen-kotlin (pinned revision) on `ubuntu-24.04`, generates every definition, runs cinterop, links `sample.exe` for `mingwX64`, checks its PE imports, and runs it on Windows. It also runs the tool unit tests and the workflow drift check.
- Import libraries are added as `linkerOpts` by `tools/generate_module.py`, not by natigen (no `linker_opts` in the request schema yet).
- The generator filters each definition to one header, so umbrella headers (`dbghelp.h`, `lm.h`) cannot be bound yet.
- No WinMD/WinRT and no COM classes. Unicode `W` entry points are used (`-DUNICODE`).
## Generation experiment

Install Microsoft's Windows SDK and provide the native Natigen CLI and Kotlin worker binaries for the generation host. Use a pinned SDK version and explicit paths. For example, in PowerShell:

```powershell
python tools/generate_win32.py --sdk-include 'C:/Program Files (x86)/Windows Kits/10/Include' --sdk-version 10.0.26100.0 --cli ./natigen-cli.exe --worker ./natigen-kotlin.exe
```

The command uses SDK C headers and the MSVC target for parsing, and writes a local `.def` to `.natigen-work/generated/windows/`. Re-run with `--check` after generation. The example requires compatible Windows executables; it does not establish availability of an upstream Windows worker. The generated definition and its SDK-dependent flags are experimental until verified by Kotlin/Native cinterop and a Windows runtime test. Do not commit the work directory.

Run the platform-independent launcher configuration tests with `python -m unittest discover -s tests`.
