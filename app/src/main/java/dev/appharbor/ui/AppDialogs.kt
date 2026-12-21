package dev.appharbor.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.appharbor.AppDialog
import dev.appharbor.BusyOperation
import dev.appharbor.RootAction
import dev.appharbor.ui.components.AppIcons

data class DialogActions(
    val onDismiss: () -> Unit,
    val onSortSelected: (Boolean) -> Unit,
    val onSaveList: (String) -> Unit,
    val onDeleteList: (Int) -> Unit,
    val onApplyList: (AppDialog.ApplyList, Boolean) -> Unit,
    val onConfirmRoot: (AppDialog.ConfirmRoot) -> Unit,
    val onBatchRootAction: (RootAction) -> Unit,
    val onBatchExport: () -> Unit,
    val onBatchSaveList: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDialogHost(
    dialog: AppDialog?,
    sortByRecent: Boolean,
    selectedCount: Int,
    busyOperations: Set<BusyOperation>,
    actions: DialogActions
) {
    when (dialog) {
        null -> Unit
        AppDialog.Sort -> ModalBottomSheet(onDismissRequest = actions.onDismiss) {
            Column(
                modifier = Modifier.padding(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Sort apps",
                    style = MaterialTheme.typography.titleLarge
                )
                SortOption(
                    title = "Name",
                    subtitle = "Alphabetical by app label.",
                    selected = !sortByRecent,
                    onClick = { actions.onSortSelected(false) }
                )
                SortOption(
                    title = "Recently updated",
                    subtitle = "Newest package update first.",
                    selected = sortByRecent,
                    onClick = { actions.onSortSelected(true) }
                )
            }
        }
        AppDialog.BatchActions -> ModalBottomSheet(
            onDismissRequest = actions.onDismiss
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "$selectedCount selected",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "Choose an action for the current selection.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                BatchActionRow(
                    icon = AppIcons.Bookmark,
                    title = "Save as list",
                    subtitle = "Keep this selection for quick access.",
                    onClick = actions.onBatchSaveList
                )
                BatchActionRow(
                    icon = AppIcons.Export,
                    title = "Export APK files",
                    subtitle = "Create a ZIP from readable base and split APKs.",
                    onClick = actions.onBatchExport
                )
                BatchActionRow(
                    icon = AppIcons.Shield,
                    title = "Disable packages · root",
                    subtitle = "Disable the selected packages for user 0.",
                    onClick = { actions.onBatchRootAction(RootAction.DISABLE) }
                )
                BatchActionRow(
                    icon = AppIcons.Check,
                    title = "Enable packages · root",
                    subtitle = "Enable the selected packages.",
                    onClick = { actions.onBatchRootAction(RootAction.ENABLE) }
                )
                BatchActionRow(
                    icon = AppIcons.Close,
                    title = "Force stop apps · root",
                    subtitle = "Stop the selected apps immediately.",
                    onClick = { actions.onBatchRootAction(RootAction.FORCE_STOP) }
                )
                BatchActionRow(
                    icon = AppIcons.Delete,
                    title = "Clear app data · root",
                    subtitle = "Delete app data for the selected packages.",
                    destructive = true,
                    onClick = { actions.onBatchRootAction(RootAction.CLEAR_DATA) }
                )
                BatchActionRow(
                    icon = AppIcons.Delete,
                    title = "Uninstall for user 0 · root",
                    subtitle = "Remove the selected packages for the current user.",
                    destructive = true,
                    onClick = { actions.onBatchRootAction(RootAction.UNINSTALL) }
                )
            }
        }
        AppDialog.SaveList -> SaveListDialog(
            busy = BusyOperation.SAVE_LIST in busyOperations,
            onDismiss = actions.onDismiss,
            onSave = actions.onSaveList
        )
        is AppDialog.DeleteList -> AlertDialog(
            onDismissRequest = actions.onDismiss,
            title = { Text("Delete saved list?") },
            text = {
                Text(
                    "\"${dialog.name}\" will be removed. Installed apps are not changed."
                )
            },
            confirmButton = {
                Button(
                    onClick = { actions.onDeleteList(dialog.index) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismiss) { Text("Cancel") }
            }
        )
        is AppDialog.ApplyList -> AlertDialog(
            onDismissRequest = actions.onDismiss,
            title = { Text("Select \"${dialog.list.name}\"?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "You already have apps selected. Replace that selection or " +
                            "add ${dialog.keptPackages.size} installed package(s) from this list."
                    )
                    if (dialog.missingCount > 0) {
                        Text(
                            "${dialog.missingCount} package(s) in the list are not " +
                                "installed and will be skipped.",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { actions.onApplyList(dialog, false) }) {
                    Text("Replace")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = actions.onDismiss) { Text("Cancel") }
                    TextButton(onClick = { actions.onApplyList(dialog, true) }) {
                        Text("Add")
                    }
                }
            }
        )
        is AppDialog.ConfirmRoot -> RootConfirmationDialog(
            dialog = dialog,
            busy = BusyOperation.ROOT in busyOperations,
            onDismiss = actions.onDismiss,
            onConfirm = { actions.onConfirmRoot(dialog) }
        )
        is AppDialog.Message -> AlertDialog(
            onDismissRequest = actions.onDismiss,
            title = { Text(dialog.title) },
            text = {
                Text(
                    text = dialog.message,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(onClick = actions.onDismiss) { Text("Done") }
            }
        )
    }
}

@Composable
private fun SortOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick
            )
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BatchActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (destructive) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (destructive) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$title. $subtitle" }
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(AppIcons.ChevronRight, contentDescription = null)
        }
    }
}

@Composable
private fun SaveListDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save selection") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Name this package group.")
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("List name") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name) },
                enabled = !busy
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Saving")
                } else {
                    Text("Save")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun RootConfirmationDialog(
    dialog: AppDialog.ConfirmRoot,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                AppIcons.Shield,
                contentDescription = null,
                tint = if (dialog.action.destructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.tertiary
                }
            )
        },
        title = { Text(dialog.action.title + "?") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(rootActionDescription(dialog.action, dialog.packages.size))
                if (dialog.excludedPackages.isNotEmpty()) {
                    Text(
                        text = "Excluded critical package(s): " +
                            dialog.excludedPackages.joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Every target package stays inspectable before the
                    // action is confirmed, however long the list is.
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        items(dialog.packages) { packageName ->
                            Text(
                                text = packageName,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !busy,
                colors = if (dialog.action.destructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Running")
                } else {
                    Text("Run with root")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text("Cancel")
            }
        }
    )
}

private fun rootActionDescription(action: RootAction, count: Int): String =
    when (action) {
        RootAction.DISABLE ->
            "Disable $count package(s) for user 0 with root. Disabled apps may stop " +
                "working until they are enabled again."
        RootAction.ENABLE ->
            "Enable $count package(s) with root."
        RootAction.FORCE_STOP ->
            "Force stop $count app(s) with root. Unsaved work in those apps may be lost."
        RootAction.CLEAR_DATA ->
            "Clear all app data for $count package(s) with root. This cannot be undone."
        RootAction.UNINSTALL ->
            "Uninstall $count package(s) for user 0 with root. System packages may " +
                "remain on the device but will be removed for this user."
    }
