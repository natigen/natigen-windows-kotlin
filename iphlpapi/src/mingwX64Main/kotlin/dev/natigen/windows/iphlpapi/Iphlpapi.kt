package dev.natigen.windows.iphlpapi

import iphlpapi.GetNumberOfInterfaces
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.windows.DWORDVar
import platform.windows.NO_ERROR

/** Thin example over the generated binding: the number of network interfaces, or null. */
@OptIn(ExperimentalForeignApi::class)
fun interfaceCount(): UInt? = memScoped {
    val count = alloc<DWORDVar>()
    if (GetNumberOfInterfaces(count.ptr) == NO_ERROR.toUInt()) count.value else null
}
