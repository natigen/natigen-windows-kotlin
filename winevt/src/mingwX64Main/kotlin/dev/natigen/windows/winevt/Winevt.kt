package dev.natigen.windows.winevt

import kotlinx.cinterop.ExperimentalForeignApi
import winevt.EvtClose
import winevt.EvtOpenChannelEnum

/** Thin example over the generated binding: true if the local event log channels can be enumerated. */
@OptIn(ExperimentalForeignApi::class)
fun canEnumerateChannels(): Boolean {
    val channels = EvtOpenChannelEnum(null, 0u) ?: return false
    return EvtClose(channels) != 0
}
