# Toolchain

| Program | How to install | Why here | Source |
| --- | --- | --- | --- |
| Kotlin/Native 2.5.0 + MinGW-w64 7.0.0 sysroot (`msys2-mingw-w64-x86_64-2`) | Downloaded by the Kotlin Gradle plugin on the first mingwX64 build | Win32 headers, import libraries, cross-linker | https://kotlinlang.org/docs/native-overview.html |
| natigen-kotlin with the Windows target | Build from https://github.com/natigen/natigen-kotlin/pull/9 | Generate cinterop definitions | https://github.com/natigen/natigen-kotlin |
| libclang / clang / llvm-objdump | Homebrew `llvm` | natigen parsing, inventory (`clang -M`), PE import check | https://llvm.org/ |
| Python 3 | Local interpreter | Inventory, generation orchestration, tests | https://www.python.org/ |
| Gradle 9.9.3 / Temurin 21.0.13.1 / CUE 0.18.0 | mise | KMP build, CI workflow generation | https://gradle.org/ / https://adoptium.net/ / https://cuelang.org/ |
