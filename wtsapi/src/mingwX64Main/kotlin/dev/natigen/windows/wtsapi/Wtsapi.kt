package dev.natigen.windows.wtsapi

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.windows.DWORDVar
import platform.windows.LPWSTRVar
import platform.windows.WCHARVar
import wtsapi.WTSFreeMemory
import wtsapi.WTSQuerySessionInformationW
import wtsapi._WTS_INFO_CLASS

/** WTS_CURRENT_SESSION, ((DWORD)-1) in wtsapi32.h; cast macros are not translated by cinterop. */
private const val CURRENT_SESSION: UInt = UInt.MAX_VALUE

/** Thin example over the generated binding: the user name of the current session, or null. */
@OptIn(ExperimentalForeignApi::class)
fun currentSessionUserName(): String? = memScoped {
    val buffer = alloc<LPWSTRVar>()
    val bytes = alloc<DWORDVar>()
    // WTS_CURRENT_SERVER_HANDLE is ((HANDLE)NULL).
    if (WTSQuerySessionInformationW(null, CURRENT_SESSION, _WTS_INFO_CLASS.WTSUserName, buffer.ptr, bytes.ptr) == 0) return@memScoped null
    val pointer = buffer.value ?: return@memScoped null
    try {
        pointer.reinterpret<WCHARVar>().toKString()
    } finally {
        WTSFreeMemory(pointer)
    }
}
