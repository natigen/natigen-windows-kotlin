@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import winevt.EvtClose
import winevt.EvtCreateRenderContext
import winevt.EvtNext
import winevt.EvtNextChannelPath
import winevt.EvtOpenChannelEnum
import winevt.EvtQuery
import winevt.EvtRender

private const val EVT_QUERY_CHANNEL_PATH = 0x1u
private const val EVT_QUERY_REVERSE_DIRECTION = 0x200u
private const val EVT_RENDER_EVENT_VALUES = 0u
private const val EVT_RENDER_EVENT_XML = 1u
private const val EVT_RENDER_CONTEXT_SYSTEM = 1u
private const val EVENT_BATCH = 10
private const val NEXT_TIMEOUT_MILLIS = 5000u
private const val CHANNEL_NAME_CHARS = 512
private const val ERROR_EVT_CHANNEL_NOT_FOUND = 15007u
private const val ERROR_EVT_INVALID_QUERY = 15001u
private const val ERROR_ACCESS_DENIED_CODE = 5u

/** Index of EvtSystemEventID in the system render context (after the provider name and GUID), and the EVT_VARIANT type code for UInt16. */
private const val EVT_SYSTEM_EVENT_ID = 2
private const val EVT_VAR_TYPE_UINT16 = 6u

/** sizeof(EVT_VARIANT): an 8 byte value, a count and a type. */
private const val EVT_VARIANT_BYTES = 16

/** Offsets in EVT_VARIANT: the value is at 0, the type at 12. */
private const val EVT_VARIANT_TYPE_OFFSET = 12

private fun String.xmlValue(tag: String): String? {
    val open = indexOf("<$tag")
    if (open < 0) return null
    val start = indexOf('>', open) + 1
    val end = indexOf("</$tag>", start)
    return if (start <= 0 || end < 0) null else substring(start, end)
}

@OptIn(ExperimentalForeignApi::class)
private fun renderXml(event: COpaquePointer): String = memScoped {
    val used = alloc<UIntVar>()
    val props = alloc<UIntVar>()
    expectEquals(0, EvtRender(null, event, EVT_RENDER_EVENT_XML, 0u, null, used.ptr, props.ptr), "EvtRender sizing call result")
    expectEquals(ERROR_INSUFFICIENT_BUFFER_CODE, lastError(), "EvtRender sizing call error")
    val buffer = allocArray<ByteVar>(used.value.toInt())
    check(EvtRender(null, event, EVT_RENDER_EVENT_XML, used.value, buffer, used.ptr, props.ptr) != 0) { "EvtRender failed: error ${lastError()}" }
    buffer.reinterpret<UShortVar>().wide()
}

/** Queries [channel] and renders up to [limit] events as XML, newest first. Skips when the log cannot be read. */
@OptIn(ExperimentalForeignApi::class)
private fun queryXml(channel: String, query: String, limit: Int): List<String> = memScoped {
    val results = EvtQuery(null, channel, query, EVT_QUERY_CHANNEL_PATH or EVT_QUERY_REVERSE_DIRECTION)
    if (results == null) {
        if (lastError() == ERROR_ACCESS_DENIED_CODE) skip("access to the $channel log is denied")
        throw AssertionError("EvtQuery('$channel', '$query') failed: error ${lastError()}")
    }
    try {
        val handles = allocArray<COpaquePointerVar>(EVENT_BATCH)
        val returned = alloc<UIntVar>()
        val xml = mutableListOf<String>()
        while (xml.size < limit) {
            if (EvtNext(results, EVENT_BATCH.toUInt(), handles, NEXT_TIMEOUT_MILLIS, 0u, returned.ptr) == 0) {
                expect(lastError() == ERROR_NO_MORE_ITEMS_CODE || lastError() == 1460u) { "EvtNext failed: error ${lastError()}" }
                break
            }
            for (index in 0 until returned.value.toInt()) {
                val event = checkNotNull(handles[index])
                if (xml.size < limit) xml += renderXml(event)
                EvtClose(event)
            }
        }
        xml
    } finally {
        EvtClose(results)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun channelPaths(): List<String> = memScoped {
    val channels = EvtOpenChannelEnum(null, 0u) ?: throw AssertionError("EvtOpenChannelEnum failed: error ${lastError()}")
    try {
        val buffer = allocArray<UShortVar>(CHANNEL_NAME_CHARS)
        val used = alloc<UIntVar>()
        val paths = mutableListOf<String>()
        while (true) {
            if (EvtNextChannelPath(channels, CHANNEL_NAME_CHARS.toUInt(), buffer, used.ptr) == 0) {
                expectEquals(ERROR_NO_MORE_ITEMS_CODE, lastError(), "end of the channel enumeration")
                break
            }
            paths += buffer.wide()
        }
        paths
    } finally {
        EvtClose(channels)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun winevtCases(): List<TestCase> = suite("winevt") {
    case("channel_enumeration_lists_the_classic_logs") {
        val paths = channelPaths()
        expect(paths.size > 20) { "only ${paths.size} channels" }
        for (classic in listOf("Application", "System", "Security", "Setup")) expect(classic in paths) { "channel $classic is missing" }
        expectEquals(paths.size, paths.toSet().size, "channel names are unique")
    }
    case("system_log_query_renders_well_formed_event_xml") {
        val events = queryXml("System", "*", 5)
        expect(events.isNotEmpty()) { "the System log returned no events" }
        for (xml in events) {
            expect(xml.startsWith("<Event") && xml.trimEnd().endsWith("</Event>")) { "not an Event element: '${xml.take(80)}'" }
            expect(xml.contains("<System>") && xml.contains("<Provider ") && xml.contains("<TimeCreated ")) { "system section is incomplete: '${xml.take(200)}'" }
            expectEquals("System", xml.xmlValue("Channel"), "channel of the event")
            expect((xml.xmlValue("EventID") ?: "").trim().toIntOrNull() != null) { "event id is not a number in '${xml.take(200)}'" }
        }
    }
    case("events_are_returned_newest_first") {
        val events = queryXml("System", "*", 6)
        if (events.size < 2) skip("the System log has fewer than 2 events")
        val times = events.map { xml -> xml.substringAfter("<TimeCreated SystemTime='", "").substringBefore("'") }
        expect(times.all { it.length >= 20 }) { "unparsable timestamps $times" }
        expect(times.zipWithNext().all { (newer, older) -> newer >= older }) { "events are not ordered newest first: $times" }
    }
    case("an_event_id_filter_returns_only_that_event_id") {
        val sample = queryXml("System", "*", 1).firstOrNull() ?: skip("the System log is empty")
        val id = (sample.xmlValue("EventID") ?: throw AssertionError("no EventID")).trim()
        val filtered = queryXml("System", "*[System[(EventID=$id)]]", 3)
        expect(filtered.isNotEmpty()) { "the filter for event $id returned nothing although one exists" }
        for (xml in filtered) expectEquals(id, xml.xmlValue("EventID")?.trim(), "event id in a filtered event")
    }
    case("render_context_returns_typed_system_values") {
        memScoped {
            val results = EvtQuery(null, "System", "*", EVT_QUERY_CHANNEL_PATH or EVT_QUERY_REVERSE_DIRECTION)
            if (results == null) {
                if (lastError() == ERROR_ACCESS_DENIED_CODE) skip("access to the System log is denied")
                throw AssertionError("EvtQuery failed: error ${lastError()}")
            }
            val context = EvtCreateRenderContext(0u, null, EVT_RENDER_CONTEXT_SYSTEM) ?: throw AssertionError("EvtCreateRenderContext failed: error ${lastError()}")
            try {
                val handles = allocArray<COpaquePointerVar>(1)
                val returned = alloc<UIntVar>()
                check(EvtNext(results, 1u, handles, NEXT_TIMEOUT_MILLIS, 0u, returned.ptr) != 0) { "EvtNext failed: error ${lastError()}" }
                val event = checkNotNull(handles[0])
                try {
                    val used = alloc<UIntVar>()
                    val props = alloc<UIntVar>()
                    EvtRender(context, event, EVT_RENDER_EVENT_VALUES, 0u, null, used.ptr, props.ptr)
                    expectEquals(ERROR_INSUFFICIENT_BUFFER_CODE, lastError(), "EvtRender values sizing call")
                    val buffer = allocArray<ByteVar>(used.value.toInt())
                    check(EvtRender(context, event, EVT_RENDER_EVENT_VALUES, used.value, buffer, used.ptr, props.ptr) != 0) { "EvtRender values failed: error ${lastError()}" }
                    expect(props.value > EVT_SYSTEM_EVENT_ID.toUInt()) { "only ${props.value} system properties" }
                    val variant = checkNotNull(buffer + (EVT_SYSTEM_EVENT_ID * EVT_VARIANT_BYTES).toLong())
                    expectEquals(EVT_VAR_TYPE_UINT16, variant.reinterpret<UIntVar>()[EVT_VARIANT_TYPE_OFFSET / UInt.SIZE_BYTES] and 0x7Fu, "variant type of the event id")
                    val renderedId = (variant.reinterpret<UShortVar>()[0]).toInt()
                    val xmlId = renderXml(event).xmlValue("EventID")?.trim()?.toInt()
                    expectEquals(xmlId, renderedId, "event id from values and from XML")
                } finally {
                    EvtClose(event)
                }
            } finally {
                EvtClose(context)
                EvtClose(results)
            }
        }
    }
    case("an_unknown_channel_is_rejected_with_the_channel_not_found_error") {
        val results = EvtQuery(null, "Natigen-No-Such-Channel/Operational", "*", EVT_QUERY_CHANNEL_PATH)
        expect(results == null) { "a query on an unknown channel returned a handle" }
        expectEquals(ERROR_EVT_CHANNEL_NOT_FOUND, lastError(), "error for an unknown channel")
    }
    case("an_invalid_xpath_query_is_rejected") {
        val results = EvtQuery(null, "System", "*[[System", EVT_QUERY_CHANNEL_PATH)
        try {
            expect(results == null) { "an invalid query returned a handle" }
            expectEquals(ERROR_EVT_INVALID_QUERY, lastError(), "error for an invalid query")
        } finally {
            if (results != null) EvtClose(results)
        }
    }
    case("close_rejects_a_null_handle") {
        expectEquals(0, EvtClose(null), "result for a null handle")
        expect(lastError() != 0u) { "no error code was set" }
    }
}
