package dev.natigen.windows.toolhelp

import kotlinx.cinterop.ExperimentalForeignApi
import platform.windows.HANDLE
import toolhelp.CreateToolhelp32Snapshot
import toolhelp.TH32CS_SNAPPROCESS

/** Thin example over the generated binding: a snapshot of every process. Close it with CloseHandle. */
@OptIn(ExperimentalForeignApi::class)
fun processSnapshot(): HANDLE? = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS.toUInt(), 0u)
