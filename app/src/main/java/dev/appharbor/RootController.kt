package dev.appharbor

data class RootResult(val success: Boolean, val output: String)

object RootController {
    private val safePackage = Regex("^[A-Za-z0-9_.]+$")

    fun safePackages(packages: Collection<String>): List<String> =
        packages.filter { safePackage.matches(it) }.distinct()

    fun runBatch(command: String, packages: Collection<String>): RootResult {
        val safePackages = safePackages(packages)
        if (safePackages.isEmpty()) {
            return RootResult(false, "No valid package names were selected.")
        }
        val script = buildString {
            append("result=0; ")
            safePackages.forEach { packageName ->
                append(command).append(' ').append(packageName)
                append("; code=\$?; echo '").append(packageName)
                append(": exit '\"\$code\"; [ \"\$code\" -eq 0 ] || result=1; ")
            }
            append("exit \$result")
        }
        return run(script)
    }

    fun run(command: String): RootResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { stream ->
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
                status = runCatching { process.exitValue() }.getOrNull()
                if (status != null) break
                Thread.sleep(POLL_INTERVAL_MS)
            }
            if (status == null) {
                process.destroy()
                val destroyDeadline = System.nanoTime() + DESTROY_TIMEOUT_NANOS
                while (System.nanoTime() < destroyDeadline) {
                    if (runCatching { process.exitValue() }.getOrNull() != null) break
                    Thread.sleep(POLL_INTERVAL_MS)
                }
                reader.join(READER_JOIN_MS)
                RootResult(false, "Root command timed out.")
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
        } catch (error: Exception) {
            RootResult(false, error.message ?: "Root access is not available.")
        }
    }

    private const val TIMEOUT_NANOS = 40_000_000_000L
    private const val DESTROY_TIMEOUT_NANOS = 3_000_000_000L
    private const val POLL_INTERVAL_MS = 50L
    private const val READER_JOIN_MS = 1_500L
    private const val MAX_OUTPUT_CHARS = 64_000
}
