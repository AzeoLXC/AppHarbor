package dev.appharbor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ExportResult(
    val exportedPackages: Int,
    val skippedPackages: List<String>,
    val fileCount: Int
)

data class ExportEntry(
    val packageName: String,
    val sourcePath: String,
    val entryName: String
)

data class ExportPlan(
    val entries: List<ExportEntry>,
    val exportedPackages: Int,
    val skippedPackages: List<String>
)

object ExportPlanner {
    fun plan(
        apps: List<AppSummary>,
        isReadable: (String) -> Boolean
    ): ExportPlan {
        val entries = mutableListOf<ExportEntry>()
        val skipped = mutableListOf<String>()
        val usedEntryNames = mutableSetOf<String>()
        var exportedPackages = 0

        apps.distinctBy { it.packageName }.forEach { app ->
            val base = app.sourceApk
            val splits = app.splitApks.distinct()
            val complete = base != null &&
                isReadable(base) &&
                splits.all(isReadable)
            if (!complete) {
                skipped += app.packageName
                return@forEach
            }

            val packageEntries = mutableListOf<ExportEntry>()
            packageEntries += ExportEntry(
                packageName = app.packageName,
                sourcePath = base,
                entryName = uniqueName("${app.packageName}.apk", usedEntryNames)
            )
            splits.forEachIndexed { index, splitPath ->
                val splitName = splitPath.substringAfterLast('/')
                    .ifBlank { "split${index + 1}.apk" }
                packageEntries += ExportEntry(
                    packageName = app.packageName,
                    sourcePath = splitPath,
                    entryName = uniqueName(
                        "${app.packageName}-$splitName",
                        usedEntryNames
                    )
                )
            }
            entries += packageEntries
            exportedPackages++
        }
        return ExportPlan(entries, exportedPackages, skipped)
    }

    private fun uniqueName(candidate: String, used: MutableSet<String>): String {
        if (used.add(candidate)) return candidate
        val stem = candidate.removeSuffix(".apk")
        var suffix = 2
        while (true) {
            val next = "$stem-$suffix.apk"
            if (used.add(next)) return next
            suffix++
        }
    }
}

class ArchiveManager(context: Context) {
    private val appContext = context.applicationContext

    fun cleanupStaleImports(maxAgeMs: Long = STALE_IMPORT_MAX_AGE_MS) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        appContext.cacheDir.listFiles { file ->
            file.name.startsWith("inspect-") && file.name.endsWith(".apk")
        }?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
    }

    suspend fun copyImport(
        uri: Uri,
        onProgress: (Float?) -> Unit = {}
    ): File {
        val target = File(appContext.cacheDir, "inspect-${UUID.randomUUID()}.apk")
        try {
            val expectedBytes = querySize(uri)
            if (expectedBytes != null && expectedBytes > 0) {
                val available = StatFs(appContext.cacheDir.absolutePath)
                    .availableBytes
                if (expectedBytes > available) {
                    error("Not enough free storage to inspect this APK.")
                }
            }
            val input = appContext.contentResolver.openInputStream(uri)
                ?: error("The file could not be opened.")
            input.use { stream ->
                FileOutputStream(target).use { output ->
                    copyWithProgress(stream, output, expectedBytes, onProgress)
                }
            }
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        } finally {
            onProgress(null)
        }
    }

    private fun deleteDocument(uri: Uri) {
        runCatching {
            DocumentsContract.deleteDocument(appContext.contentResolver, uri)
        }
    }

    private fun querySize(uri: Uri): Long? = runCatching {
        appContext.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getLong(0)
            } else {
                null
            }
        }
    }.getOrNull()

    private suspend fun copyWithProgress(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        totalBytes: Long?,
        onProgress: (Float?) -> Unit,
        alreadyCopied: Long = 0L,
        buffer: ByteArray = ByteArray(COPY_BUFFER_BYTES)
    ): Long {
        var copied = alreadyCopied
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
            if (totalBytes != null && totalBytes > 0) {
                onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
            }
        }
        return copied
    }

    suspend fun export(
        apps: List<AppSummary>,
        destination: Uri,
        onProgress: (Float?) -> Unit = {}
    ): ExportResult {
        val plan = try {
            ExportPlanner.plan(apps) { path ->
                File(path).let { it.isFile && it.canRead() }
            }.also { planned ->
                if (planned.exportedPackages == 0 || planned.entries.isEmpty()) {
                    error("No complete APK set was readable for export.")
                }
            }
        } catch (error: Exception) {
            deleteDocument(destination)
            throw error
        }
        val output = try {
            appContext.contentResolver.openOutputStream(destination, "wt")
                ?: error("The destination could not be opened.")
        } catch (error: Exception) {
            deleteDocument(destination)
            throw error
        }
        val skipped = plan.skippedPackages.toMutableList()
        var exportedPackages = 0
        var fileCount = 0
        var totalBytes = plan.entries.sumOf { entry ->
            runCatching { File(entry.sourcePath).length() }.getOrDefault(0L)
        }
        var copiedBytes = 0L
        val copyBuffer = ByteArray(COPY_BUFFER_BYTES)
        try {
            ZipOutputStream(
                BufferedOutputStream(output, COPY_BUFFER_BYTES)
            ).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                plan.entries.groupBy { it.packageName }
                    .forEach { (packageName, entries) ->
                        val stillComplete = entries.all { entry ->
                            File(entry.sourcePath).let {
                                it.isFile && it.canRead()
                            }
                        }
                        if (!stillComplete) {
                            skipped += packageName
                            totalBytes -= entries.sumOf { entry ->
                                runCatching { File(entry.sourcePath).length() }
                                    .getOrDefault(0L)
                            }
                            if (totalBytes > 0) {
                                onProgress(
                                    (copiedBytes.toFloat() / totalBytes)
                                        .coerceIn(0f, 1f)
                                )
                            }
                            return@forEach
                        }
                        entries.forEach { entry ->
                            zip.putNextEntry(ZipEntry(entry.entryName))
                            FileInputStream(File(entry.sourcePath)).use { input ->
                                copiedBytes = copyWithProgress(
                                    input,
                                    zip,
                                    totalBytes,
                                    onProgress,
                                    alreadyCopied = copiedBytes,
                                    buffer = copyBuffer
                                )
                            }
                            zip.closeEntry()
                            fileCount++
                        }
                        exportedPackages++
                    }
            }
            if (exportedPackages == 0) {
                error("No complete APK set was readable for export.")
            }
        } catch (error: Exception) {
            deleteDocument(destination)
            throw error
        } finally {
            onProgress(null)
        }
        return ExportResult(
            exportedPackages = exportedPackages,
            skippedPackages = skipped,
            fileCount = fileCount
        )
    }

    fun install(file: File) {
        require(file.isFile) { "The selected APK file is no longer available." }
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL
        ).apply { setSize(file.length()) }
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { output ->
                    FileInputStream(file).use { input ->
                        input.copyTo(output, COPY_BUFFER_BYTES)
                    }
                    session.fsync(output)
                }
                val callback = Intent(appContext, InstallStatusReceiver::class.java)
                    .setAction(InstallStatusReceiver.ACTION_INSTALL_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    callback,
                    flags
                )
                session.commit(pending.intentSender)
                committed = true
            }
        } finally {
            if (!committed) runCatching { installer.abandonSession(sessionId) }
        }
    }

    private companion object {
        const val COPY_BUFFER_BYTES = 256 * 1024
        const val STALE_IMPORT_MAX_AGE_MS = 24L * 60 * 60 * 1000
    }
}
