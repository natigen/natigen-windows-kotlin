@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.GetCurrentProcess
import platform.windows.GetLastError
import platform.windows.HANDLEVar
import platform.windows.OpenProcessToken
import psapi.K32GetModuleBaseNameW

/** MAX_PATH from windef.h. */
const val MAX_PATH_CHARS = 260

/** TOKEN_QUERY from winnt.h. */
const val TOKEN_QUERY_ACCESS = 0x0008u

/** Win32 error codes the cases compare against. */
const val ERROR_FILE_NOT_FOUND_CODE = 2u
const val ERROR_INSUFFICIENT_BUFFER_CODE = 122u
const val ERROR_MORE_DATA_CODE = 234u
const val ERROR_NO_MORE_ITEMS_CODE = 259u
const val ERROR_BUFFER_OVERFLOW_CODE = 111u
const val ERROR_INVALID_PARAMETER_CODE = 87u

/** The Windows system error of the last failed call on this thread. */
@OptIn(ExperimentalForeignApi::class)
fun lastError(): UInt = GetLastError()

/** Reads a NUL-terminated UTF-16 string. */
@OptIn(ExperimentalForeignApi::class)
fun CPointer<UShortVar>.wide(): String = toKString()

/** The file name of the running executable, for example integration.exe. */
@OptIn(ExperimentalForeignApi::class)
fun selfExeName(): String = memScoped {
    val buffer = allocArray<UShortVar>(MAX_PATH_CHARS)
    val length = K32GetModuleBaseNameW(GetCurrentProcess(), null, buffer, MAX_PATH_CHARS.toUInt())
    check(length > 0u) { "K32GetModuleBaseNameW failed: error ${lastError()}" }
    buffer.wide()
}

/** Opens the token of this process with the given access, runs [body], and closes the token. */
@OptIn(ExperimentalForeignApi::class)
fun <T> withProcessToken(access: UInt = TOKEN_QUERY_ACCESS, body: MemScope.(COpaquePointer) -> T): T = memScoped {
    val token = alloc<HANDLEVar>()
    check(OpenProcessToken(GetCurrentProcess(), access, token.ptr) != 0) { "OpenProcessToken failed: error ${lastError()}" }
    val handle = checkNotNull(token.value) { "OpenProcessToken returned a null token" }
    try {
        body(handle)
    } finally {
        CloseHandle(handle)
    }
}

/** A unique suffix for files this process creates. */
@OptIn(ExperimentalForeignApi::class)
fun uniqueName(prefix: String): String = prefix + platform.windows.GetCurrentProcessId() + "-" + platform.windows.GetTickCount64()

/** A zeroed byte buffer of the given size, freed with the scope. */
@OptIn(ExperimentalForeignApi::class)
fun MemScope.allocBytes(size: Int): CPointer<kotlinx.cinterop.ByteVar> = allocArray<kotlinx.cinterop.ByteVar>(size)
