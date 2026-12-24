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
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class AppRepository(context: Context) {
    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager

    // Bounded by bytes, not entry count: a few oversized icons cannot push
    // the cache far past its budget.
    private val iconCache = object : LruCache<String, Bitmap>(ICON_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val iconLocks = Array(ICON_LOCK_STRIPES) { Any() }
    private val permissionProtection = ConcurrentHashMap<String, Int>()

    @Suppress("DEPRECATION")
    private val inspectionFlags =
        PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.MATCH_DISABLED_COMPONENTS or
            if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }

    // One PackageManager call for the whole inventory instead of one
    // getPackageInfo round trip per package.
    fun installedApps(): List<AppSummary> =
        installedPackages().mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            runCatching {
                summary(info, appInfo, enabled = appInfo.enabled)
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

    fun cachedIcon(
        packageName: String,
        archivePath: String? = null,
        targetPx: Int = ICON_SIZE_PX
    ): Bitmap? = iconCache.get(iconKey(packageName, archivePath, targetPx))

    fun icon(
        packageName: String,
        archivePath: String? = null,
        targetPx: Int = ICON_SIZE_PX
    ): Bitmap? {
        val key = iconKey(packageName, archivePath, targetPx)
        iconCache.get(key)?.let { return it }
        // Dedupe concurrent loads of the same icon behind a striped lock.
        synchronized(iconLocks[(key.hashCode() and Int.MAX_VALUE) % ICON_LOCK_STRIPES]) {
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
            return drawable.toBitmap(iconBucket(targetPx)).also { iconCache.put(key, it) }
        }
    }

    // Drop icons whose package changed version or disappeared, so an
    // updated app does not keep showing its old icon.
    fun invalidateIcons(previous: List<AppSummary>, current: List<AppSummary>) {
        val currentByPackage = current.associateBy { it.packageName }
        previous.forEach { old ->
            val next = currentByPackage[old.packageName]
            if (next == null ||
                next.versionCode != old.versionCode ||
                next.lastUpdateTime != old.lastUpdateTime
            ) {
                ICON_BUCKETS.forEach { bucket ->
                    iconCache.remove(iconKey(old.packageName, null, bucket))
                }
            }
        }
    }

    // Icons render at the size the row actually shows on this display
    // density, bucketed so nearby sizes share one cache entry.
    private fun iconBucket(targetPx: Int): Int =
        ICON_BUCKETS.firstOrNull { it >= targetPx } ?: ICON_BUCKETS.last()

    private fun iconKey(
        packageName: String,
        archivePath: String?,
        targetPx: Int
    ): String {
        val bucket = iconBucket(targetPx)
        return if (archivePath == null) {
            "package:$packageName:$bucket"
        } else {
            val file = File(archivePath)
            "archive:$archivePath:${file.length()}:${file.lastModified()}:$bucket"
        }
    }

    private fun installedPackages(): List<PackageInfo> {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getInstalledPackages(0)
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

    private fun summary(
        info: PackageInfo,
        appInfo: ApplicationInfo,
        enabled: Boolean = isEnabled(info.packageName, appInfo)
    ): AppSummary {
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
            enabled = enabled,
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
        val requested = info.requestedPermissions.orEmpty()
        val requestedFlags = info.requestedPermissionsFlags
        val permissions = requested.mapIndexed { index, permission ->
            val protection = protectionLevel(permission)
            val granted = archivePath == null && when {
                requestedFlags != null && index < requestedFlags.size ->
                    requestedFlags[index] and
                        PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
                else -> pm.checkPermission(permission, info.packageName) ==
                    PackageManager.PERMISSION_GRANTED
            }
            PermissionRecord(
                name = permission,
                granted = granted,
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
        val installed = if (archivePath == null) {
            null
        } else {
            runCatching { packageInfo(info.packageName, 0) }.getOrNull()
        }
        return PackageDetails(
            summary = summary(info, appInfo),
            permissions = permissions,
            components = components,
            archivePath = archivePath,
            signerSha256 = signerSha256(info),
            apkSizeBytes = apkSizeBytes(appInfo, archivePath),
            targetSdk = appInfo.targetSdkVersion,
            minSdk = appInfo.minSdkVersion,
            installedVersionName = installed?.versionName,
            installedVersionCode = installed?.let { versionCodeOf(it) }
        )
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun apkSizeBytes(appInfo: ApplicationInfo, archivePath: String?): Long {
        val paths = if (archivePath != null) {
            listOf(archivePath)
        } else {
            listOfNotNull(appInfo.sourceDir) +
                appInfo.splitSourceDirs.orEmpty().toList()
        }
        return paths.sumOf { path ->
            runCatching { File(path).length() }.getOrDefault(0L)
        }
    }

    private fun signerSha256(info: PackageInfo): String? {
        val certificate = runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                val signingInfo = info.signingInfo ?: return@runCatching null
                val signers = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                signers?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
        }.getOrNull() ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate)
        return digest.joinToString(":") { byte -> "%02X".format(byte) }
    }

    private fun protectionLevel(permission: String): Int {
        permissionProtection[permission]?.let { return it }
        val declared = runCatching {
            @Suppress("DEPRECATION")
            pm.getPermissionInfo(permission, 0).protectionLevel
        }.getOrNull() ?: return PermissionInfo.PROTECTION_NORMAL
        permissionProtection[permission] = declared
        return declared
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

    private fun Drawable.toBitmap(targetPx: Int): Bitmap {
        if (this is BitmapDrawable && bitmap != null &&
            maxOf(bitmap.width, bitmap.height) in 1..targetPx
        ) {
            return bitmap
        }
        val width = intrinsicWidth.takeIf { it > 0 } ?: targetPx
        val height = intrinsicHeight.takeIf { it > 0 } ?: targetPx
        val scale = targetPx.toFloat() / maxOf(width, height)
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
        const val ICON_CACHE_KB = 16 * 1024
        const val ICON_SIZE_PX = 144
        val ICON_BUCKETS = listOf(96, 144, 192, 288)
        const val ICON_LOCK_STRIPES = 16
    }
}
