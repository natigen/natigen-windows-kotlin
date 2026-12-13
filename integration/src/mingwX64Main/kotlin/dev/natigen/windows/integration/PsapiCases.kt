@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentProcessId
import platform.windows.HINSTANCE__
import platform.windows.OpenProcess
import psapi.K32EnumProcessModules
import psapi.K32EnumProcesses
import psapi.K32GetModuleBaseNameW
import psapi.K32GetModuleFileNameExW
import psapi.K32GetModuleInformation
import psapi.K32GetPerformanceInfo
import psapi.K32GetProcessMemoryInfo
import psapi.PERFORMANCE_INFORMATION
import psapi.PROCESS_MEMORY_COUNTERS
import psapi.MODULEINFO

/** Access rights for OpenProcess: PROCESS_QUERY_INFORMATION | PROCESS_VM_READ. */
private const val QUERY_AND_READ = 0x0410u

private const val PID_BUFFER_SIZE = 4096
private const val MODULE_BUFFER_SIZE = 1024
private const val PAGE_BYTES = 4096L
private const val ALLOCATION_BYTES = 64L * 1024 * 1024
private const val MIN_GROWTH_BYTES = 32UL * 1024UL * 1024UL

@OptIn(ExperimentalForeignApi::class)
private fun enumProcessIds(): List<UInt> = memScoped {
    val ids = allocArray<UIntVar>(PID_BUFFER_SIZE)
    val needed = alloc<UIntVar>()
    check(K32EnumProcesses(ids, (PID_BUFFER_SIZE * UInt.SIZE_BYTES).toUInt(), needed.ptr) != 0) { "K32EnumProcesses failed: error ${lastError()}" }
    expect(needed.value.toInt() < PID_BUFFER_SIZE * UInt.SIZE_BYTES) { "pid buffer was too small" }
    (0 until needed.value.toInt() / UInt.SIZE_BYTES).map { ids[it] }
}

@OptIn(ExperimentalForeignApi::class)
fun psapiCases(): List<TestCase> = suite("psapi") {
    case("enum_processes_lists_self") {
        val ids = enumProcessIds()
        expect(ids.size > 3) { "expected more than 3 processes, got ${ids.size}" }
        expect(GetCurrentProcessId() in ids) { "self pid is not among ${ids.size} pids" }
        expectEquals(ids.size, ids.toSet().size, "pids are unique")
    }
    case("enum_processes_agrees_with_toolhelp") {
        val psapiIds = enumProcessIds().filter { it != 0u }.toSet()
        val toolhelpIds = listProcesses().map { it.pid }.filter { it != 0u }.toSet()
        // The two snapshots are taken at different instants, so allow short-lived processes to differ.
        val onlyOne = (psapiIds - toolhelpIds).size + (toolhelpIds - psapiIds).size
        expect(onlyOne <= 12) { "psapi and toolhelp differ in $onlyOne pids" }
        expect(GetCurrentProcessId() in psapiIds && GetCurrentProcessId() in toolhelpIds) { "self is missing in one of them" }
    }
    case("module_base_name_and_file_name_of_self") {
        memScoped {
            val base = allocArray<UShortVar>(MAX_PATH_CHARS)
            val path = allocArray<UShortVar>(MAX_PATH_CHARS)
            val baseLength = K32GetModuleBaseNameW(GetCurrentProcess(), null, base, MAX_PATH_CHARS.toUInt())
            val pathLength = K32GetModuleFileNameExW(GetCurrentProcess(), null, path, MAX_PATH_CHARS.toUInt())
            val baseName = base.wide()
            val fullPath = path.wide()
            expectEquals(baseName.length.toUInt(), baseLength, "base name length")
            expectEquals(fullPath.length.toUInt(), pathLength, "path length")
            expect(baseName.lowercase().endsWith(".exe")) { "base name is '$baseName'" }
            expect(fullPath.lowercase().endsWith(baseName.lowercase())) { "path '$fullPath' does not end with '$baseName'" }
            expect(fullPath.length > baseName.length && fullPath[1] == ':') { "path '$fullPath' is not absolute" }
            expectEquals(baseName.lowercase(), listProcesses().single { it.pid == GetCurrentProcessId() }.exeFile.lowercase(), "psapi and toolhelp agree on the exe name")
        }
    }
    case("module_name_is_truncated_to_a_small_buffer") {
        memScoped {
            // The buffer has a fifth, zeroed character so that a name cut off without a terminator still reads back.
            val tiny = allocArray<UShortVar>(5)
            val length = K32GetModuleBaseNameW(GetCurrentProcess(), null, tiny, 4u)
            expect(length in 3u..4u) { "a 4 character buffer returned length $length" }
            // Windows copies at most nSize - 1 characters and terminates the result, even though it reports nSize.
            val truncated = tiny.wide()
            expect(truncated.length in 3..4 && selfExeName().startsWith(truncated)) { "truncated name is '$truncated' for '${selfExeName()}'" }
        }
    }
    case("process_memory_counters_are_sane_and_track_an_allocation") {
        memScoped {
            val counters = alloc<PROCESS_MEMORY_COUNTERS>()
            val size = sizeOf<PROCESS_MEMORY_COUNTERS>().toUInt()
            counters.cb = size
            check(K32GetProcessMemoryInfo(GetCurrentProcess(), counters.ptr, size) != 0) { "K32GetProcessMemoryInfo failed: error ${lastError()}" }
            expect(counters.WorkingSetSize > 0UL) { "working set is 0" }
            expect(counters.PeakWorkingSetSize >= counters.WorkingSetSize) { "peak ${counters.PeakWorkingSetSize} < current ${counters.WorkingSetSize}" }
            expect(counters.PageFaultCount > 0u) { "no page faults" }
            expect(counters.WorkingSetSize < 4UL * 1024UL * 1024UL * 1024UL) { "working set ${counters.WorkingSetSize} is implausibly large" }
            val peakBefore = counters.PeakWorkingSetSize
            val block = nativeHeap.allocArray<ByteVar>(ALLOCATION_BYTES)
            try {
                var offset = 0L
                while (offset < ALLOCATION_BYTES) {
                    block[offset] = 1
                    offset += PAGE_BYTES
                }
                check(K32GetProcessMemoryInfo(GetCurrentProcess(), counters.ptr, size) != 0) { "second K32GetProcessMemoryInfo failed" }
                expect(counters.PeakWorkingSetSize >= peakBefore + MIN_GROWTH_BYTES) { "touching 64 MiB moved the peak working set from $peakBefore to ${counters.PeakWorkingSetSize}" }
            } finally {
                nativeHeap.free(block.rawValue)
            }
        }
    }
    case("enum_process_modules_and_module_information") {
        memScoped {
            val modules = allocArray<CPointerVar<HINSTANCE__>>(MODULE_BUFFER_SIZE)
            val needed = alloc<UIntVar>()
            check(K32EnumProcessModules(GetCurrentProcess(), modules, (MODULE_BUFFER_SIZE * sizeOf<CPointerVar<HINSTANCE__>>()).toUInt(), needed.ptr) != 0) { "K32EnumProcessModules failed: error ${lastError()}" }
            val count = needed.value.toInt() / sizeOf<CPointerVar<HINSTANCE__>>().toInt()
            expect(count >= 3) { "expected at least 3 modules, got $count" }
            val names = (0 until count).map { index ->
                val name = allocArray<UShortVar>(MAX_PATH_CHARS)
                expect(K32GetModuleBaseNameW(GetCurrentProcess(), modules[index], name, MAX_PATH_CHARS.toUInt()) > 0u) { "no name for module $index" }
                name.wide().lowercase()
            }
            expectEquals(selfExeName().lowercase(), names.first(), "first module is the executable")
            expect("kernel32.dll" in names && "ntdll.dll" in names) { "system DLLs are missing from $names" }
            val info = alloc<MODULEINFO>()
            check(K32GetModuleInformation(GetCurrentProcess(), modules[0], info.ptr, sizeOf<MODULEINFO>().toUInt()) != 0) { "K32GetModuleInformation failed: error ${lastError()}" }
            expect(info.lpBaseOfDll == modules[0]) { "base of the first module differs from its handle" }
            expect(info.SizeOfImage > 0u) { "image size is 0" }
            expect(info.EntryPoint != null) { "entry point is null" }
            val toolhelpSize = listModules(GetCurrentProcessId()).first().size
            expectEquals(toolhelpSize, info.SizeOfImage, "psapi and toolhelp agree on the image size")
        }
    }
    case("open_process_by_pid_and_query_it") {
        val handle = OpenProcess(QUERY_AND_READ, 0, GetCurrentProcessId()) ?: throw AssertionError("OpenProcess failed: error ${lastError()}")
        try {
            memScoped {
                val name = allocArray<UShortVar>(MAX_PATH_CHARS)
                expect(K32GetModuleBaseNameW(handle, null, name, MAX_PATH_CHARS.toUInt()) > 0u) { "no name through the opened handle" }
                expectEquals(selfExeName(), name.wide(), "name through an opened handle")
                val counters = alloc<PROCESS_MEMORY_COUNTERS>()
                counters.cb = sizeOf<PROCESS_MEMORY_COUNTERS>().toUInt()
                check(K32GetProcessMemoryInfo(handle, counters.ptr, counters.cb) != 0) { "memory info through the opened handle failed" }
                expect(counters.WorkingSetSize > 0UL) { "working set is 0" }
            }
        } finally {
            CloseHandle(handle)
        }
    }
    case("performance_information_is_plausible") {
        memScoped {
            val info = alloc<PERFORMANCE_INFORMATION>()
            val size = sizeOf<PERFORMANCE_INFORMATION>().toUInt()
            info.cb = size
            check(K32GetPerformanceInfo(info.ptr, size) != 0) { "K32GetPerformanceInfo failed: error ${lastError()}" }
            expect(info.PageSize == 4096UL) { "page size is ${info.PageSize}" }
            expect(info.PhysicalTotal > 0UL && info.PhysicalAvailable <= info.PhysicalTotal) { "physical memory ${info.PhysicalAvailable}/${info.PhysicalTotal} pages" }
            expect(info.CommitTotal <= info.CommitLimit) { "commit ${info.CommitTotal} exceeds limit ${info.CommitLimit}" }
            expect(info.ProcessCount > 3u && info.ThreadCount > info.ProcessCount && info.HandleCount > info.ProcessCount) { "counts: processes ${info.ProcessCount}, threads ${info.ThreadCount}, handles ${info.HandleCount}" }
        }
    }
    case("enum_processes_truncates_to_the_buffer_size") {
        memScoped {
            val needed = alloc<UIntVar>()
            val ids = allocArray<UIntVar>(1)
            // A buffer that holds one pid still succeeds and reports how many bytes it filled.
            check(K32EnumProcesses(ids, UInt.SIZE_BYTES.toUInt(), needed.ptr) != 0) { "K32EnumProcesses failed: error ${lastError()}" }
            expectEquals(UInt.SIZE_BYTES.toUInt(), needed.value, "bytes written to a one-entry buffer")
        }
    }
}
