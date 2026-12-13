@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import aclapi.BuildTrusteeWithSidW
import aclapi._EXPLICIT_ACCESS_W
import aclapi.GetExplicitEntriesFromAclW
import aclapi.GetNamedSecurityInfoW
import aclapi.SE_FILE_OBJECT
import aclapi.SetEntriesInAclW
import aclapi.SetNamedSecurityInfoW
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.wcstr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.windows.ACL_SIZE_INFORMATION
import platform.windows.AclSizeInformation
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DeleteFileW
import platform.windows.GetAclInformation
import platform.windows.GetTempPathW
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.IsValidAcl
import platform.windows.LocalFree
import platform.windows.WriteFile

private const val PAYLOAD_BYTES = 8
private const val GRANT_ACCESS_MODE = 1u
private const val DENY_ACCESS_MODE = 3u
private const val NO_INHERITANCE_FLAGS = 0u
private const val TRUSTEE_IS_SID_FORM = 0u

/** FILE_ALL_ACCESS and the read right GENERIC_READ. */
private const val FILE_ALL_ACCESS_MASK = 0x1F01FFu
private const val GENERIC_READ_MASK = 0x80000000u
private const val FILE_GENERIC_WRITE_MASK = 0x120116u

/** OWNER, GROUP and DACL security information flags. */
private const val OWNER_GROUP_DACL = 0x7u
private const val DACL_ONLY = 0x4u
private const val PROTECTED_DACL = 0x80000000u

private const val GENERIC_WRITE_ACCESS = 0x40000000u
private const val CREATE_ALWAYS_DISPOSITION = 2u
private const val FILE_ATTRIBUTE_NORMAL_FLAG = 0x80u

private data class Entry(val sid: String, val permissions: UInt, val mode: UInt)

/** Builds an ACL from [entries] (SID text, permissions, mode), optionally on top of [old], and reads the entries back. */
@OptIn(ExperimentalForeignApi::class)
private fun buildAndReadBack(entries: List<Entry>, old: CPointer<platform.windows.ACL>? = null, sink: (CPointer<platform.windows.ACL>) -> Unit = {}): List<Entry> = memScoped {
    val sids = entries.map { entry ->
        val sid = alloc<COpaquePointerVar>()
        check(sddl.ConvertStringSidToSidW(entry.sid, sid.ptr) != 0) { "bad SID ${entry.sid}" }
        checkNotNull(sid.value)
    }
    try {
        val access = allocArray<_EXPLICIT_ACCESS_W>(entries.size)
        entries.forEachIndexed { index, entry ->
            access[index].grfAccessPermissions = entry.permissions
            access[index].grfAccessMode = entry.mode
            access[index].grfInheritance = NO_INHERITANCE_FLAGS
            BuildTrusteeWithSidW(access[index].Trustee.ptr, sids[index])
        }
        val acl = alloc<CPointerVar<platform.windows.ACL>>()
        expectEquals(0u, SetEntriesInAclW(entries.size.toUInt(), access, old, acl.ptr), "SetEntriesInAclW")
        val built = checkNotNull(acl.value)
        try {
            expect(IsValidAcl(built) != 0) { "SetEntriesInAclW produced an invalid ACL" }
            sink(built)
            readEntries(built)
        } finally {
            LocalFree(built)
        }
    } finally {
        sids.forEach { LocalFree(it) }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun readEntries(acl: CPointer<platform.windows.ACL>): List<Entry> = memScoped {
    val count = alloc<UIntVar>()
    val list = alloc<CPointerVar<_EXPLICIT_ACCESS_W>>()
    expectEquals(0u, GetExplicitEntriesFromAclW(acl, count.ptr, list.ptr), "GetExplicitEntriesFromAclW")
    try {
        // A DACL that only has inherited ACEs has no explicit entries, and the list is null.
        val base = list.value ?: return@memScoped emptyList()
        (0 until count.value.toInt()).map { index ->
            val trustee = base[index].Trustee
            expectEquals(TRUSTEE_IS_SID_FORM, trustee.TrusteeForm.value, "trustee form of entry $index")
            Entry(sidToString(checkNotNull(trustee.ptstrName).reinterpret()), base[index].grfAccessPermissions, base[index].grfAccessMode)
        }
    } finally {
        LocalFree(list.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun aceCount(acl: CPointer<platform.windows.ACL>): UInt = memScoped {
    val info = alloc<ACL_SIZE_INFORMATION>()
    check(GetAclInformation(acl, info.ptr, sizeOf<ACL_SIZE_INFORMATION>().toUInt(), AclSizeInformation) != 0) { "GetAclInformation failed: error ${lastError()}" }
    info.AceCount
}

@OptIn(ExperimentalForeignApi::class)
private fun createTempFile(): String = memScoped {
    val directory = allocArray<UShortVar>(MAX_PATH_CHARS)
    check(GetTempPathW(MAX_PATH_CHARS.toUInt(), directory) > 0u) { "GetTempPathW failed: error ${lastError()}" }
    val path = directory.wide() + uniqueName("natigen-aclapi-") + ".tmp"
    val handle = CreateFileW(path, GENERIC_WRITE_ACCESS, 0u, null, CREATE_ALWAYS_DISPOSITION, FILE_ATTRIBUTE_NORMAL_FLAG, null)
    check(handle != null && handle != INVALID_HANDLE_VALUE) { "CreateFileW('$path') failed: error ${lastError()}" }
    val written = alloc<UIntVar>()
    val payload = allocArray<kotlinx.cinterop.ByteVar>(PAYLOAD_BYTES)
    check(WriteFile(handle, payload, PAYLOAD_BYTES.toUInt(), written.ptr, null) != 0) { "WriteFile failed" }
    CloseHandle(handle)
    path
}

/** Reads owner, group and DACL of [path] and passes the owner SID string and DACL to [body]. */
@OptIn(ExperimentalForeignApi::class)
private fun <T> withSecurity(path: String, body: (owner: String, dacl: CPointer<platform.windows.ACL>) -> T): T = memScoped {
    val owner = alloc<COpaquePointerVar>()
    val group = alloc<COpaquePointerVar>()
    val dacl = alloc<CPointerVar<platform.windows.ACL>>()
    val descriptor = alloc<COpaquePointerVar>()
    expectEquals(0u, GetNamedSecurityInfoW(path, SE_FILE_OBJECT, OWNER_GROUP_DACL, owner.ptr, group.ptr, dacl.ptr, null, descriptor.ptr), "GetNamedSecurityInfoW('$path')")
    try {
        body(sidToString(checkNotNull(owner.value)), checkNotNull(dacl.value) { "no DACL" })
    } finally {
        LocalFree(descriptor.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun aclapiCases(): List<TestCase> = suite("aclapi") {
    case("set_entries_builds_an_acl_that_reads_back") {
        val entries = listOf(Entry("S-1-1-0", GENERIC_READ_MASK, GRANT_ACCESS_MODE), Entry("S-1-5-32-544", FILE_ALL_ACCESS_MASK, GRANT_ACCESS_MODE))
        var aces = 0u
        val back = buildAndReadBack(entries) { aces = aceCount(it) }
        expectEquals(2u, aces, "ACE count")
        expectEquals(entries.toSet(), back.toSet(), "entries read back from the ACL")
    }
    case("deny_entries_are_ordered_before_grants_when_merging") {
        val grant = Entry("S-1-5-32-544", FILE_ALL_ACCESS_MASK, GRANT_ACCESS_MODE)
        val deny = Entry("S-1-5-32-545", FILE_GENERIC_WRITE_MASK, DENY_ACCESS_MODE)
        memScoped {
            // Build the first ACL, then merge a deny entry into it with SetEntriesInAcl(old = first).
            var merged: List<Entry> = emptyList()
            buildAndReadBack(listOf(grant)) { first ->
                merged = buildAndReadBack(listOf(deny), first)
            }
            expectEquals(2, merged.size, "entries after merging")
            expectEquals(DENY_ACCESS_MODE, merged.first().mode, "the deny entry comes first")
            expect(grant in merged && deny in merged) { "merged entries are $merged" }
        }
    }
    case("an_empty_entry_list_gives_no_acl_entries") {
        memScoped {
            val acl = alloc<CPointerVar<platform.windows.ACL>>()
            expectEquals(0u, SetEntriesInAclW(0u, null, null, acl.ptr), "SetEntriesInAclW with no entries")
            expect(acl.value == null || aceCount(acl.value!!) == 0u) { "an ACL was built from nothing" }
            LocalFree(acl.value)
        }
    }
    case("temp_file_owner_matches_the_token_default_owner") {
        val path = createTempFile()
        try {
            val tokenOwner = withProcessToken { token ->
                val size = alloc<UIntVar>()
                platform.windows.GetTokenInformation(token, platform.windows.TokenOwner, null, 0u, size.ptr)
                val buffer = allocArray<kotlinx.cinterop.ByteVar>(size.value.toInt())
                check(platform.windows.GetTokenInformation(token, platform.windows.TokenOwner, buffer, size.value, size.ptr) != 0) { "GetTokenInformation(TokenOwner) failed: error ${lastError()}" }
                sidToString(checkNotNull(buffer.reinterpret<platform.windows.TOKEN_OWNER>().pointed.Owner))
            }
            withSecurity(path) { owner, dacl ->
                expectEquals(tokenOwner, owner, "owner of a file this process created")
                expect(aceCount(dacl) >= 1u) { "the new file has an empty DACL" }
                // The new file's ACEs are normally all inherited from the directory, so no explicit entries are required.
                expect(readEntries(dacl).size <= aceCount(dacl).toInt()) { "more explicit entries than ACEs" }
            }
        } finally {
            DeleteFileW(path)
        }
    }
    case("set_named_security_info_replaces_the_dacl_of_a_file") {
        val path = createTempFile()
        try {
            val replacement = Entry("S-1-1-0", FILE_ALL_ACCESS_MASK, GRANT_ACCESS_MODE)
            memScoped {
                val sid = alloc<COpaquePointerVar>()
                check(sddl.ConvertStringSidToSidW(replacement.sid, sid.ptr) != 0) { "bad SID" }
                val access = alloc<_EXPLICIT_ACCESS_W>()
                access.grfAccessPermissions = replacement.permissions
                access.grfAccessMode = replacement.mode
                access.grfInheritance = NO_INHERITANCE_FLAGS
                BuildTrusteeWithSidW(access.Trustee.ptr, sid.value)
                val acl = alloc<CPointerVar<platform.windows.ACL>>()
                expectEquals(0u, SetEntriesInAclW(1u, access.ptr, null, acl.ptr), "SetEntriesInAclW")
                try {
                    expectEquals(0u, SetNamedSecurityInfoW(path.wcstr.ptr, SE_FILE_OBJECT, DACL_ONLY or PROTECTED_DACL, null, null, acl.value, null), "SetNamedSecurityInfoW")
                } finally {
                    LocalFree(acl.value)
                    LocalFree(sid.value)
                }
            }
            withSecurity(path) { _, dacl ->
                expectEquals(1u, aceCount(dacl), "ACE count after replacing the DACL")
                expectEquals(listOf(replacement), readEntries(dacl), "the replaced DACL")
            }
        } finally {
            DeleteFileW(path)
        }
    }
    case("windows_directory_is_owned_by_a_system_principal_and_grants_system_access") {
        withSecurity("C:\\Windows") { owner, dacl ->
            expect(owner.startsWith("S-1-5-")) { "owner of C:\\Windows is '$owner'" }
            val entries = readEntries(dacl)
            expect(entries.isNotEmpty()) { "C:\\Windows has no explicit entries" }
            expect(entries.any { it.sid == "S-1-5-18" || it.sid == "S-1-5-32-544" }) { "neither SYSTEM nor Administrators in ${entries.map { it.sid }}" }
            expect(entries.all { it.mode == GRANT_ACCESS_MODE || it.mode == DENY_ACCESS_MODE || it.mode == 2u }) { "unexpected access modes in $entries" }
        }
    }
    case("a_missing_file_returns_file_not_found") {
        memScoped {
            val owner = alloc<COpaquePointerVar>()
            val descriptor = alloc<COpaquePointerVar>()
            val result = GetNamedSecurityInfoW("C:\\Windows\\natigen-no-such-file.tmp", SE_FILE_OBJECT, OWNER_GROUP_DACL, owner.ptr, null, null, null, descriptor.ptr)
            expectEquals(ERROR_FILE_NOT_FOUND_CODE, result, "result for a missing file")
        }
    }
}
