package dev.appharbor.ui.screens

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.appharbor.BusyOperation
import dev.appharbor.ComponentRecord
import dev.appharbor.DetailsState
import dev.appharbor.PackageDetails
import dev.appharbor.PermissionRecord
import dev.appharbor.RootAction
import dev.appharbor.UiStateLogic
import dev.appharbor.VersionRelation
import dev.appharbor.ui.components.AppIcon
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.components.EmptyState
import dev.appharbor.ui.components.InfoRow
import dev.appharbor.ui.components.SectionCard
import dev.appharbor.ui.components.StatusPill
import java.text.DateFormat
import java.util.Date

data class DetailsActions(
    val onBack: () -> Unit,
    val onRetry: () -> Unit,
    val onOpenApp: (String) -> Unit,
    val onOpenSettings: (String) -> Unit,
    val onRootAction: (RootAction, String) -> Unit,
    val onInstall: () -> Unit,
    val onCopy: (String, String) -> Unit,
    val loadIcon: suspend (String, String?, Int) -> Bitmap?,
    val cachedIcon: (String, String?, Int) -> Bitmap?
)

@Composable
fun DetailsScreen(
    state: DetailsState,
    busyOperations: Set<BusyOperation>,
    actions: DetailsActions,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = actions.onBack) {
                Icon(AppIcons.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = if (state.details?.isArchive == true) {
                    "Archive details"
                } else {
                    "Package details"
                },
                style = MaterialTheme.typography.titleLarge
            )
        }

        when {
            state.loading -> EmptyState(
                icon = AppIcons.Apps,
                title = "Loading package details",
                message = "Reading package information from Android.",
                loading = true,
                modifier = Modifier.weight(1f)
            )
            state.details == null -> EmptyState(
                icon = AppIcons.Warning,
                title = "Package unavailable",
                message = state.error ?: "The package could not be read.",
                actionLabel = "Retry",
                onAction = actions.onRetry,
                modifier = Modifier.weight(1f)
            )
            else -> DetailsContent(
                details = state.details,
                busyOperations = busyOperations,
                actions = actions,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DetailsContent(
    details: PackageDetails,
    busyOperations: Set<BusyOperation>,
    actions: DetailsActions,
    modifier: Modifier = Modifier
) {
    val columnScroll = rememberSaveable(
        details.summary.packageName,
        details.archivePath,
        saver = ScrollState.Saver
    ) { ScrollState(0) }
    val listState = rememberSaveable(
        details.summary.packageName,
        details.archivePath,
        saver = LazyListState.Saver
    ) { LazyListState() }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (maxWidth >= 900.dp) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.42f)
                        .fillMaxHeight()
                        .verticalScroll(columnScroll),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    DetailsHero(details, actions)
                    DetailsPrimaryActions(details, busyOperations, actions)
                    PackageInfoCard(details, actions)
                    if (!details.isArchive) {
                        RootActionsCard(details, busyOperations, actions)
                        DangerZoneCard(details, busyOperations, actions)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item { PermissionsHeader(details.permissions.size) }
                    if (details.permissions.isEmpty()) {
                        item { EmptyLine("No permissions requested.") }
                    } else {
                        items(
                            details.permissions,
                            key = { it.name },
                            contentType = { "permission" }
                        ) { permission ->
                            PermissionRow(permission, actions, !details.isArchive)
                        }
                    }
                    item {
                        Spacer(Modifier.height(6.dp))
                        ComponentsHeader(details.components.size)
                    }
                    if (details.components.isEmpty()) {
                        item { EmptyLine("No declared components found.") }
                    } else {
                        items(
                            details.components,
                            key = { "${it.type}-${it.name}" },
                            contentType = { "component" }
                        ) { component ->
                            ComponentRow(component, actions)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item { DetailsHero(details, actions) }
                item { DetailsPrimaryActions(details, busyOperations, actions) }
                item { PackageInfoCard(details, actions) }
                if (!details.isArchive) {
                    item { RootActionsCard(details, busyOperations, actions) }
                }
                item { PermissionsHeader(details.permissions.size) }
                if (details.permissions.isEmpty()) {
                    item { EmptyLine("No permissions requested.") }
                } else {
                    items(
                        details.permissions,
                        key = { it.name },
                        contentType = { "permission" }
                    ) { permission ->
                        PermissionRow(permission, actions, !details.isArchive)
                    }
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    ComponentsHeader(details.components.size)
                }
                if (details.components.isEmpty()) {
                    item { EmptyLine("No declared components found.") }
                } else {
                    items(
                        details.components,
                        key = { "${it.type}-${it.name}" },
                        contentType = { "component" }
                    ) { component ->
                        ComponentRow(component, actions)
                    }
                }
                if (!details.isArchive) {
                    item { DangerZoneCard(details, busyOperations, actions) }
                }
            }
        }
    }
}

@Composable
private fun DetailsHero(
    details: PackageDetails,
    actions: DetailsActions
) {
    val app = details.summary
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(
                    packageName = app.packageName,
                    archivePath = details.archivePath,
                    iconVersion = app.lastUpdateTime,
                    loadIcon = actions.loadIcon,
                    cachedIcon = actions.cachedIcon,
                    size = 72.dp
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable {
                            actions.onCopy("Package name", app.packageName)
                        }
                    )
                }
                IconButton(
                    onClick = { actions.onCopy("Package name", app.packageName) }
                ) {
                    Icon(AppIcons.Copy, contentDescription = "Copy package name")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(
                    text = when {
                        details.isArchive -> "Archive"
                        app.system -> "System"
                        else -> "User"
                    }
                )
                if (!details.isArchive) {
                    StatusPill(
                        text = if (app.enabled) "Enabled" else "Disabled",
                        containerColor = if (app.enabled) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        contentColor = if (app.enabled) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        }
                    )
                }
                StatusPill("v${app.versionName}")
            }
        }
    }
}

@Composable
private fun DetailsPrimaryActions(
    details: PackageDetails,
    busyOperations: Set<BusyOperation>,
    actions: DetailsActions
) {
    val app = details.summary
    if (details.isArchive) {
        Button(
            onClick = actions.onInstall,
            enabled = BusyOperation.INSTALL !in busyOperations,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (BusyOperation.INSTALL in busyOperations) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("Sending install request")
            } else {
                Text("Install APK")
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { actions.onOpenApp(app.packageName) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    AppIcons.Open,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Open")
            }
            FilledTonalButton(
                onClick = { actions.onOpenSettings(app.packageName) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    AppIcons.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Android info")
            }
        }
    }
}

@Composable
private fun PackageInfoCard(
    details: PackageDetails,
    actions: DetailsActions
) {
    val app = details.summary
    val dateFormat = remember {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    }
    SectionCard(title = "Package information") {
        InfoRow("Version", "${app.versionName} (${app.versionCode})")
        if (!details.isArchive) {
            InfoRow("First installed", formatDateTime(app.firstInstallTime, dateFormat))
            InfoRow("Last updated", formatDateTime(app.lastUpdateTime, dateFormat))
        }
        InfoRow("Split APKs", app.splitApks.size.toString())
        if (details.apkSizeBytes > 0) {
            InfoRow(
                if (details.isArchive) "Archive size" else "APK size",
                formatBytes(details.apkSizeBytes)
            )
        }
        if (details.targetSdk > 0) {
            InfoRow("Target SDK", details.targetSdk.toString())
        }
        if (details.minSdk > 0) {
            InfoRow("Minimum SDK", details.minSdk.toString())
        }
        if (details.minSdk > Build.VERSION.SDK_INT) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "This APK needs Android API ${details.minSdk} " +
                        "or newer. This device runs API " +
                        "${Build.VERSION.SDK_INT}, so Android will " +
                        "refuse to install it.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
        InfoRow("Permissions", details.permissions.size.toString())
        InfoRow("Components", details.components.size.toString())
        if (details.isArchive) {
            val relation = UiStateLogic.versionRelation(
                archiveVersionCode = app.versionCode,
                installedVersionCode = details.installedVersionCode
            )
            val installedLabel = details.installedVersionName?.let { name ->
                "$name (${details.installedVersionCode})"
            }
            InfoRow(
                "Installed version",
                installedLabel ?: "Not installed"
            )
            if (relation == VersionRelation.DOWNGRADE) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "This archive is older than the installed " +
                            "version. Android will refuse it as a downgrade " +
                            "unless the installed app is removed first.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else if (relation == VersionRelation.SAME_VERSION) {
                InfoRow("Install result", "Same version as installed")
            } else if (relation == VersionRelation.UPGRADE) {
                InfoRow("Install result", "Upgrade over installed version")
            }
        }
        details.signerSha256?.let { signer ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Signer SHA-256",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onCopy("Signer SHA-256", signer) }
                        .semantics {
                            contentDescription =
                                "Signer SHA-256 $signer. Tap to copy."
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = signer,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            AppIcons.Copy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        val apkPath = details.archivePath ?: app.sourceApk
        if (apkPath != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (details.isArchive) "Archive path" else "Base APK path",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onCopy("APK path", apkPath) }
                        .semantics {
                            contentDescription = "APK path $apkPath. Tap to copy."
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = middleTruncate(apkPath, 72),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            AppIcons.Copy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (app.splitApks.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Split APK paths",
                    style = MaterialTheme.typography.bodyMedium
                )
                app.splitApks.forEach { path ->
                    Text(
                        text = middleTruncate(path, 72),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable {
                            actions.onCopy("Split APK path", path)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RootActionsCard(
    details: PackageDetails,
    busyOperations: Set<BusyOperation>,
    actions: DetailsActions
) {
    val app = details.summary
    val rootBusy = BusyOperation.ROOT in busyOperations
    SectionCard(title = "Root actions") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                AppIcons.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary
            )
            Text(
                text = if (rootBusy) {
                    "Running root command…"
                } else {
                    "These actions require root and ask for confirmation."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    actions.onRootAction(RootAction.FORCE_STOP, app.packageName)
                },
                enabled = !rootBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text("Force stop")
            }
            OutlinedButton(
                onClick = {
                    actions.onRootAction(
                        if (app.enabled) RootAction.DISABLE else RootAction.ENABLE,
                        app.packageName
                    )
                },
                enabled = !rootBusy,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (app.enabled) "Disable" else "Enable")
            }
        }
    }
}

@Composable
private fun DangerZoneCard(
    details: PackageDetails,
    busyOperations: Set<BusyOperation>,
    actions: DetailsActions
) {
    val app = details.summary
    val rootBusy = BusyOperation.ROOT in busyOperations
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Danger zone",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Clearing data or uninstalling for user 0 cannot be undone here.",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        actions.onRootAction(RootAction.CLEAR_DATA, app.packageName)
                    },
                    enabled = !rootBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text("Clear data")
                }
                Button(
                    onClick = {
                        actions.onRootAction(RootAction.UNINSTALL, app.packageName)
                    },
                    enabled = !rootBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Uninstall")
                }
            }
        }
    }
}

@Composable
private fun PermissionsHeader(count: Int) {
    Text(
        text = "Requested permissions · $count",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun ComponentsHeader(count: Int) {
    Text(
        text = "Declared components · $count",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun PermissionRow(
    permission: PermissionRecord,
    actions: DetailsActions,
    showGrantState: Boolean
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { actions.onCopy("Permission", permission.name) },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = permission.name.substringAfterLast('.'),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = permission.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showGrantState) StatusPill(
                    text = if (permission.granted) "Granted" else "Not granted",
                    containerColor = if (permission.granted) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (permission.granted) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (permission.dangerous) {
                    StatusPill(
                        text = "Sensitive",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ComponentRow(
    component: ComponentRecord,
    actions: DetailsActions
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { actions.onCopy("Component", component.name) },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = component.name.substringAfterLast('.'),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = component.name,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(component.type)
                StatusPill(if (component.exported) "Exported" else "Private")
                if (!component.enabled) {
                    StatusPill(
                        text = "Disabled",
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 ->
        "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 ->
        "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatDateTime(timestamp: Long, dateFormat: DateFormat): String =
    if (timestamp > 0) {
        dateFormat.format(Date(timestamp))
    } else {
        "Unknown"
    }

private fun middleTruncate(value: String, maxLength: Int): String {
    if (value.length <= maxLength) return value
    val head = maxLength / 2 - 1
    val tail = maxLength - head - 1
    return value.take(head) + "…" + value.takeLast(tail)
}
