# Win32 bindings plan

## First working slice

- Pin the exact Natigen CLI/backend revisions, Kotlin/Native version, libclang version, and a Microsoft Windows SDK version. Use installed SDK headers; discover the root and version explicitly and resolve the required SDK include directories. Keep local SDK paths out of distributed artifacts.
- Generate a real Kotlin/Native cinterop definition from the Win32 C headers using Natigen's Kotlin C backend. Use a narrow Kernel32 fixture first. Record the actual target triple and Windows version macros; do not silently parse against host macOS or GNU substitute headers.
- Verify that the emitted definition contains only supported options, can be consumed by the `mingwX64` cinterop compiler, and links Kernel32. If the Microsoft SDK parsing ABI and Kotlin/Native's MinGW ABI or headers cannot be made compatible, stop and report the mismatch; do not present a header-only generation as working bindings.
- Compile and run an uptime example on Windows x64. Exercise two consecutive `GetTickCount64` calls and verify nondecreasing 64-bit values. Compare the Natigen path with a minimal C reference for type width and runtime behavior. No mock or non-Windows stub counts as native acceptance.
- Generate twice in fresh directories, compare outputs, and run Natigen's check mode. Normalize only explicitly identified installation paths; fail on other differences.
- Keep CI isolated and unprivileged. Default tests do not require secrets. Do not package or release until generation, interoperability, and runtime checks pass.

## Expand by module

1. Kernel32 system and time functions; file, process, and synchronization APIs after ownership and error conventions are explicit.
2. User32 window, display, message, and input declarations; GDI where needed. Verify Unicode W entry points, callback lifetimes and calling conventions, pointer-sized aliases, and layout of representative structs/unions.
3. Additional Windows system modules as needed. Track each module's header, import library, SDK/minimum OS, API allowlist, ABI checks, and runtime acceptance.
4. Evaluate arm64 and x86 independently after checking Kotlin/Native target support. COM and WinRT projections are separate work; the C backend does not imply support for WinMD or C++ interfaces.

Raw bindings stay separate from optional Kotlin convenience wrappers. Preserve Win32 return/error behavior, encoding, memory ownership, and handle lifetimes. Generated module coverage, unsupported macros, and limitations must be explicit.

References: [Windows SDK](https://learn.microsoft.com/windows/apps/windows-sdk/), [Windows headers](https://learn.microsoft.com/windows/win32/winprog/using-the-windows-headers), [Kotlin cinterop definitions](https://kotlinlang.org/docs/native-definition-file.html).
