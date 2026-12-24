package dev.appharbor.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.appharbor.AppSummary
import dev.appharbor.AppUiState
import dev.appharbor.UiEmptyReason
import dev.appharbor.UiFilter
import dev.appharbor.UiStateLogic
import dev.appharbor.ui.components.AppIcon
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.components.EmptyState
import dev.appharbor.ui.components.ScreenHeader
import dev.appharbor.ui.components.StatusPill
import java.text.DateFormat
import java.util.Date

data class AppsActions(
    val onQueryChange: (String) -> Unit,
    val onFilterChange: (UiFilter) -> Unit,
    val onSortClick: () -> Unit,
    val onRefresh: () -> Unit,
    val onResetFilters: () -> Unit,
    val onOpenApp: (String) -> Unit,
    val onToggleSelection: (String) -> Unit,
    val onEnterSelectionMode: () -> Unit,
    val onClearSelection: () -> Unit,
    val onSaveSelection: () -> Unit,
    val onExportSelection: () -> Unit,
    val onCancelExport: () -> Unit,
    val onBatchActions: () -> Unit,
    val loadIcon: suspend (String, String?, Int) -> Bitmap?,
    val cachedIcon: (String, String?, Int) -> Bitmap?
)

@Composable
fun AppsScreen(
    state: AppUiState,
    actions: AppsActions,
    modifier: Modifier = Modifier
) {
    val shown = state.shownApps
    val counts = state.counts
    val emptyReason = UiStateLogic.resolveEmptyReason(
        isLoading = state.refreshing,
        hasInventoryError = state.inventoryError != null,
        totalCount = counts.total,
        shownCount = counts.shown,
        query = state.query,
        filterActive = UiStateLogic.isFilterActive(
            state.filter,
            state.settings.includeSystem,
            state.settings.includeDisabled
        )
    )
    // Saveable so scroll position survives tab switches, returning from
    // package details, and process recreation.
    val gridState = rememberSaveable(saver = LazyGridState.Saver) {
        LazyGridState()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columns = when {
            maxWidth >= 1000.dp -> 3
            maxWidth >= 640.dp -> 2
            else -> 1
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 104.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    ScreenHeader(
                        title = "Apps",
                        subtitle = if (state.hasLoaded) {
                            "${state.apps.size} packages · ${state.totalSystem} system · " +
                                "${state.totalUser} user"
                        } else {
                            "Reading the installed package list from Android."
                        }
                    )
                    if (state.refreshing) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(16.dp))
                    SearchField(state.query, actions.onQueryChange)
                    Spacer(Modifier.height(12.dp))
                    FilterControls(state, actions)
                    Spacer(Modifier.height(10.dp))
                    ResultLine(state, counts.shown, counts.total, actions.onSortClick)
                    if (state.inventoryError != null && shown.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(AppIcons.Warning, contentDescription = null)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Refresh failed: ${state.inventoryError}. " +
                                        "Showing the previous list.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = actions.onRefresh) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    if (state.selectionMode || state.selectedPackages.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        SelectionBar(state, shown, actions)
                    }
                }
            }

            if (emptyReason != UiEmptyReason.NONE) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    AppsEmptyState(emptyReason, state, actions)
                }
            } else {
                items(shown, key = { it.packageName }) { app ->
                    AppRow(
                        app = app,
                        selected = app.packageName in state.selectedPackages,
                        selectionMode = state.selectionMode,
                        showUpdatedDate = state.settings.sortByRecent,
                        loadIcon = actions.loadIcon,
                        cachedIcon = actions.cachedIcon,
                        onClick = {
                            if (state.selectionMode) {
                                actions.onToggleSelection(app.packageName)
                            } else {
                                actions.onOpenApp(app.packageName)
                            }
                        },
                        onLongClick = { actions.onToggleSelection(app.packageName) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Search apps by name or package" },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text("Search apps or packages") },
        leadingIcon = {
            Icon(AppIcons.Search, contentDescription = null)
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(AppIcons.Close, contentDescription = "Clear search")
                }
            }
        } else {
            null
        }
    )
}

@Composable
private fun FilterControls(
    state: AppUiState,
    actions: AppsActions
) {
    val options = listOf(
        UiFilter.ALL to "All ${state.apps.size}",
        UiFilter.USER to "User ${state.totalUser}",
        UiFilter.SYSTEM to "System ${state.totalSystem}"
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ButtonGroup(
            overflowIndicator = { menuState ->
                ButtonGroupDefaults.OverflowIndicator(menuState = menuState)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            options.forEachIndexed { index, (filter, label) ->
                customItem(
                    buttonGroupContent = {
                        ToggleButton(
                            checked = state.filter == filter,
                            onCheckedChange = { actions.onFilterChange(filter) },
                            shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                options.lastIndex ->
                                    ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .semantics {
                                    role = Role.RadioButton
                                    selected = state.filter == filter
                                    contentDescription = "$label filter"
                                }
                        ) {
                            Text(label, maxLines = 1)
                        }
                    },
                    menuContent = {
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { actions.onFilterChange(filter) }
                        )
                    }
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = state.filter == UiFilter.DISABLED,
                onClick = {
                    actions.onFilterChange(
                        if (state.filter == UiFilter.DISABLED) {
                            UiFilter.ALL
                        } else {
                            UiFilter.DISABLED
                        }
                    )
                },
                label = { Text("Disabled ${state.totalDisabled}") },
                leadingIcon = if (state.filter == UiFilter.DISABLED) {
                    {
                        Icon(
                            AppIcons.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    null
                }
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = actions.onEnterSelectionMode) {
                Text("Select")
            }
        }
    }
}

@Composable
private fun ResultLine(
    state: AppUiState,
    shown: Int,
    total: Int,
    onSortClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = buildString {
                if (!state.hasLoaded && state.refreshing) {
                    append("Loading apps…")
                } else {
                    append("Showing $shown of $total")
                    if (state.filter != UiFilter.ALL) {
                        append(" · ${state.filter.name.lowercase().replaceFirstChar {
                            it.uppercase()
                        }}")
                    }
                    if (state.query.isNotBlank()) {
                        append(" · \"${state.query.trim()}\"")
                    }
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        TextButton(
            onClick = onSortClick,
            modifier = Modifier.semantics {
                contentDescription = "Sort apps, currently by " +
                    if (state.settings.sortByRecent) "recently updated" else "name"
            }
        ) {
            Icon(
                AppIcons.Sort,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(if (state.settings.sortByRecent) "Recent" else "Name")
        }
    }
}

@Composable
private fun SelectionBar(
    state: AppUiState,
    shown: List<AppSummary>,
    actions: AppsActions
) {
    val inView = shown.count { it.packageName in state.selectedPackages }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.selectedPackages.isEmpty()) {
                            "Selection mode"
                        } else {
                            "${state.selectedPackages.size} selected"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = when {
                            state.selectedPackages.isEmpty() -> "Tap apps to select them."
                            inView != state.selectedPackages.size ->
                                "$inView in current view"
                            else -> "Save, export, or run batch actions."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                IconButton(onClick = actions.onClearSelection) {
                    Icon(AppIcons.Close, contentDescription = "Clear selection")
                }
            }
            state.exportProgress?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = actions.onCancelExport) {
                    Text("Cancel export ${(progress * 100).toInt()}%")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onSaveSelection,
                    enabled = state.selectedPackages.isNotEmpty() && !state.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        AppIcons.Bookmark,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Save list")
                }
                Button(
                    onClick = actions.onExportSelection,
                    enabled = state.selectedPackages.isNotEmpty() && !state.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        AppIcons.Export,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Export")
                }
                Button(
                    onClick = actions.onBatchActions,
                    enabled = state.selectedPackages.isNotEmpty() && !state.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Actions")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppRow(
    app: AppSummary,
    selected: Boolean,
    selectionMode: Boolean,
    showUpdatedDate: Boolean,
    loadIcon: suspend (String, String?, Int) -> Bitmap?,
    cachedIcon: (String, String?, Int) -> Bitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .semantics {
                contentDescription = buildString {
                    append(app.label)
                    append(", ")
                    append(app.packageName)
                    append(if (app.system) ", system app" else ", user app")
                    if (!app.enabled) append(", disabled")
                    if (selected) append(", selected")
                }
                this.selected = selected
            },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIcon(
                packageName = app.packageName,
                loadIcon = loadIcon,
                cachedIcon = cachedIcon,
                size = 52.dp
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(if (app.system) "System" else "User")
                    if (!app.enabled) {
                        StatusPill(
                            text = "Disabled",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    val dateFormat = remember {
                        DateFormat.getDateInstance(DateFormat.MEDIUM)
                    }
                    Text(
                        text = if (showUpdatedDate && app.lastUpdateTime > 0) {
                            dateFormat.format(Date(app.lastUpdateTime))
                        } else {
                            "v${app.versionName}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.semantics {
                        contentDescription = "Select ${app.label}"
                    }
                )
            } else {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppsEmptyState(
    reason: UiEmptyReason,
    state: AppUiState,
    actions: AppsActions
) {
    when (reason) {
        UiEmptyReason.LOADING -> EmptyState(
            icon = AppIcons.Apps,
            title = "Loading apps",
            message = "Reading the installed package list from Android.",
            loading = true
        )
        UiEmptyReason.INVENTORY_ERROR -> EmptyState(
            icon = AppIcons.Warning,
            title = "Could not load apps",
            message = state.inventoryError ?: "Android did not return the package list.",
            actionLabel = "Retry",
            onAction = actions.onRefresh
        )
        UiEmptyReason.INVENTORY_EMPTY -> EmptyState(
            icon = AppIcons.Apps,
            title = "No apps found",
            message = "Android returned an empty package list.",
            actionLabel = "Refresh",
            onAction = actions.onRefresh
        )
        UiEmptyReason.SEARCH_EMPTY -> EmptyState(
            icon = AppIcons.Search,
            title = "No matches for \"${state.query.trim()}\"",
            message = "No app or package name matches this search with the current filter.",
            actionLabel = "Clear search",
            onAction = { actions.onQueryChange("") }
        )
        UiEmptyReason.FILTER_EMPTY -> EmptyState(
            icon = AppIcons.Apps,
            title = "Nothing matches this filter",
            message = "The current filter or Settings choices hide every installed app.",
            actionLabel = "Reset filters",
            onAction = actions.onResetFilters
        )
        UiEmptyReason.NONE -> Unit
    }
}
