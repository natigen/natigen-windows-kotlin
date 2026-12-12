package dev.natigen.windows.sample

import dev.natigen.windows.psapi.currentWorkingSetBytes
import toolhelp.PROCESSENTRY32W
import toolhelp.Process32FirstW
import toolhelp.Process32NextW
import dev.natigen.windows.toolhelp.processSnapshot
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import platform.windows.CloseHandle
import platform.windows.GetCurrentProcessId
import platform.windows.INVALID_HANDLE_VALUE

/**
 * Representative native calls through the generated Win32 bindings. Toolhelp must find this
 * process in a snapshot; PSAPI must report a nonzero working set. Needs Windows x64 to run.
 */
@OptIn(ExperimentalForeignApi::class)
fun main() {
    val self = GetCurrentProcessId()
    val snapshot = processSnapshot()
    check(snapshot != null && snapshot != INVALID_HANDLE_VALUE) { "CreateToolhelp32Snapshot failed" }
    var found = false
    try {
        memScoped {
            val entry = alloc<PROCESSENTRY32W>()
            entry.dwSize = sizeOf<PROCESSENTRY32W>().toUInt()
            var ok = Process32FirstW(snapshot, entry.ptr) != 0
            while (ok && !found) {
                found = entry.th32ProcessID == self
                ok = Process32NextW(snapshot, entry.ptr) != 0
            }
        }
    } finally {
        CloseHandle(snapshot)
    }
    check(found) { "process $self is not in its own Toolhelp snapshot" }
    val workingSet = currentWorkingSetBytes()
    check(workingSet != null && workingSet > 0u) { "K32GetProcessMemoryInfo failed" }
    println("PASS: Toolhelp found process $self; PSAPI working set $workingSet bytes")
}
