@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import pdh.PDH_COUNTER_PATH_ELEMENTS_W
import pdh.PDH_FMT_COUNTERVALUE
import pdh.PdhAddEnglishCounterW
import pdh.PdhCloseQuery
import pdh.PdhCollectQueryData
import pdh.PdhGetFormattedCounterValue
import pdh.PdhMakeCounterPathW
import pdh.PdhOpenQueryW
import pdh.PdhValidatePathW
import platform.windows.GetCurrentProcessId
import platform.windows.Sleep

private const val PDH_OK = 0
private const val PDH_FMT_LONG_FLAG = 0x00000100u
private const val PDH_FMT_DOUBLE_FLAG = 0x00000200u
private const val PDH_FMT_LARGE_FLAG = 0x00000400u

/** PDH_CSTATUS_VALID_DATA and PDH_CSTATUS_NEW_DATA. */
private const val CSTATUS_VALID_DATA = 0x0u
private const val CSTATUS_NEW_DATA = 0x1u

/** PDH_INVALID_HANDLE, PDH_CSTATUS_NO_OBJECT and PDH_CSTATUS_NO_COUNTER as signed HRESULT-style statuses. */
private const val PDH_INVALID_HANDLE = 0xC0000BBCu
private const val PDH_CSTATUS_NO_OBJECT = 0xC0000BB8u
private const val PDH_CSTATUS_NO_COUNTER = 0xC0000BB9u
private const val SAMPLE_INTERVAL_MILLIS = 1000u

private fun Int.status(): UInt = toUInt()

/** A PDH query that closes itself. */
@OptIn(ExperimentalForeignApi::class)
private fun <T> withQuery(body: MemScope.(COpaquePointer) -> T): T = memScoped {
    val query = alloc<COpaquePointerVar>()
    expectEquals(PDH_OK, PdhOpenQueryW(null, 0u, query.ptr), "PdhOpenQueryW")
    val handle = checkNotNull(query.value) { "null query handle" }
    try {
        body(handle)
    } finally {
        PdhCloseQuery(handle)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun MemScope.addCounter(query: COpaquePointer, path: String): COpaquePointer {
    val counter = alloc<COpaquePointerVar>()
    val status = PdhAddEnglishCounterW(query, path, 0u, counter.ptr)
    if (status != PDH_OK) throw AssertionError("PdhAddEnglishCounterW('$path') returned 0x${status.status().toString(16)}")
    return checkNotNull(counter.value)
}

private class Formatted(val status: Int, val cStatus: UInt, val double: Double, val long: Int)

@OptIn(ExperimentalForeignApi::class)
private fun MemScope.format(counter: COpaquePointer, flags: UInt): Formatted {
    val value = alloc<PDH_FMT_COUNTERVALUE>()
    val type = alloc<UIntVar>()
    val status = PdhGetFormattedCounterValue(counter, flags, type.ptr, value.ptr)
    val double = if (flags and PDH_FMT_DOUBLE_FLAG != 0u) value.doubleValue else 0.0
    val long = if (flags and PDH_FMT_LONG_FLAG != 0u) value.longValue else 0
    return Formatted(status, value.CStatus, double, long)
}

@OptIn(ExperimentalForeignApi::class)
fun pdhCases(): List<TestCase> = suite("pdh") {
    case("processor_time_is_a_percentage_after_two_samples") {
        withQuery { query ->
            val counter = addCounter(query, "\\Processor(_Total)\\% Processor Time")
            expectEquals(PDH_OK, PdhCollectQueryData(query), "first collection")
            // Burn some CPU during the interval so that the rate counter has something to measure.
            val deadline = platform.windows.GetTickCount64() + SAMPLE_INTERVAL_MILLIS.toULong()
            var spin = 0L
            while (platform.windows.GetTickCount64() < deadline) spin++
            expectEquals(PDH_OK, PdhCollectQueryData(query), "second collection")
            val value = format(counter, PDH_FMT_DOUBLE_FLAG)
            expectEquals(PDH_OK, value.status, "PdhGetFormattedCounterValue")
            expect(value.cStatus == CSTATUS_VALID_DATA || value.cStatus == CSTATUS_NEW_DATA) { "counter status ${value.cStatus}" }
            expect(value.double > 0.0 && value.double <= 100.0) { "processor time ${value.double} is outside (0, 100] after busy-waiting (spin $spin)" }
        }
    }
    case("available_memory_is_a_positive_long") {
        withQuery { query ->
            val counter = addCounter(query, "\\Memory\\Available MBytes")
            expectEquals(PDH_OK, PdhCollectQueryData(query), "collection")
            val value = format(counter, PDH_FMT_LONG_FLAG)
            expectEquals(PDH_OK, value.status, "PdhGetFormattedCounterValue")
            expect(value.long > 64) { "available memory is ${value.long} MB" }
        }
    }
    case("process_id_counter_reports_the_current_pid") {
        withQuery { query ->
            val instance = selfExeName().removeSuffix(".exe")
            val counter = addCounter(query, "\\Process($instance)\\ID Process")
            expectEquals(PDH_OK, PdhCollectQueryData(query), "collection")
            val value = format(counter, PDH_FMT_LONG_FLAG)
            expectEquals(PDH_OK, value.status, "PdhGetFormattedCounterValue")
            expectEquals(GetCurrentProcessId().toInt(), value.long, "ID Process counter of this process")
        }
    }
    case("a_rate_counter_has_no_value_after_one_sample") {
        withQuery { query ->
            val counter = addCounter(query, "\\Processor(_Total)\\% Processor Time")
            expectEquals(PDH_OK, PdhCollectQueryData(query), "collection")
            val value = format(counter, PDH_FMT_DOUBLE_FLAG)
            // A rate needs two samples; PDH reports an invalid-data status rather than a value.
            expect(value.status != PDH_OK || value.cStatus != CSTATUS_VALID_DATA) { "a single sample produced a valid rate ${value.double}" }
        }
    }
    case("make_counter_path_builds_the_expected_path") {
        memScoped {
            val elements = alloc<PDH_COUNTER_PATH_ELEMENTS_W>()
            elements.szObjectName = "Processor".wcstr.ptr
            elements.szInstanceName = "_Total".wcstr.ptr
            elements.szCounterName = "% Processor Time".wcstr.ptr
            val size = alloc<UIntVar>()
            size.value = 0u
            val probe = PdhMakeCounterPathW(elements.ptr, null, size.ptr, 0u)
            expect(probe != PDH_OK && size.value > 0u) { "sizing call returned $probe with size ${size.value}" }
            val buffer = allocArray<UShortVar>(size.value.toInt())
            expectEquals(PDH_OK, PdhMakeCounterPathW(elements.ptr, buffer, size.ptr, 0u), "PdhMakeCounterPathW")
            expectEquals("\\Processor(_Total)\\% Processor Time", buffer.wide(), "counter path")
        }
    }
    case("invalid_counters_and_handles_are_rejected") {
        withQuery { query ->
            val counter = alloc<COpaquePointerVar>()
            val missingObject = PdhAddEnglishCounterW(query, "\\NoSuchObjectNatigen\\Nothing", 0u, counter.ptr)
            expect(missingObject.status() == PDH_CSTATUS_NO_OBJECT || missingObject.status() == PDH_CSTATUS_NO_COUNTER) { "unknown object returned 0x${missingObject.status().toString(16)}" }
            expect(counter.value == null) { "a counter handle was returned for an unknown object" }
            expect(PdhValidatePathW("\\NoSuchObjectNatigen\\Nothing") != PDH_OK) { "an invalid path validated" }
        }
        expectEquals(PDH_INVALID_HANDLE, PdhCloseQuery(null).status(), "closing a null query")
    }
    case("large_format_of_a_raw_counter_is_nonnegative") {
        withQuery { query ->
            val counter = addCounter(query, "\\System\\Processes")
            expectEquals(PDH_OK, PdhCollectQueryData(query), "collection")
            val value = alloc<PDH_FMT_COUNTERVALUE>()
            val type = alloc<UIntVar>()
            expectEquals(PDH_OK, PdhGetFormattedCounterValue(counter, PDH_FMT_LARGE_FLAG, type.ptr, value.ptr), "PdhGetFormattedCounterValue")
            expect(value.largeValue > 3L) { "process count is ${value.largeValue}" }
            val snapshotCount = listProcesses().size.toLong()
            expect(kotlin.math.abs(snapshotCount - value.largeValue) <= 25) { "System\\Processes says @{value.largeValue}, toolhelp lists @snapshotCount" }
        }
    }
}
