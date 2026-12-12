package dev.natigen.windows.userenv

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.windows.DWORDVar
import platform.windows.WCHARVar
import userenv.GetProfilesDirectoryW

/** MAX_PATH from windef.h. */
private const val MAX_PATH_CHARS = 260

/** Thin example over the generated binding: the root directory of user profiles, or null. */
@OptIn(ExperimentalForeignApi::class)
fun profilesDirectory(): String? = memScoped {
    val size = alloc<DWORDVar>().apply { value = MAX_PATH_CHARS.toUInt() }
    val buffer = allocArray<WCHARVar>(MAX_PATH_CHARS)
    if (GetProfilesDirectoryW(buffer, size.ptr) != 0) buffer.toKString() else null
}
