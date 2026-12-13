@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.windows.EqualSid
import platform.windows.GetLengthSid
import platform.windows.IsValidSecurityDescriptor
import platform.windows.IsValidSid
import platform.windows.LocalFree
import sddl.ConvertSecurityDescriptorToStringSecurityDescriptorW
import sddl.ConvertSidToStringSidW
import sddl.ConvertStringSecurityDescriptorToSecurityDescriptorW
import sddl.ConvertStringSidToSidW
import sddl.SDDL_REVISION_1

/** OWNER_SECURITY_INFORMATION | GROUP_SECURITY_INFORMATION | DACL_SECURITY_INFORMATION. */
private const val OWNER_GROUP_DACL = 0x7u

/** A SID string and what it names, for round trips. */
private val WELL_KNOWN_SIDS = mapOf(
    "S-1-1-0" to "Everyone",
    "S-1-5-18" to "Local System",
    "S-1-5-32-544" to "Administrators",
    "S-1-5-32-545" to "Users",
    "S-1-5-11" to "Authenticated Users",
    "S-1-5-21-1-2-3-500" to "a domain-style RID 500 SID",
)

/** The two-letter SDDL aliases and the SIDs they stand for. */
private val SDDL_ALIASES = mapOf("WD" to "S-1-1-0", "SY" to "S-1-5-18", "BA" to "S-1-5-32-544", "BU" to "S-1-5-32-545", "AU" to "S-1-5-11")

/** Converts a SID to its string form; the caller owns nothing, the temporary string is freed here. */
@OptIn(ExperimentalForeignApi::class)
fun sidToString(sid: COpaquePointer): String = memScoped {
    val text = alloc<CPointerVar<UShortVar>>()
    check(ConvertSidToStringSidW(sid, text.ptr) != 0) { "ConvertSidToStringSidW failed: error ${lastError()}" }
    try {
        checkNotNull(text.value).wide()
    } finally {
        LocalFree(text.value)
    }
}

/** Runs [body] with the SID parsed from [text]; frees it afterwards. */
@OptIn(ExperimentalForeignApi::class)
fun <T> withSid(text: String, body: (COpaquePointer) -> T): T = memScoped {
    val sid = alloc<COpaquePointerVar>()
    check(ConvertStringSidToSidW(text, sid.ptr) != 0) { "ConvertStringSidToSidW('$text') failed: error ${lastError()}" }
    try {
        body(checkNotNull(sid.value))
    } finally {
        LocalFree(sid.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun sddlCases(): List<TestCase> = suite("sddl") {
    case("well_known_sids_round_trip_and_are_valid") {
        for ((text, meaning) in WELL_KNOWN_SIDS) {
            withSid(text) { sid ->
                expect(IsValidSid(sid) != 0) { "$text ($meaning) is not a valid SID" }
                expect(GetLengthSid(sid) in 12u..68u) { "$text has length ${GetLengthSid(sid)}" }
                expectEquals(text, sidToString(sid), "round trip of $meaning")
            }
        }
    }
    case("sid_length_grows_with_the_sub_authority_count") {
        val lengths = listOf("S-1-1-0", "S-1-5-32-544", "S-1-5-21-1-2-3-500").map { text -> withSid(text) { GetLengthSid(it) } }
        expectEquals(listOf(12u, 16u, 28u), lengths, "SID lengths: 8 bytes of header plus 4 per sub-authority")
    }
    case("equal_sid_compares_the_parsed_values") {
        withSid("S-1-5-32-544") { administrators ->
            withSid("S-1-5-32-544") { again -> expect(EqualSid(administrators, again) != 0) { "identical SIDs compare unequal" } }
            withSid("S-1-5-32-545") { users -> expect(EqualSid(administrators, users) == 0) { "different SIDs compare equal" } }
        }
    }
    case("sddl_aliases_resolve_to_the_expected_sids") {
        for ((alias, expected) in SDDL_ALIASES) {
            withSid(alias) { sid -> expectEquals(expected, sidToString(sid), "alias $alias") }
        }
    }
    case("malformed_sid_strings_are_rejected") {
        memScoped {
            val accepted = listOf("", "not-a-sid", "S-1-5-xyz", "xyz", "S-1-5-18 extra").filter { bad ->
                val sid = alloc<COpaquePointerVar>()
                val result = ConvertStringSidToSidW(bad, sid.ptr)
                if (result != 0) LocalFree(sid.value)
                result != 0
            }
            expect(accepted.isEmpty()) { "malformed SID strings were accepted: $accepted" }
        }
    }
    case("security_descriptor_string_round_trips") {
        memScoped {
            val source = "O:BAG:SYD:(A;;GA;;;WD)(D;;GW;;;BU)"
            val descriptor = alloc<COpaquePointerVar>()
            val size = alloc<UIntVar>()
            check(ConvertStringSecurityDescriptorToSecurityDescriptorW(source, SDDL_REVISION_1.toUInt(), descriptor.ptr, size.ptr) != 0) { "descriptor conversion failed: error ${lastError()}" }
            try {
                expect(size.value > 0u) { "descriptor size is 0" }
                expect(IsValidSecurityDescriptor(descriptor.value) != 0) { "the converted descriptor is invalid" }
                val text = alloc<CPointerVar<UShortVar>>()
                check(ConvertSecurityDescriptorToStringSecurityDescriptorW(descriptor.value, SDDL_REVISION_1.toUInt(), OWNER_GROUP_DACL, text.ptr, null) != 0) { "back conversion failed: error ${lastError()}" }
                try {
                    val back = checkNotNull(text.value).wide()
                    expect(back.startsWith("O:BAG:SYD:")) { "owner, group or DACL header lost in '$back'" }
                    expect("(A;;GA;;;WD)" in back && "(D;;GW;;;BU)" in back) { "ACEs lost in '$back'" }
                } finally {
                    LocalFree(text.value)
                }
            } finally {
                LocalFree(descriptor.value)
            }
        }
    }
    case("a_malformed_security_descriptor_string_is_rejected") {
        memScoped {
            val descriptor = alloc<COpaquePointerVar>()
            val result = ConvertStringSecurityDescriptorToSecurityDescriptorW("D:(A;;GA;;;NOT-A-SID", SDDL_REVISION_1.toUInt(), descriptor.ptr, null)
            if (result != 0) LocalFree(descriptor.value)
            expectEquals(0, result, "conversion of a truncated ACE")
        }
    }
    case("process_token_user_sid_converts_to_a_string") {
        val text = withProcessToken { token ->
            val size = alloc<UIntVar>()
            platform.windows.GetTokenInformation(token, platform.windows.TokenUser, null, 0u, size.ptr)
            expectEquals(ERROR_INSUFFICIENT_BUFFER_CODE, lastError(), "TokenUser sizing call")
            val buffer = allocBytes(size.value.toInt())
            check(platform.windows.GetTokenInformation(token, platform.windows.TokenUser, buffer, size.value, size.ptr) != 0) { "GetTokenInformation failed: error ${lastError()}" }
            sidToString(checkNotNull(buffer.reinterpret<platform.windows.TOKEN_USER>().pointed.User.Sid))
        }
        expect(text.startsWith("S-1-5-")) { "token user SID is '$text'" }
    }
}
