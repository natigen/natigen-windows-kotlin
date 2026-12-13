package dev.natigen.windows.powrprof

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.windows.SYSTEM_POWER_CAPABILITIES
import powrprof.GetPwrCapabilities

/** Thin example over the generated binding: whether the system reports a battery, or null. */
@OptIn(ExperimentalForeignApi::class)
fun hasSystemBattery(): Boolean? = memScoped {
    val capabilities = alloc<SYSTEM_POWER_CAPABILITIES>()
    if (GetPwrCapabilities(capabilities.ptr).toInt() != 0) capabilities.SystemBatteriesPresent.toInt() != 0 else null
}
