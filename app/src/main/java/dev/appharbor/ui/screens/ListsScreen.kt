package dev.appharbor.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.appharbor.AppUiState
import dev.appharbor.BusyOperation
import dev.appharbor.SavedList
import dev.appharbor.UiStateLogic
import dev.appharbor.ui.components.AppIcons
import dev.appharbor.ui.components.EmptyState
import dev.appharbor.ui.components.ScreenHeader
import dev.appharbor.ui.components.StatusPill

data class ListsActions(
    val onSaveSelection: () -> Unit,
    val onApplyList: (SavedList) -> Unit,
    val onDeleteList: (Int, String) -> Unit,
    val onGoToApps: () -> Unit
)

@Composable
fun ListsScreen(
    state: AppUiState,
    actions: ListsActions,
    modifier: Modifier = Modifier
) {
    val listState = rememberSaveable(saver = LazyListState.Saver) {
        LazyListState()
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = 32.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                ScreenHeader(
                    title = "Lists",
                    subtitle = "Save package groups for quick selection."
                )
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                AppIcons.Bookmark,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.selectedPackages.isEmpty()) {
                                        "No current selection"
                                    } else {
                                        "${state.selectedPackages.size} app(s) selected"
                                    },
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = if (state.selectedPackages.isEmpty()) {
                                        "Select apps in Apps first, then save the group here."
                                    } else {
                                        "Save this selection as a reusable list."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                    }
                                )
                            }
                        }
                        Button(
                            onClick = actions.onSaveSelection,
                            enabled = state.selectedPackages.isNotEmpty() &&
                                BusyOperation.SAVE_LIST !in state.busyOperations,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save current selection")
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    text = "Saved lists",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (state.savedLists.isEmpty()) {
            item {
                EmptyState(
                    icon = AppIcons.Lists,
                    title = "No saved lists",
                    message = "Select apps and save them as a group for quick access.",
                    actionLabel = "Go to Apps",
                    onAction = actions.onGoToApps
                )
            }
        } else {
            itemsIndexed(
                items = state.savedLists,
                key = { index, list -> "$index-${list.name}" }
            ) { index, list ->
                SavedListCard(
                    list = list,
                    state = state,
                    onApply = { actions.onApplyList(list) },
                    onDelete = { actions.onDeleteList(index, list.name) }
                )
            }
        }
    }
}

@Composable
private fun SavedListCard(
    list: SavedList,
    state: AppUiState,
    onApply: () -> Unit,
    onDelete: () -> Unit
) {
    val sanitation = remember(list, state.installedPackages, state.hasLoaded) {
        if (state.hasLoaded) {
            UiStateLogic.sanitizeSavedList(
                list.packages,
                state.installedPackages.packages
            )
        } else {
            null
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = list.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill("${list.packages.size} packages")
                if (sanitation != null) {
                    StatusPill("${sanitation.keptPackages.size} installed")
                    if (sanitation.missingCount > 0) {
                        StatusPill(
                            text = "${sanitation.missingCount} missing",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onApply,
                    enabled = sanitation == null || sanitation.keptPackages.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Select")
                }
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        AppIcons.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Delete")
                }
            }
        }
    }
}
