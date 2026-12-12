# T1: Inventory the Win32 SDK and validate a C binding pilot

Windows counterpart of natigen-macos-kotlin T1. Inventory the Win32 C headers Kotlin/Native mingwX64 can see, record which ones Kotlin/Native's platform libraries already provide, and prove the natigen Windows target on uncovered headers: generate, cinterop, compile, link, and check imports. Then a runtime check on Windows x64.
