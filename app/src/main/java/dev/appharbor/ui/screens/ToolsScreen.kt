package dev.appharbor.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.appharbor.AppUiState
import dev.appharbor.BusyOperation
import dev.appharbor.UiFilter
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.components.ScreenHeader

data class ToolsActions(
    val onInspectApk: () -> Unit,
    val onExportSelection: () -> Unit,
    val onRefresh: () -> Unit,
    val onCancelImport: () -> Unit,
    val onCancelExport: () -> Unit,
    val onOpenAppsFilter: (UiFilter) -> Unit
)

@Composable
fun ToolsScreen(
    state: AppUiState,
    actions: ToolsActions,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ScreenHeader(
            title = "Tools",
            subtitle = "Inspect packages and move APK files."
        )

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
                Icon(
                    AppIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    text = "Inspect or install APK",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = if (BusyOperation.IMPORT in state.busyOperations) {
                        state.importProgress?.let { progress ->
                            "Reading the selected APK… ${(progress * 100).toInt()}%"
                        } ?: "Reading the selected APK…"
                    } else {
                        "Choose an APK file to review its package details before installing."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                state.importProgress?.let { progress ->
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = actions.onInspectApk,
                    enabled = BusyOperation.IMPORT !in state.busyOperations
                ) {
                    if (BusyOperation.IMPORT in state.busyOperations) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Reading APK")
                    } else {
                        Icon(
                            AppIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Choose APK")
                    }
                }
                if (state.importProgress != null) {
                    Button(onClick = actions.onCancelImport) {
                        Text("Cancel")
                    }
                }
                }
            }
        }

        ToolRow(
            icon = AppIcons.Export,
            title = "Export installed apps",
            subtitle = when {
                BusyOperation.EXPORT in state.busyOperations ->
                    state.exportProgress?.let { progress ->
                        "Saving the APK archive… ${(progress * 100).toInt()}%"
                    } ?: "Preparing the APK archive…"
                state.selectedPackages.isEmpty() ->
                    "Select apps in Apps first, then export their APK files."
                else ->
                    "Create a ZIP containing ${state.selectedPackages.size} selected package(s)."
            },
            enabled = state.selectedPackages.isNotEmpty() &&
                BusyOperation.EXPORT !in state.busyOperations,
            busy = BusyOperation.EXPORT in state.busyOperations,
            onClick = actions.onExportSelection
        )
        state.exportProgress?.let { progress ->
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = actions.onCancelExport) {
                Text("Cancel export")
            }
        }
        ToolRow(
            icon = AppIcons.Refresh,
            title = "Refresh app inventory",
            subtitle = if (state.refreshing) {
                "Refreshing the package list…"
            } else {
                "Read the current package list from Android."
            },
            enabled = !state.refreshing,
            busy = state.refreshing,
            onClick = actions.onRefresh
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "App inventory",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            InventoryTile(
                label = "Total",
                value = state.apps.size,
                modifier = Modifier.weight(1f),
                onClick = { actions.onOpenAppsFilter(UiFilter.ALL) }
            )
            InventoryTile(
                label = "System",
                value = state.totalSystem,
                modifier = Modifier.weight(1f),
                onClick = { actions.onOpenAppsFilter(UiFilter.SYSTEM) }
            )
            InventoryTile(
                label = "User",
                value = state.totalUser,
                modifier = Modifier.weight(1f),
                onClick = { actions.onOpenAppsFilter(UiFilter.USER) }
            )
        }
        if (state.totalDisabled > 0) {
            ToolRow(
                icon = AppIcons.Warning,
                title = "Disabled packages",
                subtitle = "${state.totalDisabled} package(s) are currently disabled.",
                enabled = true,
                busy = false,
                onClick = { actions.onOpenAppsFilter(UiFilter.DISABLED) }
            )
        }
    }
}

@Composable
private fun ToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = "$title. $subtitle" +
                    if (enabled) "" else " Currently unavailable."
            },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(icon, contentDescription = null)
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(3.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun InventoryTile(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$label apps, $value" },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
