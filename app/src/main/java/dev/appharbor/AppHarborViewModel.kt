package dev.appharbor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppTab { APPS, TOOLS, LISTS, SETTINGS }

sealed interface AppRoute {
    data object Main : AppRoute
    data class PackageDetails(val packageName: String) : AppRoute
    data class ArchiveDetails(val path: String) : AppRoute
}

enum class BusyOperation { IMPORT, EXPORT, ROOT, SAVE_LIST, INSTALL }

sealed interface AppDialog {
    data object Sort : AppDialog
    data object SaveList : AppDialog
    data object BatchActions : AppDialog
    data class DeleteList(val index: Int, val name: String) : AppDialog
    data class ApplyList(
        val list: SavedList,
        val keptPackages: List<String>,
        val missingCount: Int
    ) : AppDialog

    data class ConfirmRoot(
        val action: RootAction,
        val packages: List<String>,
        val closeDetailsAfterSuccess: Boolean = false
    ) : AppDialog

    data class Message(val title: String, val message: String) : AppDialog
}

sealed interface AppEffect {
    data class Message(val message: String) : AppEffect
    data class OpenApp(val packageName: String) : AppEffect
    data class OpenAppSettings(val packageName: String) : AppEffect
    data object OpenUsageAccess : AppEffect
    data object PickApk : AppEffect
    data object CreateExport : AppEffect
}

data class DetailsState(
    val loading: Boolean = false,
    val details: PackageDetails? = null,
    val error: String? = null
)

data class AppUiState(
    val settings: AppSettings = AppSettings(),
    val tab: AppTab = AppTab.APPS,
    val route: AppRoute = AppRoute.Main,
    val apps: List<AppSummary> = emptyList(),
    val hasLoaded: Boolean = false,
    val refreshing: Boolean = false,
    val inventoryError: String? = null,
    val query: String = "",
    val filter: UiFilter = UiFilter.ALL,
    val selectionMode: Boolean = false,
    val selectedPackages: Set<String> = emptySet(),
    val savedLists: List<SavedList> = emptyList(),
    val detailsState: DetailsState = DetailsState(),
    val busyOperations: Set<BusyOperation> = emptySet(),
    val dialog: AppDialog? = null
) {
    val shownApps: List<AppSummary>
        get() = UiStateLogic.filterAndSort(
            items = apps,
            query = query,
            filter = filter,
            includeSystem = settings.includeSystem,
            includeDisabled = settings.includeDisabled,
            sort = if (settings.sortByRecent) UiSort.RECENT else UiSort.NAME,
            label = { it.label },
            packageName = { it.packageName },
            system = { it.system },
            enabled = { it.enabled },
            lastUpdateTime = { it.lastUpdateTime }
        )

    val counts: UiCounts
        get() {
            val shown = shownApps
            return UiStateLogic.counts(
                total = apps.size,
                shownSystem = shown.count { it.system },
                shownCount = shown.size
            )
        }

    val totalSystem: Int get() = apps.count { it.system }
    val totalUser: Int get() = apps.size - totalSystem
    val totalDisabled: Int get() = apps.count { !it.enabled }
    val isBusy: Boolean get() = busyOperations.isNotEmpty()
}

class AppHarborViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AppRepository(application)
    private val preferences = PreferencesStore(application)
    private val archiveManager = ArchiveManager(application)

    private val _state = MutableStateFlow(
        AppUiState(
            settings = preferences.settings(),
            savedLists = preferences.savedLists()
        )
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _effects = Channel<AppEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private var refreshJob: Job? = null
    private var pendingRefresh = false
    private var detailsJob: Job? = null
    private var pendingExport: ExportResult? = null

    init {
        refreshInventory()
    }

    fun restore(
        tab: AppTab,
        filter: UiFilter,
        query: String,
        selectionMode: Boolean,
        selectedPackages: Collection<String>,
        route: AppRoute
    ) {
        _state.update {
            it.copy(
                tab = tab,
                filter = filter,
                query = query,
                selectionMode = selectionMode || selectedPackages.isNotEmpty(),
                selectedPackages = selectedPackages.toCollection(LinkedHashSet()),
                route = route
            )
        }
        when (route) {
            AppRoute.Main -> Unit
            is AppRoute.PackageDetails -> loadDetails(route)
            is AppRoute.ArchiveDetails -> loadDetails(route)
        }
    }

    fun selectTab(tab: AppTab) {
        _state.update { it.copy(tab = tab, route = AppRoute.Main) }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun setFilter(filter: UiFilter) {
        _state.update { it.copy(filter = filter) }
    }

    fun resetFilters() {
        updateSettings {
            it.copy(includeSystem = true, includeDisabled = true)
        }
        _state.update { it.copy(filter = UiFilter.ALL) }
    }

    fun setSortByRecent(sortByRecent: Boolean) {
        updateSettings { it.copy(sortByRecent = sortByRecent) }
        dismissDialog()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_state.value.settings)
        preferences.saveSettings(updated)
        _state.update { it.copy(settings = updated) }
    }

    fun enterSelectionMode() {
        _state.update { it.copy(selectionMode = true) }
    }

    fun toggleSelection(packageName: String) {
        _state.update {
            it.copy(
                selectionMode = true,
                selectedPackages = UiStateLogic.toggleSelection(
                    it.selectedPackages,
                    packageName
                )
            )
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectionMode = false, selectedPackages = emptySet()) }
    }

    fun openDetails(packageName: String) {
        val route = AppRoute.PackageDetails(packageName)
        _state.update { it.copy(route = route) }
        loadDetails(route)
    }

    fun closeDetails() {
        val route = _state.value.route
        if (route is AppRoute.ArchiveDetails) {
            viewModelScope.launch(Dispatchers.IO) { File(route.path).delete() }
        }
        detailsJob?.cancel()
        _state.update {
            it.copy(route = AppRoute.Main, detailsState = DetailsState())
        }
    }

    fun retryDetails() {
        when (val route = _state.value.route) {
            AppRoute.Main -> Unit
            is AppRoute.PackageDetails -> loadDetails(route)
            is AppRoute.ArchiveDetails -> loadDetails(route)
        }
    }

    fun refreshInventory(coalesceOnly: Boolean = false) {
        if (refreshJob?.isActive == true) {
            if (!coalesceOnly) pendingRefresh = true
            return
        }
        _state.update { it.copy(refreshing = true) }
        refreshJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { repository.installedApps() }
            }
            var removedSelection = 0
            _state.update { current ->
                result.fold(
                    onSuccess = { loaded ->
                        val available = loaded.mapTo(HashSet()) { it.packageName }
                        val kept = UiStateLogic.sanitizeSelection(
                            current.selectedPackages,
                            available
                        )
                        removedSelection = current.selectedPackages.size - kept.size
                        current.copy(
                            apps = loaded,
                            hasLoaded = true,
                            refreshing = false,
                            inventoryError = null,
                            selectedPackages = kept,
                            selectionMode = current.selectionMode && kept.isNotEmpty()
                        )
                    },
                    onFailure = { error ->
                        current.copy(
                            refreshing = false,
                            inventoryError = error.message
                                ?: "Android did not return the package list."
                        )
                    }
                )
            }
            if (removedSelection > 0) {
                message(
                    "$removedSelection selected app(s) are no longer installed " +
                        "and were removed from the selection."
                )
            }
            if (pendingRefresh) {
                pendingRefresh = false
                refreshInventory()
            }
        }
    }

    fun showDialog(dialog: AppDialog) {
        _state.update { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        _state.update { it.copy(dialog = null) }
    }

    fun requestImport() {
        if (!beginOperation(BusyOperation.IMPORT)) return
        viewModelScope.launch { _effects.send(AppEffect.PickApk) }
    }

    fun importCancelled() {
        endOperation(BusyOperation.IMPORT)
    }

    fun importApk(uri: Uri) {
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val file = archiveManager.copyImport(uri)
                    val details = repository.inspectArchive(file)
                    if (details == null) {
                        file.delete()
                        error("This file is not a readable Android APK.")
                    }
                    file to details
                }
            }
            endOperation(BusyOperation.IMPORT)
            result.fold(
                onSuccess = { (file, details) ->
                    val previous = _state.value.route
                    if (previous is AppRoute.ArchiveDetails && previous.path != file.absolutePath) {
                        withContext(Dispatchers.IO) { File(previous.path).delete() }
                    }
                    _state.update {
                        it.copy(
                            route = AppRoute.ArchiveDetails(file.absolutePath),
                            detailsState = DetailsState(details = details)
                        )
                    }
                },
                onFailure = { error ->
                    message(error.message ?: "Could not read the selected APK.")
                }
            )
        }
    }

    fun requestExport() {
        val selected = _state.value.apps.filter {
            it.packageName in _state.value.selectedPackages
        }
        if (selected.isEmpty()) {
            message("Select apps first. Long press an app card to select it.")
            return
        }
        if (!beginOperation(BusyOperation.EXPORT)) return
        dismissDialog()
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { archiveManager.export(selected) }
            }
            result.fold(
                onSuccess = { export ->
                    pendingExport = export
                    _effects.send(AppEffect.CreateExport)
                },
                onFailure = { error ->
                    endOperation(BusyOperation.EXPORT)
                    message(error.message ?: "Could not prepare the APK archive.")
                }
            )
        }
    }

    fun exportCancelled() {
        val export = pendingExport
        pendingExport = null
        endOperation(BusyOperation.EXPORT)
        if (export != null) {
            viewModelScope.launch(Dispatchers.IO) { export.archive.delete() }
        }
    }

    fun completeExport(uri: Uri) {
        val export = pendingExport
        pendingExport = null
        if (export == null) {
            endOperation(BusyOperation.EXPORT)
            message("The archive is no longer available.")
            return
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    try {
                        archiveManager.copyExport(export.archive, uri)
                    } finally {
                        export.archive.delete()
                    }
                }
            }
            endOperation(BusyOperation.EXPORT)
            result.fold(
                onSuccess = {
                    if (export.skippedPackages.isEmpty()) {
                        message(
                            "APK archive saved. ${export.exportedPackages} package(s), " +
                                "${export.fileCount} file(s)."
                        )
                    } else {
                        showDialog(
                            AppDialog.Message(
                                title = "Archive saved with skipped packages",
                                message = "Exported ${export.exportedPackages} package(s) " +
                                    "and ${export.fileCount} file(s).\n\nSkipped because " +
                                    "no readable APK was found:\n" +
                                    export.skippedPackages.joinToString("\n")
                            )
                        )
                    }
                },
                onFailure = {
                    message("Could not save the APK archive.")
                }
            )
        }
    }

    fun saveSelectionAsList(name: String) {
        val selected = _state.value.selectedPackages
        if (selected.isEmpty()) {
            message("Select apps in Apps first, then save the group.")
            return
        }
        if (!beginOperation(BusyOperation.SAVE_LIST)) return
        try {
            val updated = _state.value.savedLists + SavedList(
                name = name.trim().ifBlank { "Saved list" },
                packages = selected.toList()
            )
            preferences.saveLists(updated)
            _state.update { it.copy(savedLists = updated, dialog = null) }
            message("List saved.")
        } finally {
            endOperation(BusyOperation.SAVE_LIST)
        }
    }

    fun requestApplyList(list: SavedList) {
        val sanitation = if (_state.value.hasLoaded) {
            UiStateLogic.sanitizeSavedList(
                list.packages,
                _state.value.apps.mapTo(HashSet()) { it.packageName }
            )
        } else {
            SavedListSanitation(list.packages.distinct(), 0)
        }
        if (sanitation.keptPackages.isEmpty()) {
            message("None of the packages in \"${list.name}\" are installed.")
            return
        }
        if (_state.value.selectedPackages.isEmpty()) {
            applyList(list, sanitation.keptPackages, sanitation.missingCount, false)
        } else {
            showDialog(
                AppDialog.ApplyList(list, sanitation.keptPackages, sanitation.missingCount)
            )
        }
    }

    fun applyList(
        list: SavedList,
        keptPackages: List<String>,
        missingCount: Int,
        addToCurrent: Boolean
    ) {
        _state.update { current ->
            val selected = if (addToCurrent) {
                current.selectedPackages + keptPackages
            } else {
                keptPackages.toCollection(LinkedHashSet())
            }
            current.copy(
                tab = AppTab.APPS,
                route = AppRoute.Main,
                selectionMode = true,
                selectedPackages = selected,
                dialog = null
            )
        }
        if (missingCount > 0) {
            message(
                "$missingCount package(s) from \"${list.name}\" are not installed " +
                    "and were skipped."
            )
        }
    }

    fun deleteList(index: Int) {
        val updated = _state.value.savedLists.filterIndexed { candidate, _ ->
            candidate != index
        }
        preferences.saveLists(updated)
        _state.update { it.copy(savedLists = updated, dialog = null) }
        message("List deleted.")
    }

    fun requestRootAction(
        action: RootAction,
        packages: Collection<String>,
        closeDetailsAfterSuccess: Boolean = false
    ) {
        val safePackages = RootController.safePackages(packages)
        if (safePackages.isEmpty()) {
            message("No valid package names were selected.")
            return
        }
        showDialog(AppDialog.ConfirmRoot(action, safePackages, closeDetailsAfterSuccess))
    }

    fun confirmRootAction(dialog: AppDialog.ConfirmRoot) {
        dismissDialog()
        if (!beginOperation(BusyOperation.ROOT)) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                RootController.runBatch(dialog.action.command, dialog.packages)
            }
            endOperation(BusyOperation.ROOT)
            showDialog(
                AppDialog.Message(
                    title = if (result.success) "Operation finished" else "Operation failed",
                    message = result.output.take(3500)
                )
            )
            if (result.success && dialog.closeDetailsAfterSuccess) {
                closeDetails()
            } else if (_state.value.route != AppRoute.Main) {
                retryDetails()
            }
            if (dialog.action.refreshAfter) refreshInventory()
        }
    }

    fun installArchive() {
        val route = _state.value.route as? AppRoute.ArchiveDetails ?: return
        if (!beginOperation(BusyOperation.INSTALL)) return
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { archiveManager.install(File(route.path)) }
            }
            endOperation(BusyOperation.INSTALL)
            result.fold(
                onSuccess = { message("Install request sent to Android.") },
                onFailure = { error ->
                    message(error.message ?: "Unable to start APK installation.")
                }
            )
        }
    }

    fun openApp(packageName: String) {
        viewModelScope.launch { _effects.send(AppEffect.OpenApp(packageName)) }
    }

    fun openAppSettings(packageName: String) {
        viewModelScope.launch { _effects.send(AppEffect.OpenAppSettings(packageName)) }
    }

    fun openUsageAccess() {
        viewModelScope.launch { _effects.send(AppEffect.OpenUsageAccess) }
    }

    fun onInstallFeedback(success: Boolean, message: String) {
        message(message)
        if (success) refreshInventory()
    }

    fun message(message: String) {
        viewModelScope.launch { _messages.send(message) }
    }

    suspend fun loadIcon(packageName: String, archivePath: String? = null): Bitmap? =
        withContext(Dispatchers.IO) { repository.icon(packageName, archivePath) }

    private fun loadDetails(route: AppRoute) {
        detailsJob?.cancel()
        _state.update {
            it.copy(detailsState = DetailsState(loading = true))
        }
        detailsJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when (route) {
                        AppRoute.Main -> null
                        is AppRoute.PackageDetails -> repository.details(route.packageName)
                        is AppRoute.ArchiveDetails ->
                            repository.inspectArchive(File(route.path))
                    }
                }
            }
            if (_state.value.route != route) return@launch
            val details = result.getOrNull()
            _state.update {
                it.copy(
                    detailsState = if (details == null) {
                        DetailsState(
                            error = result.exceptionOrNull()?.message
                                ?: if (route is AppRoute.ArchiveDetails) {
                                    "The selected APK could not be read."
                                } else {
                                    "The package may have been uninstalled."
                                }
                        )
                    } else {
                        DetailsState(details = details)
                    }
                )
            }
        }
    }

    private fun beginOperation(operation: BusyOperation): Boolean {
        if (operation in _state.value.busyOperations) {
            message("That operation is already running.")
            return false
        }
        _state.update { it.copy(busyOperations = it.busyOperations + operation) }
        return true
    }

    private fun endOperation(operation: BusyOperation) {
        _state.update { it.copy(busyOperations = it.busyOperations - operation) }
    }
}
