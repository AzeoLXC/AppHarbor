package dev.appharbor

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
data class AppSummary(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val system: Boolean,
    val enabled: Boolean,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val sourceApk: String?,
    val splitApks: List<String>,
    // Search and sort keys are normalized once when the inventory loads,
    // not on every keystroke in the search field.
    val labelKey: String = label.lowercase(Locale.ROOT),
    val packageKey: String = packageName.lowercase(Locale.ROOT)
)

@Immutable
data class PermissionRecord(
    val name: String,
    val granted: Boolean,
    val dangerous: Boolean
)

@Immutable
data class ComponentRecord(
    val type: String,
    val name: String,
    val exported: Boolean,
    val enabled: Boolean
)

@Immutable
data class PackageDetails(
    val summary: AppSummary,
    val permissions: List<PermissionRecord>,
    val components: List<ComponentRecord>,
    val archivePath: String? = null,
    val signerSha256: String? = null,
    val apkSizeBytes: Long = 0L,
    val targetSdk: Int = 0,
    val minSdk: Int = 0,
    // Set only for an inspected archive whose package is already installed,
    // so the UI can warn before a downgrade install is attempted.
    val installedVersionName: String? = null,
    val installedVersionCode: Long? = null
) {
    val isArchive: Boolean get() = archivePath != null
}

@Immutable
data class SavedList(
    val name: String,
    val packages: List<String>
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Immutable
data class AppSettings(
    val includeSystem: Boolean = true,
    val includeDisabled: Boolean = true,
    val sortByRecent: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true
)

enum class RootAction(
    val title: String,
    val command: String,
    val refreshAfter: Boolean,
    val destructive: Boolean = false
) {
    DISABLE("Disable packages", "pm disable-user --user 0", refreshAfter = true),
    ENABLE("Enable packages", "pm enable --user 0", refreshAfter = true),
    FORCE_STOP("Force stop apps", "am force-stop --user 0", refreshAfter = false),
    CLEAR_DATA("Clear app data", "pm clear --user 0", refreshAfter = false, destructive = true),
    UNINSTALL("Uninstall apps for user 0", "pm uninstall --user 0", refreshAfter = true, destructive = true)
}
