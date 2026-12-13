@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix._GUID
import platform.windows.GetNativeSystemInfo
import platform.windows.LocalFree
import platform.windows.POWER_INFORMATION_LEVEL
import platform.windows.SYSTEM_INFO
import platform.windows.SYSTEM_POWER_CAPABILITIES
import powrprof.CallNtPowerInformation
import powrprof.GetActivePwrScheme
import powrprof.GetPwrCapabilities
import powrprof.IsPwrHibernateAllowed
import powrprof.IsPwrShutdownAllowed
import powrprof.IsPwrSuspendAllowed
import powrprof.PowerGetActiveScheme
import powrprof.PowerReadFriendlyName

/** POWER_INFORMATION_LEVEL ProcessorInformation. */
private const val STATUS_SUCCESS = 0
private const val STATUS_BUFFER_TOO_SMALL = 0xC0000023u
private const val FRIENDLY_NAME_BUFFER_BYTES = 1024u

/** PROCESSOR_POWER_INFORMATION: Number, MaxMhz, CurrentMhz, MhzLimit, MaxIdleState, CurrentIdleState. */
private const val PROCESSOR_INFO_WORDS = 6
private const val MAX_PERCENT = 100

@OptIn(ExperimentalForeignApi::class)
private fun guidText(guid: _GUID): String {
    val bytes = guid.Data4
    return listOf(
        guid.Data1.toString(16).padStart(8, '0'), guid.Data2.toString(16).padStart(4, '0'), guid.Data3.toString(16).padStart(4, '0'),
        hex(bytes[0].toInt()) + hex(bytes[1].toInt()), (2..7).joinToString("") { hex(bytes[it].toInt()) },
    ).joinToString("-")
}

private fun hex(value: Int): String = (value and 0xFF).toString(16).padStart(2, '0')

@OptIn(ExperimentalForeignApi::class)
fun powrprofCases(): List<TestCase> = suite("powrprof") {
    case("capabilities_are_readable_and_throttle_is_ordered") {
        memScoped {
            val caps = alloc<SYSTEM_POWER_CAPABILITIES>()
            expect(GetPwrCapabilities(caps.ptr).toInt() != 0) { "GetPwrCapabilities failed: error ${lastError()}" }
            // Virtual machines report 0 when the processor cannot be throttled.
            expect(caps.ProcessorMaxThrottle.toInt() in 0..MAX_PERCENT) { "max throttle is ${caps.ProcessorMaxThrottle}" }
            expect(caps.ProcessorMinThrottle <= caps.ProcessorMaxThrottle) { "min throttle ${caps.ProcessorMinThrottle} > max ${caps.ProcessorMaxThrottle}" }
            // Runners usually have no battery; this reports it instead of requiring either value.
            println("INFO powrprof: batteries present = ${caps.SystemBatteriesPresent.toInt() != 0}, S4 = ${caps.SystemS4.toInt() != 0}, S5 = ${caps.SystemS5.toInt() != 0}")
        }
    }
    case("capabilities_agree_with_the_is_allowed_calls") {
        memScoped {
            val caps = alloc<SYSTEM_POWER_CAPABILITIES>()
            check(GetPwrCapabilities(caps.ptr).toInt() != 0) { "GetPwrCapabilities failed" }
            // These helpers report whether the policy allows the action; they can only say yes if the hardware supports it.
            if (IsPwrHibernateAllowed().toInt() != 0) expect(caps.SystemS4.toInt() != 0) { "hibernate allowed but S4 unsupported" }
            if (IsPwrSuspendAllowed().toInt() != 0) {
                expect(caps.SystemS1.toInt() != 0 || caps.SystemS2.toInt() != 0 || caps.SystemS3.toInt() != 0) { "suspend allowed but no S1-S3 state" }
            }
            expect(IsPwrShutdownAllowed().toInt() in 0..1) { "shutdown allowed is not a boolean" }
        }
    }
    case("active_scheme_guid_is_valid_and_named") {
        memScoped {
            val guid = alloc<CPointerVar<_GUID>>()
            expectEquals(0u, PowerGetActiveScheme(null, guid.ptr), "PowerGetActiveScheme")
            val scheme = checkNotNull(guid.value) { "null scheme guid" }
            try {
                val text = guidText(scheme.pointed)
                expect(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(text)) { "malformed guid '$text'" }
                expect(text != "00000000-0000-0000-0000-000000000000") { "the active scheme guid is empty" }
                val size = alloc<UIntVar>()
                size.value = 0u
                val probe = PowerReadFriendlyName(null, scheme.pointed.ptr, null, null, null, size.ptr)
                expect(probe == 0u || probe == ERROR_MORE_DATA_CODE) { "sizing call returned $probe" }
                expect(size.value >= 4u) { "friendly name needs only ${size.value} bytes" }
                val buffer = allocArray<ByteVar>(size.value.toInt())
                expectEquals(0u, PowerReadFriendlyName(null, scheme.pointed.ptr, null, null, buffer.reinterpret(), size.ptr), "PowerReadFriendlyName")
                val name = buffer.reinterpret<UShortVar>().wide()
                expect(name.isNotBlank() && name.length < 128) { "friendly name is '$name'" }
                println("INFO powrprof: active scheme $text '$name'")
            } finally {
                LocalFree(scheme)
            }
        }
    }
    case("legacy_active_scheme_index_is_readable") {
        memScoped {
            val index = alloc<UIntVar>()
            expect(GetActivePwrScheme(index.ptr).toInt() != 0) { "GetActivePwrScheme failed: error ${lastError()}" }
            expect(index.value < 16u) { "active scheme index ${index.value} is implausible" }
        }
    }
    case("processor_power_information_covers_every_processor") {
        memScoped {
            val system = alloc<SYSTEM_INFO>()
            GetNativeSystemInfo(system.ptr)
            val processors = system.dwNumberOfProcessors.toInt()
            expect(processors >= 1) { "processor count is $processors" }
            val words = allocArray<UIntVar>(processors * PROCESSOR_INFO_WORDS)
            val status = CallNtPowerInformation(POWER_INFORMATION_LEVEL.ProcessorInformation, null, 0u, words, (processors * PROCESSOR_INFO_WORDS * UInt.SIZE_BYTES).toUInt())
            expectEquals(STATUS_SUCCESS, status.toInt(), "CallNtPowerInformation(ProcessorInformation)")
            for (cpu in 0 until processors) {
                val base = cpu * PROCESSOR_INFO_WORDS
                expectEquals(cpu.toUInt(), words[base], "processor number")
                expect(words[base + 1] > 0u) { "processor $cpu reports a maximum of 0 MHz" }
                expect(words[base + 2] <= words[base + 1] + 1u) { "processor $cpu runs at ${words[base + 2]} MHz above its maximum ${words[base + 1]} MHz" }
            }
        }
    }
    case("a_too_small_output_buffer_is_rejected") {
        memScoped {
            val out = allocArray<UIntVar>(1)
            val status = CallNtPowerInformation(POWER_INFORMATION_LEVEL.ProcessorInformation, null, 0u, out, UInt.SIZE_BYTES.toUInt())
            expectEquals(STATUS_BUFFER_TOO_SMALL, status.toUInt(), "NTSTATUS for a 4 byte output buffer")
        }
    }
}
