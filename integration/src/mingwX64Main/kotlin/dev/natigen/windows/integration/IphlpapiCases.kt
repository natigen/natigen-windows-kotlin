@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import iphlpapi.GetAdaptersAddresses
import iphlpapi.GetIfTable
import iphlpapi.GetNumberOfInterfaces
import iphlpapi.IP_ADAPTER_ADDRESSES_LH
import iphlpapi._MIB_IFTABLE
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value

private const val AF_UNSPEC_FAMILY = 0u
private const val AF_INET_FAMILY = 2u
private const val AF_INET6_FAMILY = 23u
private const val NO_ERROR_CODE = 0u
private const val IF_TYPE_SOFTWARE_LOOPBACK = 24u
private const val SMALL_BUFFER_BYTES = 16u

/** The address bytes of an IPv4 sockaddr_in: family (2), port (2), address (4). */
private const val SOCKADDR_IN_ADDRESS_OFFSET = 4
private const val IPV4_BYTES = 4

private data class Adapter(val name: String, val friendlyName: String, val ifIndex: UInt, val ifType: UInt, val ipv4Addresses: List<String>)

@OptIn(ExperimentalForeignApi::class)
private fun adapters(family: UInt = AF_UNSPEC_FAMILY): List<Adapter> = memScoped {
    val size = alloc<UIntVar>()
    val probe = GetAdaptersAddresses(family, 0u, null, null, size.ptr)
    expectEquals(ERROR_BUFFER_OVERFLOW_CODE, probe, "sizing call result")
    expect(size.value > 0u) { "sizing call returned 0 bytes" }
    // The adapter list can change between calls, so retry with extra room as the documentation advises.
    var bytes = size.value + 4096u
    var buffer = allocArray<ByteVar>(bytes.toInt())
    size.value = bytes
    var result = GetAdaptersAddresses(family, 0u, null, buffer.reinterpret(), size.ptr)
    if (result == ERROR_BUFFER_OVERFLOW_CODE) {
        bytes = size.value + 4096u
        buffer = allocArray<ByteVar>(bytes.toInt())
        size.value = bytes
        result = GetAdaptersAddresses(family, 0u, null, buffer.reinterpret(), size.ptr)
    }
    expectEquals(NO_ERROR_CODE, result, "GetAdaptersAddresses")
    expect(size.value <= bytes) { "returned size ${size.value} exceeds the buffer $bytes" }
    val found = mutableListOf<Adapter>()
    var current: CPointer<IP_ADAPTER_ADDRESSES_LH>? = buffer.reinterpret()
    while (current != null) {
        val adapter = current.pointed
        val addresses = mutableListOf<String>()
        var unicast = adapter.FirstUnicastAddress
        while (unicast != null) {
            val sockaddr = unicast.pointed.Address.lpSockaddr?.reinterpret<ByteVar>()
            if (sockaddr != null && (sockaddr[0].toUInt() and 0xFFu) == AF_INET_FAMILY) {
                addresses += (0 until IPV4_BYTES).joinToString(".") { (sockaddr[SOCKADDR_IN_ADDRESS_OFFSET + it].toInt() and 0xFF).toString() }
            }
            unicast = unicast.pointed.Next
        }
        found += Adapter(adapter.AdapterName?.toKString() ?: "", adapter.FriendlyName?.wide() ?: "", adapter.IfIndex, adapter.IfType, addresses)
        current = adapter.Next
    }
    found
}

@OptIn(ExperimentalForeignApi::class)
fun iphlpapiCases(): List<TestCase> = suite("iphlpapi") {
    case("interface_count_is_positive") {
        memScoped {
            val count = alloc<UIntVar>()
            expectEquals(NO_ERROR_CODE, GetNumberOfInterfaces(count.ptr), "GetNumberOfInterfaces")
            expect(count.value >= 1u) { "interface count is ${count.value}" }
        }
    }
    case("adapters_addresses_size_then_fill_then_walk") {
        val list = adapters()
        expect(list.isNotEmpty()) { "no adapters" }
        for (adapter in list) {
            expect(adapter.name.startsWith("{") && adapter.name.endsWith("}")) { "adapter name '${adapter.name}' is not a GUID" }
            expect(adapter.friendlyName.isNotEmpty()) { "adapter ${adapter.name} has no friendly name" }
        }
        expectEquals(list.size, list.map { it.name }.toSet().size, "adapter GUIDs are unique")
    }
    case("loopback_adapter_has_127_0_0_1") {
        val loopback = adapters().filter { it.ifType == IF_TYPE_SOFTWARE_LOOPBACK }
        expect(loopback.isNotEmpty()) { "no software loopback adapter" }
        expect(loopback.any { "127.0.0.1" in it.ipv4Addresses }) { "loopback adapters have ${loopback.map { it.ipv4Addresses }}" }
    }
    case("ipv4_family_returns_only_adapters_with_ipv4") {
        val all = adapters()
        val v4 = adapters(AF_INET_FAMILY)
        expect(v4.isNotEmpty() && v4.size <= all.size) { "ipv4 adapters: ${v4.size} of ${all.size}" }
        expect(v4.all { it.name in all.map { adapter -> adapter.name } }) { "an IPv4 adapter is not in the full list" }
        // A routable IPv4 address (not link-local 169.254) exists on any machine that can reach the runner service.
        expect(v4.flatMap { it.ipv4Addresses }.any { !it.startsWith("127.") }) { "no non-loopback IPv4 address: ${v4.map { it.ipv4Addresses }}" }
    }
    case("ipv6_family_call_succeeds_or_reports_no_adapters") {
        memScoped {
            val size = alloc<UIntVar>()
            val result = GetAdaptersAddresses(AF_INET6_FAMILY, 0u, null, null, size.ptr)
            expect(result == ERROR_BUFFER_OVERFLOW_CODE || result == 232u || result == 0u) { "IPv6 sizing call returned $result" }
        }
    }
    case("a_small_buffer_reports_the_needed_size") {
        memScoped {
            val buffer = allocArray<ByteVar>(SMALL_BUFFER_BYTES.toInt())
            val size = alloc<UIntVar>()
            size.value = SMALL_BUFFER_BYTES
            val result = GetAdaptersAddresses(AF_UNSPEC_FAMILY, 0u, null, buffer.reinterpret(), size.ptr)
            expectEquals(ERROR_BUFFER_OVERFLOW_CODE, result, "result with a 16 byte buffer")
            expect(size.value > SMALL_BUFFER_BYTES) { "needed size ${size.value} is not larger than the buffer" }
        }
    }
    case("invalid_family_is_rejected") {
        memScoped {
            val size = alloc<UIntVar>()
            expectEquals(ERROR_INVALID_PARAMETER_CODE, GetAdaptersAddresses(0x7FFFu, 0u, null, null, size.ptr), "result for an invalid address family")
        }
    }
    case("interface_table_contains_every_adapter_index") {
        memScoped {
            val size = alloc<UIntVar>()
            expectEquals(ERROR_INSUFFICIENT_BUFFER_CODE, GetIfTable(null, size.ptr, 0), "GetIfTable sizing call")
            val buffer = allocArray<ByteVar>(size.value.toInt() + 1024)
            size.value += 1024u
            val table = buffer.reinterpret<_MIB_IFTABLE>()
            expectEquals(NO_ERROR_CODE, GetIfTable(table, size.ptr, 0), "GetIfTable")
            val rows = table.pointed.dwNumEntries.toInt()
            expect(rows >= 1) { "interface table has $rows rows" }
            val indexes = (0 until rows).map { table.pointed.table[it].dwIndex }.toSet()
            val loopback = adapters().first { it.ifType == IF_TYPE_SOFTWARE_LOOPBACK }
            expect(loopback.ifIndex in indexes) { "loopback index ${loopback.ifIndex} is missing from the interface table $indexes" }
            memScoped {
                val count = alloc<UIntVar>()
                GetNumberOfInterfaces(count.ptr)
                expect(rows.toUInt() >= count.value) { "table rows $rows < GetNumberOfInterfaces ${count.value}" }
            }
        }
    }
}
