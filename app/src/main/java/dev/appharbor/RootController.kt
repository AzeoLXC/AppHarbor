package dev.appharbor

import android.os.Build

data class RootResult(
    val success: Boolean,
    val output: String,
    val failedPackages: List<String> = emptyList()
)

object RootController {
    private val safePackage = Regex("^[A-Za-z0-9_.]+$")

    // Packages whose disable, clear, force-stop, or uninstall can break the
    // current user session. Enable stays allowed so they can be recovered.
    private val criticalPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.providers.telephony"
    )

    fun safePackages(packages: Collection<String>): List<String> =
        packages.filter { safePackage.matches(it) }.distinct()

    fun blockedPackages(
        action: RootAction,
        packages: Collection<String>,
        ownPackage: String
    ): List<String> {
        if (action == RootAction.ENABLE) return emptyList()
        return safePackages(packages).filter {
            it == ownPackage || it in criticalPackages
        }
    }

    fun runBatch(
        action: RootAction,
        packages: Collection<String>,
        ownPackage: String
    ): RootResult {
        val blocked = blockedPackages(action, packages, ownPackage).toSet()
        val targets = safePackages(packages).filterNot { it in blocked }
        if (targets.isEmpty()) {
            return RootResult(
                success = false,
                output = if (blocked.isEmpty()) {
                    "No valid package names were selected."
                } else {
                    "Blocked critical package(s): ${blocked.joinToString(", ")}"
                },
                failedPackages = blocked.toList()
            )
        }
        val result = run(buildScript(action, targets))
        val parsed = parseOutput(result.output, targets, action)
        val failed = (parsed.failedPackages + blocked).distinct()
        val output = buildString {
            append(
                result.output.lineSequence()
                    .filter { parseMarker(it) == null }
                    .joinToString("\n")
                    .trim()
            )
            if (blocked.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("Blocked critical package(s): ")
                append(blocked.joinToString(", "))
            }
        }
        return RootResult(
            success = result.success && failed.isEmpty(),
            output = output.ifBlank { if (failed.isEmpty()) "Done." else "Command failed." },
            failedPackages = failed
        )
    }

    internal fun buildScript(action: RootAction, packages: List<String>): String =
        buildString {
            packages.forEach { packageName ->
                append("out=\$(")
                append(action.command).append(' ').append(packageName)
                append(" 2>&1); code=\$?; ")
                append("printf '%s\\n' \"\$out\"; ")
                append("echo '").append(MARKER).append(' ').append(packageName)
                append(" '\"\$code\"; ")
            }
        }

    internal data class ParsedOutput(val failedPackages: List<String>)

    internal fun parseOutput(
        output: String,
        packages: List<String>,
        action: RootAction
    ): ParsedOutput {
        val failed = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        val segment = StringBuilder()
        output.lineSequence().forEach { line ->
            val marker = parseMarker(line)
            if (marker == null) {
                segment.appendLine(line)
            } else {
                val (packageName, code) = marker
                seen += packageName
                if (code != 0 || hasFailureText(segment) ||
                    !hasExpectedResult(action, segment)
                ) {
                    failed += packageName
                }
                segment.clear()
            }
        }
        // A package without a marker never reported back, so it cannot be
        // counted as a success.
        packages.filterNot { it in seen }.forEach { failed += it }
        return ParsedOutput(failed.distinct())
    }

    private fun parseMarker(line: String): Pair<String, Int>? {
        val parts = line.trim().split(' ')
        if (parts.size != 3 || parts[0] != MARKER) return null
        val code = parts[2].toIntOrNull() ?: return null
        return parts[1] to code
    }

    // Exit code 0 is not proof on its own: pm can print a failure or leave
    // the package in the previous state while still exiting 0.
    private fun hasExpectedResult(action: RootAction, segment: CharSequence): Boolean {
        val text = segment.toString()
        return when (action) {
            RootAction.ENABLE ->
                NEW_STATE.find(text)?.groupValues?.get(1) in setOf("enabled", "default")
            RootAction.DISABLE ->
                NEW_STATE.find(text)?.groupValues?.get(1) in
                    setOf("disabled", "disabled-user", "disabled-until-used")
            RootAction.CLEAR_DATA, RootAction.UNINSTALL ->
                text.lineSequence().any { it.trim() == "Success" }
            RootAction.FORCE_STOP -> true
        }
    }

    private fun hasFailureText(segment: CharSequence): Boolean {
        val text = segment.toString()
        return FAILURE_PATTERNS.any { it.containsMatchIn(text) }
    }

    private fun run(command: String): RootResult {
        var process: Process? = null
        return try {
            val started = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            process = started
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    started.inputStream.bufferedReader().use { stream ->
                        val buffer = CharArray(4096)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            synchronized(output) {
                                if (output.length < MAX_OUTPUT_CHARS) {
                                    output.append(buffer, 0, read)
                                }
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val deadline = System.nanoTime() + TIMEOUT_NANOS
            var status: Int? = null
            while (System.nanoTime() < deadline) {
                status = runCatching { started.exitValue() }.getOrNull()
                if (status != null) break
                Thread.sleep(POLL_INTERVAL_MS)
            }
            if (status == null) {
                terminate(started)
                reader.join(READER_JOIN_MS)
                val partial = synchronized(output) { output.toString().trim() }
                RootResult(
                    success = false,
                    output = listOf(partial, "Root command timed out.")
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                )
            } else {
                reader.join(READER_JOIN_MS)
                val text = synchronized(output) { output.toString().trim() }
                RootResult(
                    success = status == 0,
                    output = text.ifBlank {
                        if (status == 0) "Done." else "Command failed ($status)."
                    }
                )
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            process?.let(::terminate)
            RootResult(false, "Root command was interrupted.")
        } catch (error: Exception) {
            process?.let(::terminate)
            RootResult(false, error.message ?: "Root access is not available.")
        }
    }

    private fun terminate(process: Process) {
        if (runCatching { process.exitValue() }.isSuccess) return
        process.destroy()
        val deadline = System.nanoTime() + DESTROY_TIMEOUT_NANOS
        while (System.nanoTime() < deadline) {
            if (runCatching { process.exitValue() }.isSuccess) return
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            process.destroyForcibly()
        } else {
            process.destroy()
        }
    }

    private const val MARKER = "@@APPHARBOR@@"
    private val NEW_STATE = Regex("new state:\\s*([a-z-]+)")
    private val FAILURE_PATTERNS = listOf(
        Regex("(?im)^\\s*failure\\b"),
        Regex("(?im)^\\s*failed\\b"),
        Regex("(?im)^\\s*error\\b"),
        Regex("(?im)\\bexception\\b")
    )

    // Large batches and a slow root prompt share this budget, so it is
    // deliberately longer than a single package action needs.
    private const val TIMEOUT_NANOS = 120_000_000_000L
    private const val DESTROY_TIMEOUT_NANOS = 3_000_000_000L
    private const val POLL_INTERVAL_MS = 50L
    private const val READER_JOIN_MS = 1_500L
    private const val MAX_OUTPUT_CHARS = 512_000
}
