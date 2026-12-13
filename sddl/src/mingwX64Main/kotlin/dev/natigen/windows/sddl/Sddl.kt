package dev.natigen.windows.sddl

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.windows.LPWSTRVar
import platform.windows.LocalFree
import platform.windows.PSIDVar
import sddl.ConvertSidToStringSidW
import sddl.ConvertStringSidToSidW

/** Thin example over the generated binding: parse a SID string and format it back, or null. */
@OptIn(ExperimentalForeignApi::class)
fun roundTripSid(sid: String): String? = memScoped {
    val parsed = alloc<PSIDVar>()
    if (ConvertStringSidToSidW(sid.wcstr.ptr, parsed.ptr) == 0) return@memScoped null
    try {
        val text = alloc<LPWSTRVar>()
        if (ConvertSidToStringSidW(parsed.value, text.ptr) == 0) return@memScoped null
        try {
            text.value?.toKString()
        } finally {
            LocalFree(text.value)
        }
    } finally {
        LocalFree(parsed.value)
    }
}
