package dev.appharbor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.appharbor.AppDialog
import dev.appharbor.AppHarborViewModel
import dev.appharbor.AppRoute
import dev.appharbor.AppTab
import dev.appharbor.AppUiState
import dev.appharbor.BusyOperation
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.screens.AppsActions
import dev.appharbor.ui.screens.AppsScreen
import dev.appharbor.ui.screens.DetailsActions
import dev.appharbor.ui.screens.DetailsScreen
import dev.appharbor.ui.screens.ListsActions
import dev.appharbor.ui.screens.ListsScreen
import dev.appharbor.ui.screens.SettingsScreen
import dev.appharbor.ui.screens.ToolsActions
import dev.appharbor.ui.screens.ToolsScreen

private data class NavigationDestination(
    val tab: AppTab,
    val label: String,
    val icon: ImageVector
)

private val destinations = listOf(
    NavigationDestination(AppTab.APPS, "Apps", AppIcons.Apps),
    NavigationDestination(AppTab.TOOLS, "Tools", AppIcons.Tools),
    NavigationDestination(AppTab.LISTS, "Lists", AppIcons.Lists),
    NavigationDestination(AppTab.SETTINGS, "Settings", AppIcons.Settings)
)

@Composable
fun AppHarborApp(
    state: AppUiState,
    viewModel: AppHarborViewModel,
    snackbarHostState: SnackbarHostState,
    onCopy: (String, String) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 720.dp
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (state.route == AppRoute.Main && state.tab == AppTab.APPS) {
                    val importing = BusyOperation.IMPORT in state.busyOperations
                    ExtendedFloatingActionButton(
                        onClick = if (state.importProgress != null) {
                            viewModel::cancelImport
                        } else {
                            viewModel::requestImport
                        },
                        icon = {
                            if (importing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(AppIcons.Add, contentDescription = null)
                            }
                        },
                        text = {
                            Text(
                                when {
                                    state.importProgress != null ->
                                        "Cancel import " +
                                            "${((state.importProgress ?: 0f) * 100).toInt()}%"
                                    importing -> "Reading APK"
                                    else -> "Import APK"
                                }
                            )
                        }
                    )
                }
            },
            bottomBar = {
                if (!useRail && state.route == AppRoute.Main) {
                    NavigationBar {
                        destinations.forEach { destination ->
                            NavigationBarItem(
                                selected = state.tab == destination.tab,
                                onClick = { viewModel.selectTab(destination.tab) },
                                icon = {
                                    DestinationIcon(destination, state)
                                },
                                label = { Text(destination.label) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                color = MaterialTheme.colorScheme.background
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useRail && state.route == AppRoute.Main) {
                        NavigationRail {
                            Spacer(Modifier.height(12.dp))
                            destinations.forEach { destination ->
                                NavigationRailItem(
                                    selected = state.tab == destination.tab,
                                    onClick = { viewModel.selectTab(destination.tab) },
                                    icon = { DestinationIcon(destination, state) },
                                    label = { Text(destination.label) }
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        AppContent(state, viewModel, onCopy)
                    }
                }
            }
        }
    }

    AppDialogHost(
        dialog = state.dialog,
        sortByRecent = state.settings.sortByRecent,
        selectedCount = state.selectedPackages.size,
        busyOperations = state.busyOperations,
        actions = DialogActions(
            onDismiss = viewModel::dismissDialog,
            onSortSelected = viewModel::setSortByRecent,
            onSaveList = viewModel::saveSelectionAsList,
            onDeleteList = viewModel::deleteList,
            onApplyList = { dialog, addToCurrent ->
                viewModel.applyList(
                    dialog.list,
                    dialog.keptPackages,
                    dialog.missingCount,
                    addToCurrent
                )
            },
            onConfirmRoot = viewModel::confirmRootAction,
            onBatchRootAction = { action ->
                viewModel.requestRootAction(action, state.selectedPackages)
            },
            onBatchExport = viewModel::requestExport,
            onBatchSaveList = {
                viewModel.showDialog(AppDialog.SaveList)
            }
        )
    )
}

@Composable
private fun DestinationIcon(
    destination: NavigationDestination,
    state: AppUiState
) {
    val badgeCount = when (destination.tab) {
        AppTab.APPS -> state.selectedPackages.size
        AppTab.LISTS -> state.savedLists.size
        else -> 0
    }
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge { Text(badgeCount.toString()) }
            }
        ) {
            Icon(destination.icon, contentDescription = destination.label)
        }
    } else {
        Icon(destination.icon, contentDescription = destination.label)
    }
}

@Composable
private fun AppContent(
    state: AppUiState,
    viewModel: AppHarborViewModel,
    onCopy: (String, String) -> Unit
) {
    if (state.route != AppRoute.Main) {
        DetailsScreen(
            state = state.detailsState,
            busyOperations = state.busyOperations,
            actions = DetailsActions(
                onBack = viewModel::closeDetails,
                onRetry = viewModel::retryDetails,
                onOpenApp = viewModel::openApp,
                onOpenSettings = viewModel::openAppSettings,
                onRootAction = { action, packageName ->
                    viewModel.requestRootAction(
                        action = action,
                        packages = listOf(packageName),
                        closeDetailsAfterSuccess =
                            action == dev.appharbor.RootAction.UNINSTALL
                    )
                },
                onInstall = viewModel::installArchive,
                onCopy = onCopy,
                loadIcon = viewModel::loadIcon,
                cachedIcon = viewModel::cachedIcon
            )
        )
        return
    }

    when (state.tab) {
        AppTab.APPS -> AppsScreen(
            state = state,
            actions = AppsActions(
                onQueryChange = viewModel::setQuery,
                onFilterChange = viewModel::setFilter,
                onSortClick = { viewModel.showDialog(AppDialog.Sort) },
                onRefresh = { viewModel.refreshInventory(force = true) },
                onResetFilters = viewModel::resetFilters,
                onOpenApp = viewModel::openDetails,
                onToggleSelection = viewModel::toggleSelection,
                onEnterSelectionMode = viewModel::enterSelectionMode,
                onClearSelection = viewModel::clearSelection,
                onSaveSelection = { viewModel.showDialog(AppDialog.SaveList) },
                onExportSelection = viewModel::requestExport,
                onCancelExport = viewModel::cancelExport,
                onBatchActions = {
                    viewModel.showDialog(AppDialog.BatchActions)
                },
                loadIcon = viewModel::loadIcon,
                cachedIcon = viewModel::cachedIcon
            )
        )
        AppTab.TOOLS -> ToolsScreen(
            state = state,
            actions = ToolsActions(
                onInspectApk = viewModel::requestImport,
                onExportSelection = viewModel::requestExport,
                onRefresh = { viewModel.refreshInventory(force = true) },
                onCancelImport = viewModel::cancelImport,
                onCancelExport = viewModel::cancelExport,
                onOpenAppsFilter = viewModel::openAppsFilter
            )
        )
        AppTab.LISTS -> ListsScreen(
            state = state,
            actions = ListsActions(
                onSaveSelection = { viewModel.showDialog(AppDialog.SaveList) },
                onApplyList = viewModel::requestApplyList,
                onDeleteList = { index, name ->
                    viewModel.showDialog(AppDialog.DeleteList(index, name))
                },
                onGoToApps = { viewModel.selectTab(AppTab.APPS) }
            )
        )
        AppTab.SETTINGS -> SettingsScreen(
            settings = state.settings,
            onSettingsChange = { settings ->
                viewModel.updateSettings { settings }
            }
        )
    }
}
