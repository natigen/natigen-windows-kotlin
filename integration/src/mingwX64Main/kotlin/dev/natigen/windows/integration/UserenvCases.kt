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
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.windows.GetEnvironmentVariableW
import userenv.CreateEnvironmentBlock
import userenv.DestroyEnvironmentBlock
import userenv.GetAllUsersProfileDirectoryW
import userenv.GetDefaultUserProfileDirectoryW
import userenv.GetProfilesDirectoryW
import userenv.GetUserProfileDirectoryW

/** TOKEN_QUERY | TOKEN_DUPLICATE | TOKEN_IMPERSONATE, what CreateEnvironmentBlock requires. */
private const val ENVIRONMENT_TOKEN_ACCESS = 0x000Eu

private typealias ProfileCall = (CPointer<UShortVar>?, CPointer<UIntVar>?) -> Int

/** Calls a profile-directory function the documented way: ask for the size, then allocate and read. */
@OptIn(ExperimentalForeignApi::class)
private fun profilePath(call: ProfileCall): String = memScoped {
    val size = alloc<UIntVar>()
    size.value = 1u
    val tiny = allocArray<UShortVar>(1)
    expectEquals(0, call(tiny, size.ptr), "sizing call result")
    expectEquals(ERROR_INSUFFICIENT_BUFFER_CODE, lastError(), "sizing call error")
    expect(size.value > 1u) { "required size is ${size.value}" }
    val buffer = allocArray<UShortVar>(size.value.toInt())
    expect(call(buffer, size.ptr) != 0) { "profile call failed: error ${lastError()}" }
    val path = buffer.wide()
    expectEquals(path.length + 1, size.value.toInt(), "returned size counts the terminating NUL")
    path
}

@OptIn(ExperimentalForeignApi::class)
private fun environmentVariable(name: String): String? = memScoped {
    val buffer = allocArray<UShortVar>(MAX_PATH_CHARS * 4)
    val length = GetEnvironmentVariableW(name, buffer, (MAX_PATH_CHARS * 4).toUInt())
    if (length == 0u) null else buffer.wide()
}

/** The NAME=VALUE entries of an environment block: consecutive NUL-terminated strings ending in an empty one. */
@OptIn(ExperimentalForeignApi::class)
private fun parseEnvironmentBlock(block: CPointer<UShortVar>): Map<String, String> {
    val entries = mutableMapOf<String, String>()
    var cursor = block
    while (true) {
        val entry = cursor.wide()
        if (entry.isEmpty()) break
        val separator = entry.indexOf('=', startIndex = 1)
        if (separator > 0) entries[entry.substring(0, separator).uppercase()] = entry.substring(separator + 1)
        cursor = checkNotNull(cursor + (entry.length + 1).toLong())
    }
    return entries
}

@OptIn(ExperimentalForeignApi::class)
fun userenvCases(): List<TestCase> = suite("userenv") {
    case("profiles_directory_is_users_and_sizing_works") {
        val path = profilePath { buffer, size -> GetProfilesDirectoryW(buffer, size) }
        expect(path.lowercase().endsWith("\\users")) { "profiles directory is '$path'" }
        expect(path[1] == ':') { "profiles directory '$path' is not absolute" }
    }
    case("all_users_and_default_profile_directories") {
        val allUsers = profilePath { buffer, size -> GetAllUsersProfileDirectoryW(buffer, size) }
        val default = profilePath { buffer, size -> GetDefaultUserProfileDirectoryW(buffer, size) }
        val profiles = profilePath { buffer, size -> GetProfilesDirectoryW(buffer, size) }
        expect(allUsers.lowercase().endsWith("\\programdata")) { "all users profile directory is '$allUsers'" }
        expectEquals(profiles.lowercase() + "\\default", default.lowercase(), "default profile directory is below the profiles directory")
    }
    case("user_profile_directory_of_the_process_token") {
        val path = withProcessToken { token ->
            profilePath { buffer, size -> GetUserProfileDirectoryW(token, buffer, size) }
        }
        val profiles = profilePath { buffer, size -> GetProfilesDirectoryW(buffer, size) }
        expect(path.lowercase().startsWith(profiles.lowercase() + "\\")) { "user profile '$path' is not below '$profiles'" }
        val fromEnvironment = environmentVariable("USERPROFILE") ?: skip("USERPROFILE is not set")
        expectEquals(fromEnvironment.lowercase(), path.lowercase(), "user profile directory vs USERPROFILE")
    }
    case("user_profile_directory_rejects_a_null_token") {
        memScoped {
            val buffer = allocArray<UShortVar>(MAX_PATH_CHARS)
            val size = alloc<UIntVar>()
            size.value = MAX_PATH_CHARS.toUInt()
            expectEquals(0, GetUserProfileDirectoryW(null, buffer, size.ptr), "result for a null token")
            expect(lastError() != 0u) { "no error code was set" }
        }
    }
    case("environment_block_matches_the_process_environment") {
        withProcessToken(ENVIRONMENT_TOKEN_ACCESS) { token ->
            val block = alloc<COpaquePointerVar>()
            check(CreateEnvironmentBlock(block.ptr, token, 0) != 0) { "CreateEnvironmentBlock failed: error ${lastError()}" }
            try {
                val variables = parseEnvironmentBlock(checkNotNull(block.value).reinterpret())
                expect(variables.size >= 8) { "environment block has only ${variables.size} variables" }
                expect(variables["SYSTEMROOT"]?.lowercase()?.endsWith("\\windows") == true) { "SystemRoot is '${variables["SYSTEMROOT"]}'" }
                val profile = variables["USERPROFILE"] ?: throw AssertionError("USERPROFILE is not in the block")
                expectEquals(profilePath { buffer, size -> GetUserProfileDirectoryW(token, buffer, size) }.lowercase(), profile.lowercase(), "USERPROFILE in the block")
                val userName = environmentVariable("USERNAME")
                if (userName != null) expectEquals(userName.lowercase(), variables["USERNAME"]?.lowercase(), "USERNAME in the block")
            } finally {
                DestroyEnvironmentBlock(block.value)
            }
        }
    }
    case("destroy_environment_block_rejects_null") {
        expectEquals(0, DestroyEnvironmentBlock(null), "result for a null block")
    }
}
