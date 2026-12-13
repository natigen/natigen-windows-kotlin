@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import platform.windows.CloseHandle
import platform.windows.GetCurrentProcessId
import platform.windows.GetCurrentThreadId
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import toolhelp.CreateToolhelp32Snapshot
import toolhelp.MODULEENTRY32W
import toolhelp.Module32FirstW
import toolhelp.Module32NextW
import toolhelp.PROCESSENTRY32W
import toolhelp.Process32FirstW
import toolhelp.Process32NextW
import toolhelp.TH32CS_SNAPMODULE
import toolhelp.TH32CS_SNAPMODULE32
import toolhelp.TH32CS_SNAPPROCESS
import toolhelp.TH32CS_SNAPTHREAD
import toolhelp.THREADENTRY32
import toolhelp.Thread32First
import toolhelp.Thread32Next

/** A process from a Toolhelp snapshot. */
data class ProcessInfo(val pid: UInt, val parentPid: UInt, val threadCount: UInt, val exeFile: String)

/** A loaded module from a Toolhelp snapshot. */
data class ModuleInfo(val name: String, val path: String, val size: UInt, val baseIsNull: Boolean)

/** A thread from a Toolhelp snapshot: thread id and owning process id. */
data class ThreadInfo(val tid: UInt, val ownerPid: UInt)

@OptIn(ExperimentalForeignApi::class)
private fun <T> withSnapshot(flags: Int, pid: UInt, body: (HANDLE) -> T): T {
    val snapshot = CreateToolhelp32Snapshot(flags.toUInt(), pid)
    check(snapshot != null && snapshot != INVALID_HANDLE_VALUE) { "CreateToolhelp32Snapshot($flags, $pid) failed: error ${lastError()}" }
    try {
        return body(snapshot)
    } finally {
        CloseHandle(snapshot)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun listProcesses(): List<ProcessInfo> = withSnapshot(TH32CS_SNAPPROCESS, 0u) { snapshot ->
    memScoped {
        val entry = alloc<PROCESSENTRY32W>()
        entry.dwSize = sizeOf<PROCESSENTRY32W>().toUInt()
        val found = mutableListOf<ProcessInfo>()
        var ok = Process32FirstW(snapshot, entry.ptr) != 0
        while (ok) {
            found += ProcessInfo(entry.th32ProcessID, entry.th32ParentProcessID, entry.cntThreads, entry.szExeFile.toKString())
            ok = Process32NextW(snapshot, entry.ptr) != 0
        }
        found
    }
}

@OptIn(ExperimentalForeignApi::class)
fun listModules(pid: UInt): List<ModuleInfo> = withSnapshot(TH32CS_SNAPMODULE or TH32CS_SNAPMODULE32, pid) { snapshot ->
    memScoped {
        val entry = alloc<MODULEENTRY32W>()
        entry.dwSize = sizeOf<MODULEENTRY32W>().toUInt()
        val found = mutableListOf<ModuleInfo>()
        var ok = Module32FirstW(snapshot, entry.ptr) != 0
        while (ok) {
            found += ModuleInfo(entry.szModule.toKString(), entry.szExePath.toKString(), entry.modBaseSize, entry.modBaseAddr == null)
            ok = Module32NextW(snapshot, entry.ptr) != 0
        }
        found
    }
}

@OptIn(ExperimentalForeignApi::class)
fun listThreads(): List<ThreadInfo> = withSnapshot(TH32CS_SNAPTHREAD, 0u) { snapshot ->
    memScoped {
        val entry = alloc<THREADENTRY32>()
        entry.dwSize = sizeOf<THREADENTRY32>().toUInt()
        val found = mutableListOf<ThreadInfo>()
        var ok = Thread32First(snapshot, entry.ptr) != 0
        while (ok) {
            found += ThreadInfo(entry.th32ThreadID, entry.th32OwnerProcessID)
            ok = Thread32Next(snapshot, entry.ptr) != 0
        }
        found
    }
}

/** A module name or path of the self process, lowercased, for case-insensitive comparison. */
private fun List<ModuleInfo>.names() = map { it.name.lowercase() }

@OptIn(ExperimentalForeignApi::class)
fun toolhelpCases(): List<TestCase> = suite("toolhelp") {
    case("process_snapshot_lists_self_with_sane_fields") {
        val self = GetCurrentProcessId()
        val processes = listProcesses()
        expect(processes.size > 3) { "expected more than 3 processes, got ${processes.size}" }
        val me = processes.singleOrNull { it.pid == self } ?: throw AssertionError("pid $self is not in the snapshot of ${processes.size} processes")
        expect(me.exeFile.lowercase().endsWith(".exe")) { "exe file of self is '${me.exeFile}'" }
        expect(me.threadCount >= 1u) { "self has ${me.threadCount} threads" }
        expect(me.parentPid != 0u && me.parentPid != self) { "self parent pid is ${me.parentPid}" }
    }
    case("process_snapshot_has_system_processes_and_unique_pids") {
        val processes = listProcesses()
        expect(processes.any { it.pid == 0u }) { "no System Idle Process (pid 0)" }
        expect(processes.any { it.exeFile.equals("System", ignoreCase = true) }) { "no System process" }
        expect(processes.any { it.exeFile.equals("svchost.exe", ignoreCase = true) }) { "no svchost.exe" }
        expectEquals(processes.size, processes.map { it.pid }.toSet().size, "process ids are unique")
    }
    case("parent_process_is_in_the_snapshot") {
        val self = GetCurrentProcessId()
        val processes = listProcesses()
        val parentPid = processes.single { it.pid == self }.parentPid
        // The parent may already have exited when the runner started this exe through a wrapper shell.
        val parent = processes.firstOrNull { it.pid == parentPid } ?: skip("parent pid $parentPid has already exited")
        expect(parent.exeFile.isNotEmpty()) { "parent has no exe name" }
    }
    case("module_snapshot_of_self_lists_exe_and_system_dlls") {
        val self = GetCurrentProcessId()
        val modules = listModules(self)
        expect(modules.size >= 3) { "expected at least 3 modules, got ${modules.size}" }
        expectEquals(selfExeName().lowercase(), modules.first().name.lowercase(), "first module is the executable")
        expect("kernel32.dll" in modules.names()) { "kernel32.dll is not loaded: ${modules.names()}" }
        expect("ntdll.dll" in modules.names()) { "ntdll.dll is not loaded: ${modules.names()}" }
        for (module in modules) {
            expect(module.size > 0u && !module.baseIsNull) { "module ${module.name} has size ${module.size}, null base ${module.baseIsNull}" }
            expect(module.path.contains("\\") || module.path.contains("/")) { "module ${module.name} has no directory in '${module.path}'" }
        }
    }
    case("module_snapshot_sees_a_dll_loaded_after_the_first_snapshot") {
        val self = GetCurrentProcessId()
        val before = listModules(self).names()
        // winmm.dll is not linked by this program; LoadLibraryW adds it to the module list.
        val library = platform.windows.LoadLibraryW("winmm.dll") ?: skip("winmm.dll cannot be loaded")
        try {
            val after = listModules(self).names()
            expect("winmm.dll" !in before) { "winmm.dll was already loaded" }
            expect("winmm.dll" in after) { "winmm.dll is missing after LoadLibraryW: $after" }
            expect(after.size > before.size) { "module count did not grow: ${before.size} -> ${after.size}" }
        } finally {
            platform.windows.FreeLibrary(library)
        }
    }
    case("thread_snapshot_contains_the_current_thread") {
        val self = GetCurrentProcessId()
        val threads = listThreads()
        expect(threads.size > 20) { "expected many threads system-wide, got ${threads.size}" }
        val mine = threads.filter { it.ownerPid == self }
        expect(mine.isNotEmpty()) { "no threads owned by $self" }
        expect(mine.any { it.tid == GetCurrentThreadId() }) { "current thread ${GetCurrentThreadId()} is not among ${mine.map { it.tid }}" }
        val processThreads = listProcesses().single { it.pid == self }.threadCount
        expect(mine.size.toUInt() <= processThreads + 2u && mine.size.toUInt() + 2u >= processThreads) { "thread snapshot has ${mine.size} but the process entry says $processThreads" }
    }
    case("snapshot_of_a_missing_process_fails") {
        val handle = CreateToolhelp32Snapshot((TH32CS_SNAPMODULE or TH32CS_SNAPMODULE32).toUInt(), MISSING_PID)
        try {
            expect(handle == null || handle == INVALID_HANDLE_VALUE) { "a snapshot of pid @MISSING_PID unexpectedly succeeded" }
        } finally {
            if (handle != null && handle != INVALID_HANDLE_VALUE) CloseHandle(handle)
        }
    }
}

/** A process id that cannot exist: pids are multiples of 4 and well below this. */
private const val MISSING_PID = 0x7FFFFFF1u
