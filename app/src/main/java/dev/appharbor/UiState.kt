package dev.appharbor

import java.util.Locale

// Pure UI state logic. No Android framework types here so QA can unit test
// filter, sort, selection, and saved-list handling on the JVM.

enum class UiFilter { ALL, USER, SYSTEM, DISABLED }

enum class UiSort { NAME, RECENT }

enum class UiEmptyReason {
    NONE,
    LOADING,
    INVENTORY_ERROR,
    INVENTORY_EMPTY,
    SEARCH_EMPTY,
    FILTER_EMPTY
}

data class SavedListSanitation(
    val keptPackages: List<String>,
    val missingCount: Int
)

data class UiCounts(
    val shown: Int,
    val shownSystem: Int,
    val shownUser: Int,
    val total: Int
)

object UiStateLogic {

    private data class Decorated<T>(
        val item: T,
        val labelKey: String,
        val packageKey: String
    )

    fun <T> filterAndSort(
        items: List<T>,
        query: String,
        filter: UiFilter,
        includeSystem: Boolean,
        includeDisabled: Boolean,
        sort: UiSort,
        label: (T) -> String,
        packageName: (T) -> String,
        system: (T) -> Boolean,
        enabled: (T) -> Boolean,
        lastUpdateTime: (T) -> Long
    ): List<T> {
        val needle = query.trim().lowercase(Locale.ROOT)
        // Normalize each label/package once, then reuse the keys for both
        // searching and sorting instead of lowercasing per comparison.
        val decorated = items.map { item ->
            Decorated(
                item = item,
                labelKey = label(item).lowercase(Locale.ROOT),
                packageKey = packageName(item).lowercase(Locale.ROOT)
            )
        }
        val filtered = decorated.filter { entry ->
            val item = entry.item
            (includeSystem || !system(item)) &&
                // Keep the existing rule: the Disabled filter stays usable
                // even when disabled apps are hidden in Settings.
                (includeDisabled || filter == UiFilter.DISABLED || enabled(item)) &&
                when (filter) {
                    UiFilter.ALL -> true
                    UiFilter.USER -> !system(item)
                    UiFilter.SYSTEM -> system(item)
                    UiFilter.DISABLED -> !enabled(item)
                } &&
                (needle.isEmpty() ||
                    entry.labelKey.contains(needle) ||
                    entry.packageKey.contains(needle))
        }
        val sorted = when (sort) {
            UiSort.NAME -> filtered.sortedWith(
                compareBy<Decorated<T>> { it.labelKey }
                    .thenBy { it.packageKey }
            )
            UiSort.RECENT -> filtered.sortedWith(
                compareByDescending<Decorated<T>> { lastUpdateTime(it.item) }
                    .thenBy { it.labelKey }
                    .thenBy { it.packageKey }
            )
        }
        return sorted.map { it.item }
    }

    fun toggleSelection(selected: Set<String>, packageName: String): Set<String> {
        val next = LinkedHashSet(selected)
        if (!next.add(packageName)) next.remove(packageName)
        return next
    }

    fun sanitizeSelection(
        selected: Collection<String>,
        availablePackageNames: Collection<String>
    ): Set<String> {
        val available = availablePackageNames.toHashSet()
        return selected.filterTo(LinkedHashSet()) { it in available }
    }

    fun sanitizeSavedList(
        saved: Collection<String>,
        availablePackageNames: Collection<String>
    ): SavedListSanitation {
        val available = availablePackageNames.toHashSet()
        val distinct = saved.filter { it.isNotBlank() }.distinct()
        val kept = distinct.filter { it in available }
        return SavedListSanitation(
            keptPackages = kept,
            missingCount = distinct.size - kept.size
        )
    }

    fun isFilterActive(
        filter: UiFilter,
        includeSystem: Boolean,
        includeDisabled: Boolean
    ): Boolean = filter != UiFilter.ALL || !includeSystem || !includeDisabled

    fun resolveEmptyReason(
        isLoading: Boolean,
        hasInventoryError: Boolean,
        totalCount: Int,
        shownCount: Int,
        query: String,
        filterActive: Boolean
    ): UiEmptyReason = when {
        shownCount > 0 -> UiEmptyReason.NONE
        isLoading && totalCount == 0 -> UiEmptyReason.LOADING
        hasInventoryError && totalCount == 0 -> UiEmptyReason.INVENTORY_ERROR
        totalCount == 0 -> UiEmptyReason.INVENTORY_EMPTY
        query.isNotBlank() -> UiEmptyReason.SEARCH_EMPTY
        filterActive -> UiEmptyReason.FILTER_EMPTY
        else -> UiEmptyReason.FILTER_EMPTY
    }

    fun counts(total: Int, shownSystem: Int, shownCount: Int): UiCounts {
        val shown = shownCount.coerceAtLeast(0)
        val system = shownSystem.coerceIn(0, shown)
        return UiCounts(
            shown = shown,
            shownSystem = system,
            shownUser = shown - system,
            total = total.coerceAtLeast(0)
        )
    }
}
