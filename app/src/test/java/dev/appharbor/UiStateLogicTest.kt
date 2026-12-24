package dev.appharbor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateLogicTest {

    private data class FakeApp(
        val label: String,
        val packageName: String,
        val system: Boolean = false,
        val enabled: Boolean = true,
        val lastUpdateTime: Long = 0L
    )

    private val userEnabled = FakeApp("Alpha", "com.example.alpha")
    private val userDisabled = FakeApp("Beta", "com.example.beta", enabled = false)
    private val systemEnabled = FakeApp("Gamma", "com.example.gamma", system = true)
    private val systemDisabled = FakeApp(
        "Delta", "com.example.delta", system = true, enabled = false
    )
    private val all = listOf(userEnabled, userDisabled, systemEnabled, systemDisabled)

    private fun filter(
        items: List<FakeApp> = all,
        query: String = "",
        filter: UiFilter = UiFilter.ALL,
        includeSystem: Boolean = true,
        includeDisabled: Boolean = true,
        sort: UiSort = UiSort.NAME
    ): List<FakeApp> = UiStateLogic.filterAndSort(
        items = items,
        query = query,
        filter = filter,
        includeSystem = includeSystem,
        includeDisabled = includeDisabled,
        sort = sort,
        // Keys are pre-normalized by the inventory load in production.
        labelKey = { it.label.lowercase() },
        packageKey = { it.packageName.lowercase() },
        system = { it.system },
        enabled = { it.enabled },
        lastUpdateTime = { it.lastUpdateTime }
    )

    private fun packages(items: List<FakeApp>): List<String> = items.map { it.packageName }

    // Filter categories, including the system+disabled overlap.

    @Test
    fun filterAllIncludesEveryCategory() {
        assertEquals(
            listOf(
                "com.example.alpha", "com.example.beta",
                "com.example.delta", "com.example.gamma"
            ),
            packages(filter(filter = UiFilter.ALL))
        )
    }

    @Test
    fun filterUserExcludesSystemEnabledAndDisabled() {
        assertEquals(
            listOf("com.example.alpha", "com.example.beta"),
            packages(filter(filter = UiFilter.USER))
        )
    }

    @Test
    fun filterSystemIncludesSystemDisabledOverlap() {
        assertEquals(
            listOf("com.example.delta", "com.example.gamma"),
            packages(filter(filter = UiFilter.SYSTEM))
        )
    }

    @Test
    fun filterDisabledIncludesSystemDisabledOverlap() {
        assertEquals(
            listOf("com.example.beta", "com.example.delta"),
            packages(filter(filter = UiFilter.DISABLED))
        )
    }

    @Test
    fun filterEmptyInputStaysEmpty() {
        assertTrue(filter(items = emptyList(), filter = UiFilter.DISABLED).isEmpty())
    }

    // Settings includeSystem / includeDisabled interaction.

    @Test
    fun hiddenSystemSettingRemovesSystemFromAll() {
        assertEquals(
            listOf("com.example.alpha", "com.example.beta"),
            packages(filter(includeSystem = false))
        )
    }

    @Test
    fun hiddenSystemSettingEmptiesSystemFilter() {
        assertTrue(
            filter(filter = UiFilter.SYSTEM, includeSystem = false).isEmpty()
        )
    }

    @Test
    fun hiddenDisabledSettingRemovesDisabledFromAllAndUser() {
        assertEquals(
            listOf("com.example.alpha", "com.example.gamma"),
            packages(filter(includeDisabled = false))
        )
        assertEquals(
            listOf("com.example.alpha"),
            packages(filter(filter = UiFilter.USER, includeDisabled = false))
        )
    }

    @Test
    fun disabledFilterStaysUsableWhenDisabledHiddenInSettings() {
        assertEquals(
            listOf("com.example.beta", "com.example.delta"),
            packages(filter(filter = UiFilter.DISABLED, includeDisabled = false))
        )
    }

    @Test
    fun disabledFilterWithHiddenSystemShowsOnlyUserDisabled() {
        assertEquals(
            listOf("com.example.beta"),
            packages(
                filter(
                    filter = UiFilter.DISABLED,
                    includeSystem = false,
                    includeDisabled = false
                )
            )
        )
    }

    @Test
    fun bothSettingsHiddenShowsOnlyEnabledUserApps() {
        assertEquals(
            listOf("com.example.alpha"),
            packages(filter(includeSystem = false, includeDisabled = false))
        )
    }

    // Search.

    @Test
    fun searchMatchesLabelCaseInsensitivelyAndTrimsQuery() {
        assertEquals(
            listOf("com.example.alpha"),
            packages(filter(query = "  ALP  "))
        )
    }

    @Test
    fun searchMatchesPackageNameCaseInsensitively() {
        assertEquals(
            listOf("com.example.gamma"),
            packages(filter(query = "EXAMPLE.GAM"))
        )
    }

    @Test
    fun searchBlankQueryMatchesEverything() {
        assertEquals(4, filter(query = "   ").size)
    }

    @Test
    fun searchWithoutMatchReturnsEmpty() {
        assertTrue(filter(query = "no-such-app").isEmpty())
    }

    @Test
    fun searchCombinesWithFilter() {
        // "a" matches every label, but the USER filter still applies.
        assertEquals(
            listOf("com.example.alpha", "com.example.beta"),
            packages(filter(query = "a", filter = UiFilter.USER))
        )
        assertTrue(filter(query = "alpha", filter = UiFilter.SYSTEM).isEmpty())
    }

    // Sort.

    @Test
    fun sortNameIsCaseInsensitiveWithPackageTieBreak() {
        val items = listOf(
            FakeApp("same", "com.example.zeta"),
            FakeApp("Banana", "com.example.banana"),
            FakeApp("Same", "com.example.alpha"),
            FakeApp("apple", "com.example.apple")
        )
        assertEquals(
            listOf(
                "com.example.apple", "com.example.banana",
                "com.example.alpha", "com.example.zeta"
            ),
            packages(filter(items = items, sort = UiSort.NAME))
        )
    }

    @Test
    fun sortRecentDescendingWithLabelThenPackageTieBreak() {
        val items = listOf(
            FakeApp("Same", "com.example.zeta", lastUpdateTime = 100L),
            FakeApp("Newest", "com.example.newest", lastUpdateTime = 300L),
            FakeApp("same", "com.example.alpha", lastUpdateTime = 100L),
            FakeApp("Another", "com.example.another", lastUpdateTime = 100L),
            FakeApp("Oldest", "com.example.oldest", lastUpdateTime = 0L)
        )
        assertEquals(
            listOf(
                "com.example.newest",
                "com.example.another",
                "com.example.alpha",
                "com.example.zeta",
                "com.example.oldest"
            ),
            packages(filter(items = items, sort = UiSort.RECENT))
        )
    }

    @Test
    fun sortDoesNotMutateInputList() {
        val items = mutableListOf(systemEnabled, userEnabled)
        filter(items = items, sort = UiSort.NAME)
        assertEquals(listOf(systemEnabled, userEnabled), items)
    }

    // Selection.

    @Test
    fun toggleSelectionAddsMissingPackage() {
        assertEquals(
            linkedSetOf("com.example.alpha", "com.example.beta"),
            UiStateLogic.toggleSelection(
                linkedSetOf("com.example.alpha"), "com.example.beta"
            )
        )
    }

    @Test
    fun toggleSelectionRemovesExistingPackageAndKeepsOrder() {
        assertEquals(
            listOf("com.example.alpha", "com.example.gamma"),
            UiStateLogic.toggleSelection(
                linkedSetOf(
                    "com.example.alpha", "com.example.beta", "com.example.gamma"
                ),
                "com.example.beta"
            ).toList()
        )
    }

    @Test
    fun toggleSelectionDoesNotMutateOriginalSet() {
        val original = linkedSetOf("com.example.alpha")
        UiStateLogic.toggleSelection(original, "com.example.beta")
        assertEquals(linkedSetOf("com.example.alpha"), original)
    }

    @Test
    fun sanitizeSelectionDropsPhantomPackagesAndKeepsOrder() {
        assertEquals(
            listOf("com.example.gamma", "com.example.alpha"),
            UiStateLogic.sanitizeSelection(
                listOf(
                    "com.example.gamma", "com.example.gone",
                    "com.example.alpha", "com.example.also-gone"
                ),
                listOf("com.example.alpha", "com.example.gamma")
            ).toList()
        )
    }

    @Test
    fun sanitizeSelectionWithNoAvailablePackagesIsEmpty() {
        assertTrue(
            UiStateLogic.sanitizeSelection(
                listOf("com.example.alpha"), emptyList()
            ).isEmpty()
        )
    }

    @Test
    fun sanitizeSelectionCollapsesDuplicates() {
        assertEquals(
            listOf("com.example.alpha"),
            UiStateLogic.sanitizeSelection(
                listOf("com.example.alpha", "com.example.alpha"),
                listOf("com.example.alpha")
            ).toList()
        )
    }

    // Saved lists.

    @Test
    fun sanitizeSavedListDedupesCountsMissingAndKeepsOrder() {
        val result = UiStateLogic.sanitizeSavedList(
            saved = listOf(
                "com.example.beta", "com.example.gone", "com.example.alpha",
                "com.example.beta", "com.example.gone"
            ),
            availablePackageNames = listOf("com.example.alpha", "com.example.beta")
        )
        assertEquals(
            listOf("com.example.beta", "com.example.alpha"),
            result.keptPackages
        )
        // The duplicated missing package counts once.
        assertEquals(1, result.missingCount)
    }

    @Test
    fun sanitizeSavedListIgnoresBlankEntriesWithoutCountingMissing() {
        val result = UiStateLogic.sanitizeSavedList(
            saved = listOf("", "   ", "com.example.alpha"),
            availablePackageNames = listOf("com.example.alpha")
        )
        assertEquals(listOf("com.example.alpha"), result.keptPackages)
        assertEquals(0, result.missingCount)
    }

    @Test
    fun sanitizeSavedListAllMissingAndEmpty() {
        val allMissing = UiStateLogic.sanitizeSavedList(
            saved = listOf("com.example.gone", "com.example.lost"),
            availablePackageNames = listOf("com.example.alpha")
        )
        assertTrue(allMissing.keptPackages.isEmpty())
        assertEquals(2, allMissing.missingCount)

        val empty = UiStateLogic.sanitizeSavedList(
            saved = emptyList(),
            availablePackageNames = listOf("com.example.alpha")
        )
        assertTrue(empty.keptPackages.isEmpty())
        assertEquals(0, empty.missingCount)
    }

    // Filter-active flag.

    @Test
    fun isFilterActiveTruthTable() {
        assertFalse(UiStateLogic.isFilterActive(UiFilter.ALL, true, true))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.USER, true, true))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.SYSTEM, true, true))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.DISABLED, true, true))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.ALL, false, true))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.ALL, true, false))
        assertTrue(UiStateLogic.isFilterActive(UiFilter.ALL, false, false))
    }

    // Empty-state resolution priority.

    @Test
    fun emptyReasonNoneWhenSomethingShownEvenWhileLoadingOrError() {
        assertEquals(
            UiEmptyReason.NONE,
            UiStateLogic.resolveEmptyReason(
                isLoading = true, hasInventoryError = true,
                totalCount = 10, shownCount = 3, query = "x", filterActive = true
            )
        )
    }

    @Test
    fun emptyReasonLoadingOnlyBeforeFirstInventory() {
        assertEquals(
            UiEmptyReason.LOADING,
            UiStateLogic.resolveEmptyReason(
                isLoading = true, hasInventoryError = false,
                totalCount = 0, shownCount = 0, query = "", filterActive = false
            )
        )
        // Refresh with a known inventory must not masquerade as first load.
        assertEquals(
            UiEmptyReason.SEARCH_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = true, hasInventoryError = false,
                totalCount = 10, shownCount = 0, query = "x", filterActive = false
            )
        )
    }

    @Test
    fun emptyReasonInventoryErrorBeforeEmptyAndSearch() {
        assertEquals(
            UiEmptyReason.INVENTORY_ERROR,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = true,
                totalCount = 0, shownCount = 0, query = "x", filterActive = true
            )
        )
        // Error with a previous inventory falls through to search/filter.
        assertEquals(
            UiEmptyReason.FILTER_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = true,
                totalCount = 10, shownCount = 0, query = "", filterActive = true
            )
        )
    }

    @Test
    fun emptyReasonInventoryEmpty() {
        assertEquals(
            UiEmptyReason.INVENTORY_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = false,
                totalCount = 0, shownCount = 0, query = "x", filterActive = true
            )
        )
    }

    @Test
    fun emptyReasonSearchBeforeFilterAndBlankQueryIsNotSearch() {
        assertEquals(
            UiEmptyReason.SEARCH_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = false,
                totalCount = 10, shownCount = 0, query = " x ", filterActive = true
            )
        )
        assertEquals(
            UiEmptyReason.FILTER_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = false,
                totalCount = 10, shownCount = 0, query = "   ", filterActive = true
            )
        )
    }

    @Test
    fun emptyReasonFallbackIsFilterEmpty() {
        assertEquals(
            UiEmptyReason.FILTER_EMPTY,
            UiStateLogic.resolveEmptyReason(
                isLoading = false, hasInventoryError = false,
                totalCount = 10, shownCount = 0, query = "", filterActive = false
            )
        )
    }

    // Counts.

    @Test
    fun countsSplitsShownSystemAndUser() {
        assertEquals(
            UiCounts(shown = 7, shownSystem = 2, shownUser = 5, total = 20),
            UiStateLogic.counts(total = 20, shownSystem = 2, shownCount = 7)
        )
    }

    @Test
    fun countsClampsInconsistentInputs() {
        assertEquals(
            UiCounts(shown = 3, shownSystem = 3, shownUser = 0, total = 3),
            UiStateLogic.counts(total = 3, shownSystem = 9, shownCount = 3)
        )
        assertEquals(
            UiCounts(shown = 0, shownSystem = 0, shownUser = 0, total = 0),
            UiStateLogic.counts(total = -1, shownSystem = -2, shownCount = -3)
        )
    }

    // Archive versus installed version relation.

    @Test
    fun versionRelationNewInstallWhenNotInstalled() {
        assertEquals(
            VersionRelation.NEW_INSTALL,
            UiStateLogic.versionRelation(10L, null)
        )
    }

    @Test
    fun versionRelationUpgradeSameAndDowngrade() {
        assertEquals(
            VersionRelation.UPGRADE,
            UiStateLogic.versionRelation(11L, 10L)
        )
        assertEquals(
            VersionRelation.SAME_VERSION,
            UiStateLogic.versionRelation(10L, 10L)
        )
        assertEquals(
            VersionRelation.DOWNGRADE,
            UiStateLogic.versionRelation(9L, 10L)
        )
    }
}
