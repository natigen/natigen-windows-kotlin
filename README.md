# Natigen Windows Kotlin

Kotlin/Native bindings generated from Microsoft's Win32 C headers using [Natigen](https://github.com/natigen/natigen-cli) and its [Kotlin backend](https://github.com/natigen/natigen-kotlin).

**Status:** bootstrap. No generated package or Windows runtime support has been verified yet.

The first target is Kotlin/Native `mingwX64`. The first module is a small Kernel32 slice, beginning with uptime via `GetTickCount64`. Broader Win32 coverage will be added in verified modules. This repository is not the Windows SDK and does not redistribute Microsoft SDK headers, import libraries, metadata, or binaries.

See [the implementation plan](plan.md).
