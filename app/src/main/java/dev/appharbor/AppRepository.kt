package dev.appharbor

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import java.io.File

class AppRepository(context: Context) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val iconCache = LruCache<String, Bitmap>(ICON_CACHE_SIZE)

    @Suppress("DEPRECATION")
    private val inspectionFlags =
        PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            (if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES)

    fun installedApps(): List<AppSummary> =
        installedApplications().mapNotNull { info ->
            runCatching {
                summary(packageInfo(info.packageName, 0), info)
            }.getOrNull()
        }

    fun details(packageName: String): PackageDetails? = runCatching {
        val info = packageInfo(packageName, inspectionFlags)
        val appInfo = info.applicationInfo ?: return@runCatching null
        details(info, appInfo)
    }.getOrNull()

    fun inspectArchive(file: File): PackageDetails? = runCatching {
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, inspectionFlags)
            ?: return@runCatching null
        val appInfo = info.applicationInfo ?: return@runCatching null
        appInfo.sourceDir = file.absolutePath
        appInfo.publicSourceDir = file.absolutePath
        details(info, appInfo, archivePath = file.absolutePath)
    }.getOrNull()

    fun icon(packageName: String, archivePath: String? = null): Bitmap? {
        val key = archivePath?.let { "archive:$it" } ?: "package:$packageName"
        iconCache.get(key)?.let { return it }
        val drawable = runCatching {
            if (archivePath == null) {
                pm.getApplicationIcon(packageName)
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageArchiveInfo(archivePath, 0)
                val appInfo = info?.applicationInfo ?: return@runCatching null
                appInfo.sourceDir = archivePath
                appInfo.publicSourceDir = archivePath
                appInfo.loadIcon(pm)
            }
        }.getOrNull() ?: return null
        return drawable.toBitmap().also { iconCache.put(key, it) }
    }

    private fun installedApplications(): List<ApplicationInfo> {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            pm.getInstalledApplications(0)
        }
    }

    private fun packageInfo(packageName: String, flags: Int): PackageInfo {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageInfo(packageName, flags)
        }
    }

    private fun summary(info: PackageInfo, appInfo: ApplicationInfo): AppSummary {
        @Suppress("DEPRECATION")
        val legacyVersionCode = info.versionCode.toLong()
        return AppSummary(
            packageName = info.packageName,
            label = runCatching { appInfo.loadLabel(pm).toString() }
                .getOrDefault(info.packageName),
            versionName = info.versionName ?: "Unknown version",
            versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else legacyVersionCode,
            system = appInfo.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
            enabled = isEnabled(info.packageName, appInfo),
            firstInstallTime = info.firstInstallTime,
            lastUpdateTime = info.lastUpdateTime,
            sourceApk = appInfo.sourceDir,
            splitApks = appInfo.splitSourceDirs?.toList().orEmpty()
        )
    }

    private fun details(
        info: PackageInfo,
        appInfo: ApplicationInfo,
        archivePath: String? = null
    ): PackageDetails {
        val permissions = info.requestedPermissions.orEmpty().map { permission ->
            val declared = runCatching {
                @Suppress("DEPRECATION")
                pm.getPermissionInfo(permission, 0)
            }.getOrNull()
            val protection = declared?.protectionLevel ?: PermissionInfo.PROTECTION_NORMAL
            PermissionRecord(
                name = permission,
                granted = archivePath == null &&
                    pm.checkPermission(permission, info.packageName) ==
                    PackageManager.PERMISSION_GRANTED,
                dangerous = (protection and PermissionInfo.PROTECTION_MASK_BASE) ==
                    PermissionInfo.PROTECTION_DANGEROUS
            )
        }
        val components = buildList {
            info.activities.orEmpty().forEach { add(it.asRecord("Activity")) }
            info.services.orEmpty().forEach { add(it.asRecord("Service")) }
            info.receivers.orEmpty().forEach { add(it.asRecord("Receiver")) }
            info.providers.orEmpty().forEach { add(it.asRecord("Provider")) }
        }
        return PackageDetails(
            summary = summary(info, appInfo),
            permissions = permissions,
            components = components,
            archivePath = archivePath
        )
    }

    private fun isEnabled(packageName: String, appInfo: ApplicationInfo): Boolean {
        val state = runCatching { pm.getApplicationEnabledSetting(packageName) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> appInfo.enabled
        }
    }

    private fun ComponentInfo.asRecord(kind: String) = ComponentRecord(
        type = kind,
        name = name,
        exported = exported,
        enabled = enabled
    )

    private fun Drawable.toBitmap(): Bitmap {
        if (this is BitmapDrawable && bitmap != null) return bitmap
        val width = intrinsicWidth.takeIf { it > 0 } ?: ICON_SIZE_PX
        val height = intrinsicHeight.takeIf { it > 0 } ?: ICON_SIZE_PX
        val scale = ICON_SIZE_PX.toFloat() / maxOf(width, height)
        val targetWidth = (width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val oldBounds = copyBounds()
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        bounds = oldBounds
        return bitmap
    }

    private companion object {
        const val ICON_CACHE_SIZE = 160
        const val ICON_SIZE_PX = 144
    }
}
