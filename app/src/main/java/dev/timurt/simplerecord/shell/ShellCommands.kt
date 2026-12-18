package dev.timurt.simplerecord.shell

import dev.timurt.simplerecord.core.logging.Logger
import java.util.concurrent.TimeUnit

internal object ShellCommands {
    private val log = Logger("ShellCommands")
    private const val TIMEOUT_SECONDS = 10L

    data class Result(val exitCode: Int, val stdout: String, val stderr: String) {
        val ok get() = exitCode == 0
    }

    /** For frequent background checks: no logging on success, null on failure. */
    fun runQuiet(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) out else null
    }.getOrNull()

    fun run(vararg command: String): Result {
        log.d { "run ${command.joinToString(" ")}" }
        val process = ProcessBuilder(*command).start()
        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        val exitCode = if (process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.exitValue()
        } else {
            process.destroyForcibly()
            -1
        }
        val result = Result(exitCode, stdout.trim(), stderr.trim())
        log.d { "exit=$exitCode for ${command.first()} ${command.getOrNull(1).orEmpty()}" }
        if (result.stderr.isNotEmpty()) log.w { "stderr: ${result.stderr}" }
        return result
    }
}
