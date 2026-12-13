@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.windows.GetCurrentProcessId
import platform.windows.ProcessIdToSessionId
import wtsapi.WTSEnumerateSessionsW
import wtsapi.WTSFreeMemory
import wtsapi.WTSQuerySessionInformationW
import wtsapi.WTS_SESSION_INFOW
import wtsapi._WTS_INFO_CLASS

/** WTS_CURRENT_SESSION, ((DWORD)-1) in wtsapi32.h; cast macros are not translated by cinterop. */
private const val CURRENT_SESSION: UInt = UInt.MAX_VALUE

/** The highest WTS_CONNECTSTATE_CLASS value, WTSInit. */
private const val MAX_CONNECT_STATE = 10u
private const val NO_SUCH_SESSION: UInt = 0x7FFFFFF0u

private data class Session(val id: UInt, val name: String, val state: UInt)

@OptIn(ExperimentalForeignApi::class)
private fun sessions(): List<Session> = memScoped {
    val info = alloc<CPointerVar<WTS_SESSION_INFOW>>()
    val count = alloc<UIntVar>()
    check(WTSEnumerateSessionsW(null, 0u, 1u, info.ptr, count.ptr) != 0) { "WTSEnumerateSessionsW failed: error ${lastError()}" }
    try {
        val base = checkNotNull(info.value) { "no session array" }
        (0 until count.value.toInt()).map { Session(base[it].SessionId, base[it].pWinStationName?.wide() ?: "", base[it].State.value) }
    } finally {
        WTSFreeMemory(info.value)
    }
}

/** One string-valued WTS query of the current session, or null when the call fails. */
@OptIn(ExperimentalForeignApi::class)
private fun queryString(infoClass: _WTS_INFO_CLASS, session: UInt = CURRENT_SESSION): String? = memScoped {
    val buffer = alloc<CPointerVar<UShortVar>>()
    val bytes = alloc<UIntVar>()
    if (WTSQuerySessionInformationW(null, session, infoClass, buffer.ptr, bytes.ptr) == 0) return@memScoped null
    try {
        buffer.value?.wide()
    } finally {
        WTSFreeMemory(buffer.value)
    }
}

/** The numeric session id the query returns for the current session, or null. */
@OptIn(ExperimentalForeignApi::class)
private fun querySessionId(session: UInt = CURRENT_SESSION): UInt? = memScoped {
    val buffer = alloc<CPointerVar<UShortVar>>()
    val bytes = alloc<UIntVar>()
    if (WTSQuerySessionInformationW(null, session, _WTS_INFO_CLASS.WTSSessionId, buffer.ptr, bytes.ptr) == 0) return@memScoped null
    try {
        expectEquals(UInt.SIZE_BYTES.toUInt(), bytes.value, "bytes returned for WTSSessionId")
        buffer.value?.reinterpret<UIntVar>()?.get(0)
    } finally {
        WTSFreeMemory(buffer.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun wtsapiCases(): List<TestCase> = suite("wtsapi") {
    case("enumerate_sessions_includes_the_services_session") {
        val list = sessions()
        expect(list.isNotEmpty()) { "no sessions" }
        expect(list.any { it.id == 0u }) { "session 0 is missing from $list" }
        expectEquals(list.size, list.map { it.id }.toSet().size, "session ids are unique")
        for (session in list) expect(session.state <= MAX_CONNECT_STATE) { "session ${session.id} has connect state ${session.state}" }
    }
    case("current_session_id_matches_processidtosessionid") {
        memScoped {
            val expected = alloc<UIntVar>()
            check(ProcessIdToSessionId(GetCurrentProcessId(), expected.ptr) != 0) { "ProcessIdToSessionId failed: error ${lastError()}" }
            expectEquals(expected.value, querySessionId() ?: throw AssertionError("WTSSessionId query failed: error ${lastError()}"), "WTSSessionId of the current session")
        }
    }
    case("current_session_is_in_the_enumeration") {
        val current = querySessionId() ?: throw AssertionError("WTSSessionId query failed: error ${lastError()}")
        val list = sessions()
        expect(list.any { it.id == current }) { "current session $current is not among ${list.map { it.id }}" }
    }
    case("station_name_of_the_current_session_matches_the_enumeration") {
        val current = querySessionId() ?: throw AssertionError("WTSSessionId query failed")
        val name = queryString(_WTS_INFO_CLASS.WTSWinStationName) ?: throw AssertionError("WTSWinStationName query failed: error ${lastError()}")
        val enumerated = sessions().first { it.id == current }.name
        expectEquals(enumerated, name, "window station name")
    }
    case("user_and_domain_names_are_readable") {
        val user = queryString(_WTS_INFO_CLASS.WTSUserName) ?: throw AssertionError("WTSUserName query failed: error ${lastError()}")
        val domain = queryString(_WTS_INFO_CLASS.WTSDomainName) ?: throw AssertionError("WTSDomainName query failed: error ${lastError()}")
        // Service sessions can report an empty user; the runner account normally has one.
        if (user.isEmpty()) skip("session user name is empty (domain '$domain')")
        expect(user.length < 256 && domain.length < 256) { "user '$user' or domain '$domain' is implausibly long" }
    }
    case("connect_state_and_client_name_queries_succeed") {
        memScoped {
            val buffer = alloc<CPointerVar<UShortVar>>()
            val bytes = alloc<UIntVar>()
            check(WTSQuerySessionInformationW(null, CURRENT_SESSION, _WTS_INFO_CLASS.WTSConnectState, buffer.ptr, bytes.ptr) != 0) { "WTSConnectState query failed: error ${lastError()}" }
            val state = buffer.value!!.reinterpret<UIntVar>()[0]
            WTSFreeMemory(buffer.value)
            expect(state <= MAX_CONNECT_STATE) { "connect state $state" }
        }
        expect(queryString(_WTS_INFO_CLASS.WTSClientName) != null) { "WTSClientName query failed: error ${lastError()}" }
    }
    case("a_missing_session_is_rejected") {
        expect(queryString(_WTS_INFO_CLASS.WTSUserName, NO_SUCH_SESSION) == null) { "a query for session @NO_SUCH_SESSION unexpectedly succeeded" }
        expect(lastError() != 0u) { "no error code was set" }
    }
}
