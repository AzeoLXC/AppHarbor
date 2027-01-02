package dev.appharbor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        val closeDetailsAfterSuccess: Boolean = false,
        val excludedPackages: List<String> = emptyList()
    ) : AppDialog

    data class Message(val title: String, val message: String) : AppDialog
}

sealed interface AppEffect {
    data class Message(val message: String) : AppEffect
    data class OpenApp(val packageName: String) : AppEffect
    data class OpenAppSettings(val packageName: String) : AppEffect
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
    val dialog: AppDialog? = null,
    val importProgress: Float? = null,
    val exportProgress: Float? = null,
    val shownApps: List<AppSummary> = emptyList(),
    val counts: UiCounts = UiCounts(0, 0, 0, 0),
    val totalSystem: Int = 0,
    val totalUser: Int = 0,
    val totalDisabled: Int = 0,
    val installedPackages: InstalledPackageSet = InstalledPackageSet(emptySet())
) {
    val isBusy: Boolean get() = busyOperations.isNotEmpty()
}

class InstalledPackageSet(val packages: Set<String>)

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

    private val ownPackage: String = application.packageName

    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)

    private var refreshJob: Job? = null
    private var pendingRefresh = false
    private var lastRefreshAt = 0L
    private var detailsJob: Job? = null
    private var detailsGeneration = 0
    private var restored = false
    private var pendingExportApps: List<AppSummary>? = null
    private var lastInstallFeedbackId = 0L
    private var refreshOnNextResume = false
    private var importJob: Job? = null
    private var exportJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            archiveManager.cleanupStaleImports()
        }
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
        if (restored) return
        restored = true
        updateState {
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

    fun markRestored() {
        restored = true
    }

    fun selectTab(tab: AppTab) {
        updateState { it.copy(tab = tab, route = AppRoute.Main) }
    }

    fun setQuery(query: String) {
        updateState { it.copy(query = query) }
    }

    fun setFilter(filter: UiFilter) {
        updateState { it.copy(filter = filter) }
    }

    fun openAppsFilter(filter: UiFilter) {
        updateState { state ->
            state.copy(
                filter = filter,
                tab = AppTab.APPS,
                route = AppRoute.Main,
                settings = state.settings.copy(
                    includeSystem = state.settings.includeSystem ||
                        filter == UiFilter.SYSTEM || filter == UiFilter.ALL,
                    includeDisabled = state.settings.includeDisabled ||
                        filter == UiFilter.DISABLED || filter == UiFilter.ALL
                )
            )
        }
        preferences.saveSettings(_state.value.settings)
    }

    fun resetFilters() {
        updateState {
            it.copy(
                settings = it.settings.copy(
                    includeSystem = true,
                    includeDisabled = true
                ),
                filter = UiFilter.ALL
            )
        }
        preferences.saveSettings(_state.value.settings)
    }

    fun setSortByRecent(sortByRecent: Boolean) {
        updateSettings { it.copy(sortByRecent = sortByRecent) }
        dismissDialog()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        updateState { it.copy(settings = transform(it.settings)) }
        preferences.saveSettings(_state.value.settings)
    }

    fun enterSelectionMode() {
        updateState { it.copy(selectionMode = true) }
    }

    fun toggleSelection(packageName: String) {
        updateState {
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
        updateState { it.copy(selectionMode = false, selectedPackages = emptySet()) }
    }

    fun openDetails(packageName: String) {
        val route = AppRoute.PackageDetails(packageName)
        updateState { it.copy(route = route) }
        loadDetails(route)
    }

    fun closeDetails() {
        val route = _state.value.route
        if (route is AppRoute.ArchiveDetails &&
            BusyOperation.INSTALL !in _state.value.busyOperations
        ) {
            viewModelScope.launch(Dispatchers.IO) { File(route.path).delete() }
        }
        detailsJob?.cancel()
        detailsGeneration++
        updateState {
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

    fun refreshInventory(force: Boolean = false) {
        if (refreshJob?.isActive == true) {
            if (force) pendingRefresh = true
            return
        }
        val current = _state.value
        val fresh = current.hasLoaded &&
            current.inventoryError == null &&
            System.currentTimeMillis() - lastRefreshAt < REFRESH_MIN_INTERVAL_MS
        if (!force && fresh) return
        updateState { it.copy(refreshing = true) }
        refreshJob = viewModelScope.launch {
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) { repository.installedApps() }
            }
            var removedSelection = 0
            result.onSuccess { loaded ->
                repository.invalidateIcons(_state.value.apps, loaded)
                lastRefreshAt = System.currentTimeMillis()
            }
            updateState { state ->
                result.fold(
                    onSuccess = { loaded ->
                        val available = loaded.mapTo(HashSet()) { it.packageName }
                        val kept = UiStateLogic.sanitizeSelection(
                            state.selectedPackages,
                            available
                        )
                        removedSelection = state.selectedPackages.size - kept.size
                        state.copy(
                            apps = loaded,
                            hasLoaded = true,
                            refreshing = false,
                            inventoryError = null,
                            selectedPackages = kept,
                            selectionMode = state.selectionMode
                        )
                    },
                    onFailure = { error ->
                        state.copy(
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
                refreshInventory(force = true)
            }
        }
    }

    fun showDialog(dialog: AppDialog) {
        updateState { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        updateState { it.copy(dialog = null) }
    }

    fun requestImport() {
        if (!beginOperation(BusyOperation.IMPORT)) return
        viewModelScope.launch { _effects.send(AppEffect.PickApk) }
    }

    fun importCancelled() {
        endOperation(BusyOperation.IMPORT)
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    fun importApk(uri: Uri) {
        if (importJob?.isActive == true) {
            message("That operation is already running.")
            return
        }
        if (BusyOperation.IMPORT !in _state.value.busyOperations &&
            !beginOperation(BusyOperation.IMPORT)
        ) {
            return
        }
        importJob = viewModelScope.launch {
            val result = try {
                runCatchingCancellable {
                    withContext(Dispatchers.IO) {
                        val file = archiveManager.copyImport(uri) { progress ->
                            updateImportProgress(progress)
                        }
                        val details = repository.inspectArchive(file)
                        if (details == null) {
                            file.delete()
                            error("This file is not a readable Android APK.")
                        }
                        file to details
                    }
                }
            } catch (error: CancellationException) {
                endOperation(BusyOperation.IMPORT)
                updateState { it.copy(importProgress = null) }
                message("Import cancelled.")
                return@launch
            }
            endOperation(BusyOperation.IMPORT)
            updateState { it.copy(importProgress = null) }
            result.fold(
                onSuccess = { (file, details) ->
                    val previous = _state.value.route
                    if (previous is AppRoute.ArchiveDetails &&
                        previous.path != file.absolutePath &&
                        BusyOperation.INSTALL !in _state.value.busyOperations
                    ) {
                        withContext(Dispatchers.IO) { File(previous.path).delete() }
                    }
                    updateState {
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
        pendingExportApps = selected
        viewModelScope.launch { _effects.send(AppEffect.CreateExport) }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    fun exportCancelled() {
        pendingExportApps = null
        endOperation(BusyOperation.EXPORT)
    }

    fun completeExport(uri: Uri) {
        val selected = pendingExportApps
        pendingExportApps = null
        if (selected.isNullOrEmpty()) {
            endOperation(BusyOperation.EXPORT)
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    DocumentsContract.deleteDocument(
                        getApplication<Application>().contentResolver,
                        uri
                    )
                }
            }
            message("The export selection is no longer available.")
            return
        }
        exportJob = viewModelScope.launch {
            val result = try {
                runCatchingCancellable {
                    withContext(Dispatchers.IO) {
                        archiveManager.export(selected, uri) { progress ->
                            updateExportProgress(progress)
                        }
                    }
                }
            } catch (error: CancellationException) {
                endOperation(BusyOperation.EXPORT)
                updateState { it.copy(exportProgress = null) }
                message("Export cancelled. The partial archive was removed.")
                return@launch
            }
            endOperation(BusyOperation.EXPORT)
            updateState { it.copy(exportProgress = null) }
            result.fold(
                onSuccess = { export ->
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
                                    "the base or a split APK was not readable:\n" +
                                    export.skippedPackages.joinToString("\n")
                            )
                        )
                    }
                },
                onFailure = { error ->
                    message(
                        error.message ?: "Could not save the APK archive."
                    )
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
            if (preferences.saveLists(updated)) {
                updateState { it.copy(savedLists = updated, dialog = null) }
                message("List saved.")
            } else {
                message("The list could not be saved. Storage may be full.")
            }
        } finally {
            endOperation(BusyOperation.SAVE_LIST)
        }
    }

    fun requestApplyList(list: SavedList) {
        if (!_state.value.hasLoaded) {
            message("The app list is still loading. Try again in a moment.")
            return
        }
        val sanitation = UiStateLogic.sanitizeSavedList(
            list.packages,
            _state.value.installedPackages.packages
        )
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
        updateState { current ->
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
        if (preferences.saveLists(updated)) {
            updateState { it.copy(savedLists = updated, dialog = null) }
            message("List deleted.")
        } else {
            message("The list could not be deleted. Storage may be full.")
        }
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
        val blocked = RootController.blockedPackages(action, safePackages, ownPackage)
        val allowed = safePackages.filterNot { it in blocked }
        if (allowed.isEmpty()) {
            message(
                "Blocked critical package(s): ${blocked.joinToString(", ")}"
            )
            return
        }
        showDialog(
            AppDialog.ConfirmRoot(
                action = action,
                packages = allowed,
                closeDetailsAfterSuccess = closeDetailsAfterSuccess,
                excludedPackages = blocked
            )
        )
    }

    fun confirmRootAction(dialog: AppDialog.ConfirmRoot) {
        if (!beginOperation(BusyOperation.ROOT)) return
        dismissDialog()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                RootController.runBatch(dialog.action, dialog.packages, ownPackage)
            }
            endOperation(BusyOperation.ROOT)
            val output = if (result.output.length > MAX_DIALOG_OUTPUT_CHARS) {
                result.output.take(MAX_DIALOG_OUTPUT_CHARS) +
                    "\n\n[Output truncated]"
            } else {
                result.output
            }
            showDialog(
                AppDialog.Message(
                    title = if (result.success) "Operation finished" else "Operation failed",
                    message = output
                )
            )
            if (result.success && dialog.closeDetailsAfterSuccess) {
                closeDetails()
            } else if (_state.value.route != AppRoute.Main) {
                retryDetails()
            }
            if (dialog.action.refreshAfter) refreshInventory(force = true)
        }
    }

    fun installArchive() {
        val route = _state.value.route as? AppRoute.ArchiveDetails ?: return
        if (!beginOperation(BusyOperation.INSTALL)) return
        viewModelScope.launch {
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) { archiveManager.install(File(route.path)) }
            }
            endOperation(BusyOperation.INSTALL)
            val currentRoute = _state.value.route
            if (currentRoute !is AppRoute.ArchiveDetails ||
                currentRoute.path != route.path
            ) {
                withContext(Dispatchers.IO) { File(route.path).delete() }
            }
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
        refreshOnNextResume = true
        viewModelScope.launch { _effects.send(AppEffect.OpenAppSettings(packageName)) }
    }

    fun onInstallFeedback(
        success: Boolean,
        message: String,
        timestamp: Long = 0L,
        feedbackId: Long = timestamp
    ) {
        if (feedbackId != 0L) {
            if (feedbackId == lastInstallFeedbackId) return
            lastInstallFeedbackId = feedbackId
            preferences.consumeInstallFeedback(expectedId = feedbackId)
        }
        message(message)
        if (success) refreshInventory(force = true)
    }

    fun onResume(refresh: Boolean) {
        preferences.consumeInstallFeedback()?.let { feedback ->
            onInstallFeedback(
                feedback.success,
                feedback.message,
                feedback.timestamp,
                feedback.id
            )
        }
        if (refreshOnNextResume) {
            refreshOnNextResume = false
            refreshInventory(force = true)
        } else if (refresh) {
            refreshInventory()
        }
    }

    fun message(message: String) {
        viewModelScope.launch { _messages.send(message) }
    }

    fun cachedIcon(
        packageName: String,
        archivePath: String? = null,
        targetPx: Int = 144
    ): Bitmap? = repository.cachedIcon(packageName, archivePath, targetPx)

    suspend fun loadIcon(
        packageName: String,
        archivePath: String? = null,
        targetPx: Int = 144
    ): Bitmap? =
        repository.cachedIcon(packageName, archivePath, targetPx)
            ?: withContext(iconDispatcher) {
                repository.icon(packageName, archivePath, targetPx)
            }

    private fun updateImportProgress(progress: Float?) {
        if (!progressChanged(_state.value.importProgress, progress)) return
        updateState { it.copy(importProgress = progress) }
    }

    private fun updateExportProgress(progress: Float?) {
        if (!progressChanged(_state.value.exportProgress, progress)) return
        updateState { it.copy(exportProgress = progress) }
    }

    private fun progressChanged(old: Float?, new: Float?): Boolean =
        (old == null) != (new == null) ||
            (old != null && new != null &&
                (old * 100).toInt() != (new * 100).toInt())

    private fun loadDetails(route: AppRoute) {
        detailsJob?.cancel()
        val generation = ++detailsGeneration
        updateState {
            it.copy(detailsState = DetailsState(loading = true))
        }
        detailsJob = viewModelScope.launch {
            val result = runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    when (route) {
                        AppRoute.Main -> null
                        is AppRoute.PackageDetails -> repository.details(route.packageName)
                        is AppRoute.ArchiveDetails ->
                            repository.inspectArchive(File(route.path))
                    }
                }
            }
            if (generation != detailsGeneration || _state.value.route != route) {
                return@launch
            }
            val details = result.getOrNull()
            updateState {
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

    private fun updateState(transform: (AppUiState) -> AppUiState) {
        _state.update { current -> transform(current).derivedFrom(current) }
    }

    private fun AppUiState.derivedFrom(previous: AppUiState): AppUiState {
        if (apps === previous.apps &&
            query == previous.query &&
            filter == previous.filter &&
            settings.includeSystem == previous.settings.includeSystem &&
            settings.includeDisabled == previous.settings.includeDisabled &&
            settings.sortByRecent == previous.settings.sortByRecent
        ) {
            return copy(
                shownApps = previous.shownApps,
                counts = previous.counts,
                totalSystem = previous.totalSystem,
                totalUser = previous.totalUser,
                totalDisabled = previous.totalDisabled,
                installedPackages = previous.installedPackages
            )
        }
        val shown = UiStateLogic.filterAndSort(
            items = apps,
            query = query,
            filter = filter,
            includeSystem = settings.includeSystem,
            includeDisabled = settings.includeDisabled,
            sort = if (settings.sortByRecent) UiSort.RECENT else UiSort.NAME,
            labelKey = { it.labelKey },
            packageKey = { it.packageKey },
            system = { it.system },
            enabled = { it.enabled },
            lastUpdateTime = { it.lastUpdateTime }
        )
        if (apps === previous.apps) {
            return copy(
                shownApps = shown,
                counts = UiStateLogic.counts(
                    total = apps.size,
                    shownSystem = shown.count { it.system },
                    shownCount = shown.size
                ),
                totalSystem = previous.totalSystem,
                totalUser = previous.totalUser,
                totalDisabled = previous.totalDisabled,
                installedPackages = previous.installedPackages
            )
        }
        var systemCount = 0
        var disabledCount = 0
        val installed = HashSet<String>(apps.size)
        apps.forEach { app ->
            if (app.system) systemCount++
            if (!app.enabled) disabledCount++
            installed += app.packageName
        }
        return copy(
            shownApps = shown,
            counts = UiStateLogic.counts(
                total = apps.size,
                shownSystem = shown.count { it.system },
                shownCount = shown.size
            ),
            totalSystem = systemCount,
            totalUser = apps.size - systemCount,
            totalDisabled = disabledCount,
            installedPackages = InstalledPackageSet(installed)
        )
    }

    private suspend fun <T> runCatchingCancellable(
        block: suspend () -> T
    ): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun beginOperation(operation: BusyOperation): Boolean {
        if (operation in _state.value.busyOperations) {
            message("That operation is already running.")
            return false
        }
        updateState { it.copy(busyOperations = it.busyOperations + operation) }
        return true
    }

    private fun endOperation(operation: BusyOperation) {
        updateState { it.copy(busyOperations = it.busyOperations - operation) }
    }

    private companion object {
        const val REFRESH_MIN_INTERVAL_MS = 30_000L
        const val MAX_DIALOG_OUTPUT_CHARS = 3_500
    }
}
