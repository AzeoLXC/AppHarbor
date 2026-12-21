package dev.appharbor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

// Pure export planning: a package is exported only when its base APK and
// every split APK are readable, so a partial split set is never reported
// as a successful backup.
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

    fun copyImport(uri: Uri): File {
        val target = File(appContext.cacheDir, "inspect-${UUID.randomUUID()}.apk")
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: error("The file could not be opened.")
            input.use { stream ->
                FileOutputStream(target).use { output ->
                    stream.copyTo(output, COPY_BUFFER_BYTES)
                }
            }
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    // Streams the ZIP straight to the document the user picked. APK files
    // are already compressed, so entries are stored without recompression
    // and no intermediate archive is written to the cache.
    fun export(apps: List<AppSummary>, destination: Uri): ExportResult {
        val plan = ExportPlanner.plan(apps) { path ->
            File(path).let { it.isFile && it.canRead() }
        }
        if (plan.exportedPackages == 0 || plan.entries.isEmpty()) {
            error("No complete APK set was readable for export.")
        }
        val output = appContext.contentResolver.openOutputStream(destination, "wt")
            ?: error("The destination could not be opened.")
        val skipped = plan.skippedPackages.toMutableList()
        var exportedPackages = 0
        var fileCount = 0
        ZipOutputStream(BufferedOutputStream(output, COPY_BUFFER_BYTES)).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            plan.entries.groupBy { it.packageName }.forEach { (packageName, entries) ->
                // Files can change between planning and copying; recheck the
                // whole set so a package is never archived incomplete.
                val stillComplete = entries.all { entry ->
                    File(entry.sourcePath).let { it.isFile && it.canRead() }
                }
                if (!stillComplete) {
                    skipped += packageName
                    return@forEach
                }
                entries.forEach { entry ->
                    zip.putNextEntry(ZipEntry(entry.entryName))
                    FileInputStream(File(entry.sourcePath)).use { input ->
                        input.copyTo(zip, COPY_BUFFER_BYTES)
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
    }
}
