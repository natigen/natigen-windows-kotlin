package dev.natigen.windows.psapi

import kotlinx.cinterop.ExperimentalForeignApi
import psapi.K32GetProcessMemoryInfo
import psapi.PROCESS_MEMORY_COUNTERS
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import platform.windows.GetCurrentProcess

/** Thin example over the generated binding: the working set of this process in bytes, or null. */
@OptIn(ExperimentalForeignApi::class)
fun currentWorkingSetBytes(): ULong? = memScoped {
    val counters = alloc<PROCESS_MEMORY_COUNTERS>()
    val size = sizeOf<PROCESS_MEMORY_COUNTERS>().toUInt()
    counters.cb = size
    if (K32GetProcessMemoryInfo(GetCurrentProcess(), counters.ptr, size) != 0) counters.WorkingSetSize else null
}
