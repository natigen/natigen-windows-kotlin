@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.natigen.windows.integration

import kotlin.system.exitProcess

/** Thrown by a case that cannot run on this machine; reported as SKIP with its reason, never as a failure. */
class SkipException(reason: String) : RuntimeException(reason)

fun skip(reason: String): Nothing = throw SkipException(reason)

class TestCase(val module: String, val name: String, val body: () -> Unit)

class Suite(private val module: String) {
    val cases = mutableListOf<TestCase>()

    fun case(name: String, body: () -> Unit) {
        cases += TestCase(module, name, body)
    }
}

fun suite(module: String, build: Suite.() -> Unit): List<TestCase> = Suite(module).apply(build).cases

fun expect(condition: Boolean, message: () -> String) {
    if (!condition) throw AssertionError(message())
}

fun <T> expectEquals(expected: T, actual: T, what: String) {
    if (expected != actual) throw AssertionError("$what: expected <$expected> but was <$actual>")
}

/**
 * Every generated module in tools/modules.json. The harness fails if a module has fewer than
 * MIN_CASES_PER_MODULE cases; tools/test_tools.py checks that this list matches the catalog.
 */
val GENERATED_MODULES = listOf("toolhelp", "psapi", "iphlpapi", "wtsapi", "userenv", "powrprof", "pdh", "sddl", "aclapi", "winevt")

const val MIN_CASES_PER_MODULE = 5

private enum class Outcome { PASS, FAIL, SKIP }

private fun allCases(): List<TestCase> =
    toolhelpCases() + psapiCases() + iphlpapiCases() + wtsapiCases() + userenvCases() +
        powrprofCases() + pdhCases() + sddlCases() + aclapiCases() + winevtCases() + crossCases()

/**
 * Integration and end-to-end tests of every generated Win32 module, run against the real DLLs.
 * Prints one PASS, FAIL or SKIP line per case and a summary per module; the exit code is 1 if any
 * case fails or a module has too few cases. Optional arguments select modules to run.
 */
fun main(args: Array<String>) {
    val cases = allCases().filter { args.isEmpty() || it.module in args }
    val results = mutableMapOf<String, IntArray>()
    for (case in cases) {
        val counts = results.getOrPut(case.module) { IntArray(Outcome.entries.size) }
        val (outcome, detail) = try {
            case.body()
            Outcome.PASS to ""
        } catch (skipped: SkipException) {
            Outcome.SKIP to (skipped.message ?: "")
        } catch (failure: Throwable) {
            Outcome.FAIL to (failure.message ?: failure.toString())
        }
        counts[outcome.ordinal]++
        println("$outcome ${case.module}.${case.name}" + if (detail.isEmpty()) "" else " -- $detail")
    }
    var failed = results.values.sumOf { it[Outcome.FAIL.ordinal] }
    println()
    for ((module, counts) in results) {
        println("$module: ${counts[Outcome.PASS.ordinal]} passed, ${counts[Outcome.FAIL.ordinal]} failed, ${counts[Outcome.SKIP.ordinal]} skipped")
    }
    if (args.isEmpty()) {
        for (module in GENERATED_MODULES) {
            val total = results[module]?.sum() ?: 0
            if (total < MIN_CASES_PER_MODULE) {
                println("FAIL coverage.$module -- $total cases, need at least @MIN_CASES_PER_MODULE")
                failed++
            }
        }
    }
    val total = results.values.sumOf { it.sum() }
    println("TOTAL: $total cases, ${results.values.sumOf { it[Outcome.PASS.ordinal] }} passed, $failed failed, ${results.values.sumOf { it[Outcome.SKIP.ordinal] }} skipped")
    exitProcess(if (failed == 0) 0 else 1)
}
