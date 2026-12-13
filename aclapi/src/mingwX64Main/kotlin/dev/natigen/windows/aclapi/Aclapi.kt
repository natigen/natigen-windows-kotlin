package dev.natigen.windows.aclapi

import aclapi.GetNamedSecurityInfoW
import aclapi.SE_FILE_OBJECT
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.windows.ERROR_SUCCESS
import platform.windows.LocalFree
import platform.windows.OWNER_SECURITY_INFORMATION
import platform.windows.PSECURITY_DESCRIPTORVar
import platform.windows.PSIDVar

/** Thin example over the generated binding: true if the owner SID of a file or directory can be read. */
@OptIn(ExperimentalForeignApi::class)
fun hasFileOwner(path: String): Boolean = memScoped {
    val owner = alloc<PSIDVar>()
    val descriptor = alloc<PSECURITY_DESCRIPTORVar>()
    val status = GetNamedSecurityInfoW(path.wcstr.ptr, SE_FILE_OBJECT, OWNER_SECURITY_INFORMATION.toUInt(), owner.ptr, null, null, null, descriptor.ptr)
    if (status != ERROR_SUCCESS.toUInt()) return@memScoped false
    LocalFree(descriptor.value)
    owner.value != null
}
