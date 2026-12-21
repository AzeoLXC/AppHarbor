package dev.appharbor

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
    val splitApks: List<String>
)

data class PermissionRecord(
    val name: String,
    val granted: Boolean,
    val dangerous: Boolean
)

data class ComponentRecord(
    val type: String,
    val name: String,
    val exported: Boolean,
    val enabled: Boolean
)

data class PackageDetails(
    val summary: AppSummary,
    val permissions: List<PermissionRecord>,
    val components: List<ComponentRecord>,
    val archivePath: String? = null
) {
    val isArchive: Boolean get() = archivePath != null
}

data class SavedList(
    val name: String,
    val packages: List<String>
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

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
