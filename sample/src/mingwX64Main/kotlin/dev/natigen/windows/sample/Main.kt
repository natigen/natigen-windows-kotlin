package dev.natigen.windows.sample

import dev.natigen.windows.aclapi.hasFileOwner
import dev.natigen.windows.iphlpapi.interfaceCount
import dev.natigen.windows.pdh.canOpenQuery
import dev.natigen.windows.powrprof.hasSystemBattery
import dev.natigen.windows.psapi.currentWorkingSetBytes
import dev.natigen.windows.sddl.roundTripSid
import dev.natigen.windows.toolhelp.processSnapshot
import dev.natigen.windows.userenv.profilesDirectory
import dev.natigen.windows.winevt.canEnumerateChannels
import dev.natigen.windows.wtsapi.currentSessionUserName
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import platform.windows.CloseHandle
import platform.windows.GetCurrentProcessId
import platform.windows.INVALID_HANDLE_VALUE
import toolhelp.PROCESSENTRY32W
import toolhelp.Process32FirstW
import toolhelp.Process32NextW

/** The well-known SID of BUILTIN Administrators, present on every Windows installation. */
private const val ADMINISTRATORS_SID = "S-1-5-32-544"

/** A directory that exists and has an owner on every Windows installation. */
private const val WINDOWS_DIRECTORY = "C:\\Windows"

/**
 * Representative native calls through the generated Win32 bindings. Toolhelp must find this
 * process in a snapshot; PSAPI must report a nonzero working set; the batch 2 modules must each
 * answer one call. Needs Windows x64 to run.
 */
@OptIn(ExperimentalForeignApi::class)
fun main() {
    val self = GetCurrentProcessId()
    val snapshot = processSnapshot()
    check(snapshot != null && snapshot != INVALID_HANDLE_VALUE) { "CreateToolhelp32Snapshot failed" }
    var found = false
    try {
        memScoped {
            val entry = alloc<PROCESSENTRY32W>()
            entry.dwSize = sizeOf<PROCESSENTRY32W>().toUInt()
            var ok = Process32FirstW(snapshot, entry.ptr) != 0
            while (ok && !found) {
                found = entry.th32ProcessID == self
                ok = Process32NextW(snapshot, entry.ptr) != 0
            }
        }
    } finally {
        CloseHandle(snapshot)
    }
    check(found) { "process $self is not in its own Toolhelp snapshot" }
    val workingSet = currentWorkingSetBytes()
    check(workingSet != null && workingSet > 0u) { "K32GetProcessMemoryInfo failed" }
    println("PASS: Toolhelp found process $self; PSAPI working set $workingSet bytes")

    val interfaces = interfaceCount()
    check(interfaces != null && interfaces > 0u) { "GetNumberOfInterfaces failed" }
    val profiles = profilesDirectory()
    check(!profiles.isNullOrEmpty()) { "GetProfilesDirectoryW failed" }
    check(roundTripSid(ADMINISTRATORS_SID) == ADMINISTRATORS_SID) { "ConvertStringSidToSidW/ConvertSidToStringSidW round trip failed" }
    check(hasFileOwner(WINDOWS_DIRECTORY)) { "GetNamedSecurityInfoW failed for $WINDOWS_DIRECTORY" }
    check(canOpenQuery()) { "PdhOpenQueryW/PdhCloseQuery failed" }
    check(canEnumerateChannels()) { "EvtOpenChannelEnum failed" }
    val battery = hasSystemBattery()
    check(battery != null) { "GetPwrCapabilities failed" }
    // A session user name is absent for services and some CI sessions, so it is reported, not required.
    val user = currentSessionUserName() ?: "(none)"
    println("PASS: IP Helper $interfaces interfaces; profiles $profiles; SDDL and ACL ok; PDH ok; Event Log ok; battery $battery; session user $user")
}
