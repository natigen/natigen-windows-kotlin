# T1 done (partial)

- Generator: natigen-kotlin#9 adds the Windows target (mingwX64 triple, K/N MinGW-w64 sysroot, MinGW system include dirs, forced includes as leading headers).
- Inventory: `inventory/mingw-w64-7.0.0-kn-2.5.0.json` (1475 headers, 1232 not provided by K/N platform libraries).
- Pilot: `toolhelp` (`tlhelp32.h`) and `psapi` (`psapi.h`) generated deterministically (`--check`), cinterop mingw_x64 OK, `sample.exe` linked from macOS arm64 with the expected KERNEL32 imports; 7 Python unit tests pass.
- Open: runtime on Windows x64; native generation in CI once natigen-kotlin#9 is merged and released.
