package dev.natigen.windows.pdh

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import pdh.PDH_HQUERYVar
import pdh.PdhCloseQuery
import pdh.PdhOpenQueryW

/** ERROR_SUCCESS, the PDH_STATUS of a successful call. */
private const val PDH_OK = 0

/** Thin example over the generated binding: true if a PDH query opens and closes. */
@OptIn(ExperimentalForeignApi::class)
fun canOpenQuery(): Boolean = memScoped {
    val query = alloc<PDH_HQUERYVar>()
    if (PdhOpenQueryW(null, 0u, query.ptr).toInt() != PDH_OK) return@memScoped false
    PdhCloseQuery(query.value).toInt() == PDH_OK
}
