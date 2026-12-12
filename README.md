# Natigen Windows Kotlin

Kotlin/Native bindings generated from Microsoft's Win32 C headers using [Natigen](https://github.com/natigen/natigen-cli) and its [Kotlin backend](https://github.com/natigen/natigen-kotlin).

**Status:** bootstrap. No generated package or Windows runtime support has been verified yet.

The first target is Kotlin/Native `mingwX64`. The first module is a small Kernel32 slice, beginning with uptime via `GetTickCount64`. Broader Win32 coverage will be added in verified modules. This repository is not the Windows SDK and does not redistribute Microsoft SDK headers, import libraries, metadata, or binaries.

See [the implementation plan](plan.md).

## Generation experiment

Install Microsoft's Windows SDK and provide the native Natigen CLI and Kotlin worker binaries for the generation host. Use a pinned SDK version and explicit paths. For example, in PowerShell:

```powershell
python tools/generate_win32.py --sdk-include 'C:/Program Files (x86)/Windows Kits/10/Include' --sdk-version 10.0.26100.0 --cli ./natigen-cli.exe --worker ./natigen-kotlin.exe
```

The command uses SDK C headers and the MSVC target for parsing, and writes a local `.def` to `.natigen-work/generated/windows/`. Re-run with `--check` after generation. The example requires compatible Windows executables; it does not establish availability of an upstream Windows worker. The generated definition and its SDK-dependent flags are experimental until verified by Kotlin/Native cinterop and a Windows runtime test. Do not commit the work directory.

Run the platform-independent launcher configuration tests with `python -m unittest discover -s tests`.
