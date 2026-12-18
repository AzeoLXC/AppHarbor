package dev.appharbor

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportResult(
    val archive: File,
    val exportedPackages: Int,
    val skippedPackages: List<String>,
    val fileCount: Int
)

class ArchiveManager(context: Context) {
    private val appContext = context.applicationContext

    fun copyImport(uri: Uri): File {
        val target = File(appContext.cacheDir, "inspect-${UUID.randomUUID()}.apk")
        try {
            val input = appContext.contentResolver.openInputStream(uri)
                ?: error("The file could not be opened.")
            input.use { stream ->
                FileOutputStream(target).use { output -> stream.copyTo(output) }
            }
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    fun export(apps: List<AppSummary>): ExportResult {
        val archive = File(appContext.cacheDir, "appharbor-${System.currentTimeMillis()}.zip")
        var exportedPackages = 0
        var fileCount = 0
        val skipped = mutableListOf<String>()
        try {
            ZipOutputStream(FileOutputStream(archive)).use { zip ->
                apps.forEach { app ->
                    val paths = (listOfNotNull(app.sourceApk) + app.splitApks).distinct()
                    val readable = paths.map(::File).filter { it.isFile && it.canRead() }
                    if (readable.isEmpty()) {
                        skipped += app.packageName
                        return@forEach
                    }
                    readable.forEachIndexed { index, source ->
                        val suffix = if (index == 0) ".apk" else "-split$index.apk"
                        zip.putNextEntry(ZipEntry(app.packageName + suffix))
                        FileInputStream(source).use { it.copyTo(zip) }
                        zip.closeEntry()
                        fileCount++
                    }
                    exportedPackages++
                }
            }
        } catch (error: Exception) {
            archive.delete()
            throw error
        }
        if (exportedPackages == 0 || fileCount == 0) {
            archive.delete()
            error("No readable APK files were found.")
        }
        return ExportResult(archive, exportedPackages, skipped, fileCount)
    }

    fun copyExport(archive: File, uri: Uri) {
        val output = appContext.contentResolver.openOutputStream(uri, "w")
            ?: error("The destination could not be opened.")
        output.use { stream ->
            FileInputStream(archive).use { it.copyTo(stream) }
        }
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
                    FileInputStream(file).use { input -> input.copyTo(output) }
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
}
