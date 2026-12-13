@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import pdh.PDH_FMT_COUNTERVALUE
import pdh.PdhAddEnglishCounterW
import pdh.PdhCloseQuery
import pdh.PdhCollectQueryData
import pdh.PdhGetFormattedCounterValue
import pdh.PdhOpenQueryW
import platform.windows.GetCurrentProcess
import platform.windows.GetCurrentProcessId
import platform.windows.HINSTANCE__
import psapi.K32EnumProcessModules
import psapi.K32GetModuleBaseNameW
import psapi.K32GetProcessMemoryInfo
import psapi.PROCESS_MEMORY_COUNTERS

private const val PDH_FMT_LONG_FLAG = 0x00000100u
private const val PDH_FMT_LARGE_FLAG = 0x00000400u
private const val MODULE_BUFFER_SIZE = 1024
private const val THREAD_COUNT_TOLERANCE = 4
private const val MIN_WORKING_SET_RATIO = 0.25
private const val MAX_WORKING_SET_RATIO = 4.0

/** The value of a single-sample PDH counter of this process, formatted as a 64-bit integer. */
private fun selfCounter(counter: String, flags: UInt): Long = memScoped {
    val query = alloc<COpaquePointerVar>()
    expectEquals(0, PdhOpenQueryW(null, 0u, query.ptr), "PdhOpenQueryW")
    try {
        val handle = alloc<COpaquePointerVar>()
        val path = "\\Process(${selfExeName().removeSuffix(".exe")})\\$counter"
        expectEquals(0, PdhAddEnglishCounterW(query.value, path, 0u, handle.ptr), "PdhAddEnglishCounterW('$path')")
        expectEquals(0, PdhCollectQueryData(query.value), "PdhCollectQueryData")
        val value = alloc<PDH_FMT_COUNTERVALUE>()
        expectEquals(0, PdhGetFormattedCounterValue(handle.value, flags, null, value.ptr), "PdhGetFormattedCounterValue('$path')")
        if (flags == PDH_FMT_LARGE_FLAG) value.largeValue else value.longValue.toLong()
    } finally {
        PdhCloseQuery(query.value)
    }
}

/** Scenarios that combine several generated modules, reported as module "cross". */
fun crossCases(): List<TestCase> = suite("cross") {
    case("toolhelp_and_psapi_list_the_same_modules_for_this_process") {
        val fromToolhelp = listModules(GetCurrentProcessId()).map { it.name.lowercase() }.toSet()
        val fromPsapi = memScoped {
            val modules = allocArray<CPointerVar<HINSTANCE__>>(MODULE_BUFFER_SIZE)
            val needed = alloc<UIntVar>()
            check(K32EnumProcessModules(GetCurrentProcess(), modules, (MODULE_BUFFER_SIZE * sizeOf<CPointerVar<HINSTANCE__>>()).toUInt(), needed.ptr) != 0) { "K32EnumProcessModules failed" }
            (0 until needed.value.toInt() / sizeOf<CPointerVar<HINSTANCE__>>().toInt()).map { index ->
                val name = allocArray<UShortVar>(MAX_PATH_CHARS)
                check(K32GetModuleBaseNameW(GetCurrentProcess(), modules[index], name, MAX_PATH_CHARS.toUInt()) > 0u) { "no module name" }
                name.wide().lowercase()
            }.toSet()
        }
        // A DLL can load between the two snapshots; the sets must still nearly coincide.
        val difference = (fromToolhelp - fromPsapi) + (fromPsapi - fromToolhelp)
        expect(difference.size <= 2) { "module lists differ: $difference" }
        expect(fromToolhelp.size >= 3 && fromPsapi.size >= 3) { "too few modules: ${fromToolhelp.size} and ${fromPsapi.size}" }
    }
    case("pdh_process_id_and_thread_count_agree_with_toolhelp") {
        val self = GetCurrentProcessId()
        expectEquals(self.toLong(), selfCounter("ID Process", PDH_FMT_LONG_FLAG), "PDH ID Process")
        val threads = selfCounter("Thread Count", PDH_FMT_LONG_FLAG)
        val toolhelpThreads = listProcesses().single { it.pid == self }.threadCount.toLong()
        expect(kotlin.math.abs(threads - toolhelpThreads) <= THREAD_COUNT_TOLERANCE) { "PDH says $threads threads, toolhelp says $toolhelpThreads" }
        val ownedThreads = listThreads().count { it.ownerPid == self }.toLong()
        expect(kotlin.math.abs(threads - ownedThreads) <= THREAD_COUNT_TOLERANCE) { "PDH says $threads threads, the thread snapshot has $ownedThreads" }
    }
    case("pdh_working_set_is_close_to_the_psapi_working_set") {
        val counted = selfCounter("Working Set", PDH_FMT_LARGE_FLAG).toDouble()
        val measured = memScoped {
            val counters = alloc<PROCESS_MEMORY_COUNTERS>()
            counters.cb = sizeOf<PROCESS_MEMORY_COUNTERS>().toUInt()
            check(K32GetProcessMemoryInfo(GetCurrentProcess(), counters.ptr, counters.cb) != 0) { "K32GetProcessMemoryInfo failed" }
            counters.WorkingSetSize.toDouble()
        }
        val ratio = counted / measured
        expect(ratio in MIN_WORKING_SET_RATIO..MAX_WORKING_SET_RATIO) { "PDH working set $counted vs psapi $measured (ratio $ratio)" }
    }
    case("toolhelp_parent_and_psapi_agree_that_the_parent_is_running") {
        val self = GetCurrentProcessId()
        val parent = listProcesses().single { it.pid == self }.parentPid
        val running = memScoped {
            val ids = allocArray<UIntVar>(4096)
            val needed = alloc<UIntVar>()
            check(psapi.K32EnumProcesses(ids, 4096u * 4u, needed.ptr) != 0) { "K32EnumProcesses failed" }
            (0 until needed.value.toInt() / 4).any { ids[it] == parent }
        }
        if (!running) skip("parent pid $parent has exited, so there is nothing to compare")
        expect(listProcesses().any { it.pid == parent }) { "psapi sees parent $parent but toolhelp does not" }
    }
}
