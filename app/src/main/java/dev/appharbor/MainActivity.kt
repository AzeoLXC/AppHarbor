package dev.appharbor

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    private enum class Page { LIBRARY, TOOLS, PROFILES, SETTINGS }

    private val repository by lazy { AppRepository(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private val preferences by lazy { getSharedPreferences("appharbor", MODE_PRIVATE) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val selectedPackages = linkedSetOf<String>()
    private var selectionMode = false
    private var allApps: List<AppRecord> = emptyList()
    private var shownApps: List<AppRecord> = emptyList()
    private var page = Page.LIBRARY
    private var filter = UiFilter.ALL
    private var query = ""
    private var includeSystem = true
    private var includeDisabled = true
    private var sortByRecent = false
    private var pendingExportFile: File? = null
    private var hasLoaded = false
    private var inventoryError: String? = null
    private var refreshInFlight = false
    private var pendingRefresh = false
    private val busyOperations = mutableSetOf<String>()
    private var suppressSearchCallback = false
    private var pendingScrollRestore = -1
    private var restoredSearchFocus = false

    private lateinit var contentHost: FrameLayout
    private lateinit var navigationHost: LinearLayout
    private lateinit var headerProgress: ProgressBar
    private lateinit var importButton: Button
    private var navActionsButton: Button? = null

    // The library page is built once and kept attached across selection,
    // filter, search, sort, settings, and refresh updates so the
    // RecyclerView, scroll position, and focus survive those interactions.
    private lateinit var libraryView: LinearLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var appAdapter: AppAdapter
    private lateinit var searchField: EditText
    private lateinit var clearSearchButton: Button
    private lateinit var sortButton: Button
    private lateinit var resultLabel: TextView
    private lateinit var selectionBar: LinearLayout
    private lateinit var selectionLabel: TextView
    private lateinit var selectionOpsButton: Button
    private lateinit var summaryShown: TextView
    private lateinit var summarySystem: TextView
    private lateinit var summaryUser: TextView
    private lateinit var stateHost: LinearLayout
    private lateinit var stateProgress: ProgressBar
    private lateinit var stateTitle: TextView
    private lateinit var stateMessage: TextView
    private lateinit var stateActionButton: Button
    private lateinit var errorBar: LinearLayout
    private lateinit var errorLabel: TextView
    private val filterButtons = mutableMapOf<UiFilter, Button>()
    private var stateAction: (() -> Unit)? = null

    private val toolRows = mutableMapOf<String, View>()
    private val toolTitles = mutableMapOf<String, String>()
    private val toolSubtitles = mutableMapOf<String, TextView>()
    private var profilesSaveButton: Button? = null
    private var profilesHint: TextView? = null
    private var profilesListHost: LinearLayout? = null

    private val searchDebounce = Runnable { updateAppList() }

    private val installFeedbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val success = intent.getBooleanExtra(InstallStatusReceiver.EXTRA_SUCCESS, false)
            val message = intent.getStringExtra(InstallStatusReceiver.EXTRA_MESSAGE)
                ?: if (success) "Install completed." else "Install did not complete."
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            if (success) refreshInventory()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.applyAppSystemBars()
        includeSystem = preferences.getBoolean("include_system", true)
        includeDisabled = preferences.getBoolean("include_disabled", true)
        sortByRecent = preferences.getBoolean("sort_recent", false)
        if (savedInstanceState != null) restoreState(savedInstanceState)
        buildShell()
        libraryView = buildLibraryPage()
        renderPage()
        if (restoredSearchFocus && page == Page.LIBRARY) {
            searchField.requestFocus()
            searchField.setSelection(searchField.text.length)
        }
        refreshInventory()
        val filter = IntentFilter(InstallStatusReceiver.ACTION_FEEDBACK)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installFeedbackReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(installFeedbackReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        // Coalesce with a load already running instead of queueing another.
        if (hasLoaded) refreshInventory(coalesceOnly = true)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(searchDebounce)
        runCatching { unregisterReceiver(installFeedbackReceiver) }
        worker.shutdown()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PAGE, page.name)
        outState.putString(KEY_FILTER, filter.name)
        outState.putString(KEY_QUERY, query)
        outState.putBoolean(KEY_SORT_RECENT, sortByRecent)
        outState.putBoolean(KEY_SELECTION_MODE, selectionMode)
        outState.putStringArrayList(KEY_SELECTION, ArrayList(selectedPackages))
        outState.putString(KEY_PENDING_EXPORT, pendingExportFile?.absolutePath)
        if (::libraryView.isInitialized) {
            val manager = recyclerView.layoutManager as? GridLayoutManager
            outState.putInt(
                KEY_SCROLL_POSITION,
                manager?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
            )
            outState.putBoolean(KEY_SEARCH_FOCUSED, searchField.hasFocus())
        }
    }

    private fun restoreState(state: Bundle) {
        page = runCatching { Page.valueOf(state.getString(KEY_PAGE) ?: "") }
            .getOrDefault(Page.LIBRARY)
        filter = runCatching { UiFilter.valueOf(state.getString(KEY_FILTER) ?: "") }
            .getOrDefault(UiFilter.ALL)
        query = state.getString(KEY_QUERY).orEmpty()
        sortByRecent = state.getBoolean(KEY_SORT_RECENT, sortByRecent)
        selectionMode = state.getBoolean(KEY_SELECTION_MODE, false)
        selectedPackages.clear()
        state.getStringArrayList(KEY_SELECTION)?.let { selectedPackages.addAll(it) }
        if (selectedPackages.isNotEmpty()) selectionMode = true
        pendingExportFile = state.getString(KEY_PENDING_EXPORT)?.let(::File)
        pendingScrollRestore = state.getInt(KEY_SCROLL_POSITION, -1)
        restoredSearchFocus = state.getBoolean(KEY_SEARCH_FOCUSED, false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation and resize are handled here (see manifest configChanges),
        // so only the grid span needs to follow the new width. Dark mode and
        // font scale recreate the activity and go through saved state.
        if (::libraryView.isInitialized) {
            (recyclerView.layoutManager as? GridLayoutManager)?.spanCount = gridColumns()
            recyclerView.requestLayout()
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            selectionMode || selectedPackages.isNotEmpty() -> clearSelection()
            page != Page.LIBRARY -> {
                page = Page.LIBRARY
                renderPage()
            }
            else -> super.onBackPressed()
        }
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HarborPalette.background)
        }
        root.applySystemBarInsets(dp(17f), dp(12f), dp(17f), dp(10f))
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, dp(13f))
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(label(this, "AppHarbor", 23f, HarborPalette.text, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        header.addView(titleBlock)
        headerProgress = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            contentDescription = "Operation in progress"
        }
        header.addView(headerProgress, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply {
            marginEnd = dp(8f)
        })
        importButton = actionButton(this, "＋  Import APK", active = true) { chooseApk() }.apply {
            contentDescription = "Import APK"
        }
        header.addView(importButton)
        root.addView(header)
        contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(contentHost)
        navigationHost = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, 0)
        }
        root.addView(navigationHost)
        setContentView(root)
    }

    private fun renderPage() {
        val view = when (page) {
            Page.LIBRARY -> libraryView
            Page.TOOLS -> buildToolsPage()
            Page.PROFILES -> buildProfilesPage()
            Page.SETTINGS -> buildSettingsPage()
        }
        if (contentHost.getChildAt(0) !== view) {
            contentHost.removeAllViews()
            contentHost.addView(view, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        if (page == Page.LIBRARY) updateAppList()
        renderNavigation()
        updateBusyUi()
    }

    private fun renderNavigation() {
        navigationHost.removeAllViews()
        navActionsButton = null
        if (page == Page.LIBRARY && (selectionMode || selectedPackages.isNotEmpty())) {
            val countButton = actionButton(
                this,
                selectedPackages.size.toString() + " selected",
                active = true
            ) {
                if (selectedPackages.isEmpty()) {
                    toast("Tap apps to add them to the selection.")
                } else {
                    showBatchActions()
                }
            }
            countButton.contentDescription =
                selectedPackages.size.toString() + " apps selected. Show batch actions."
            navigationHost.addView(countButton, weightParams())
            val actions = actionButton(this, "Actions") { showBatchActions() }
            actions.isEnabled = selectedPackages.isNotEmpty() && busyOperations.isEmpty()
            actions.contentDescription = "Batch actions for selected apps"
            navActionsButton = actions
            navigationHost.addView(actions, weightParams())
            val clear = actionButton(this, "Clear") { clearSelection() }
            clear.contentDescription = "Clear selection and exit selection mode"
            navigationHost.addView(clear, weightParams())
            return
        }
        val items = listOf(
            Triple(Page.LIBRARY, "Apps", android.R.drawable.ic_menu_view),
            Triple(Page.TOOLS, "Tools", android.R.drawable.ic_menu_manage),
            Triple(Page.PROFILES, "Lists", android.R.drawable.ic_menu_agenda),
            Triple(Page.SETTINGS, "Settings", android.R.drawable.ic_menu_preferences)
        )
        items.forEach { (target, title, icon) ->
            navigationHost.addView(navigationItem(title, icon, target == page) {
                if (page != target) {
                    page = target
                    renderPage()
                }
            }, weightParams())
        }
    }

    private fun navigationItem(title: String, icon: Int, selected: Boolean, action: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(56f)
            minimumWidth = dp(48f)
            setPadding(dp(4f), dp(3f), dp(4f), dp(3f))
            useNativeSelectableBackground()
            isClickable = true
            isFocusable = true
            isSelected = selected
            contentDescription = title + " tab" + if (selected) ", selected" else ""
            setOnClickListener { action() }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon)
                setColorFilter(if (selected) HarborPalette.accent else HarborPalette.muted)
                contentDescription = null
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(21f), dp(21f)))
            addView(label(this@MainActivity, title, 12f,
                if (selected) HarborPalette.accent else HarborPalette.muted,
                bold = selected, gravity = Gravity.CENTER).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3f), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }

    private fun weightParams() = LinearLayout.LayoutParams(
        0,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        1f
    ).apply { marginStart = dp(3f); marginEnd = dp(3f) }

    private fun buildLibraryPage(): LinearLayout {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        selectionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(HarborPalette.surfaceRaised, dp(16f).toFloat())
            setPaddingRelative(dp(11f), dp(6f), dp(6f), dp(6f))
            visibility = View.GONE
        }
        selectionLabel = label(this, "", 13f, HarborPalette.accent, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        selectionBar.addView(
            selectionLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        selectionOpsButton = actionButton(this, "Operations", active = true) {
            showBatchActions()
        }.apply { contentDescription = "Batch operations for selected apps" }
        selectionBar.addView(selectionOpsButton)
        selectionBar.addView(actionButton(this, "Clear") { clearSelection() }.apply {
            contentDescription = "Clear selection and exit selection mode"
        })
        column.addView(selectionBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10f) })

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(HarborPalette.surface, dp(12f).toFloat(), HarborPalette.border)
            setPaddingRelative(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        val shownStat = statBlock("SHOWN", "0", HarborPalette.accent)
        val systemStat = statBlock("SYSTEM", "0", HarborPalette.accentAlt)
        val userStat = statBlock("USER", "0", HarborPalette.warning)
        summary.addView(shownStat, weightParams())
        summary.addView(systemStat, weightParams())
        summary.addView(userStat, weightParams())
        summaryShown = shownStat.findViewWithTag("value")
        summarySystem = systemStat.findViewWithTag("value")
        summaryUser = userStat.findViewWithTag("value")
        column.addView(summary)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchField = EditText(this).apply {
            setSingleLine(true)
            hint = "Find by app or package name"
            contentDescription = "Search apps by app or package name"
            setHintTextColor(HarborPalette.muted)
            setTextColor(HarborPalette.text)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPaddingRelative(dp(15f), 0, dp(15f), 0)
            setText(query)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE)
                        as? InputMethodManager
                    imm?.hideSoftInputFromWindow(windowToken, 0)
                    mainHandler.removeCallbacks(searchDebounce)
                    updateAppList()
                    true
                } else {
                    false
                }
            }
        }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSearchCallback) return
                query = s?.toString().orEmpty()
                clearSearchButton.visibility =
                    if (query.isEmpty()) View.GONE else View.VISIBLE
                // Debounce so fast typing does not refilter on every keystroke.
                mainHandler.removeCallbacks(searchDebounce)
                mainHandler.postDelayed(searchDebounce, SEARCH_DEBOUNCE_MS)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        searchRow.addView(searchField, LinearLayout.LayoutParams(
            0,
            dp(48f),
            1f
        ))
        clearSearchButton = actionButton(this, "✕") { clearSearch() }.apply {
            contentDescription = "Clear search"
            visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
        }
        searchRow.addView(clearSearchButton, LinearLayout.LayoutParams(
            dp(48f),
            dp(48f)
        ).apply { marginStart = dp(6f) })
        column.addView(searchRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(11f) })

        val filterStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(0, dp(9f), 0, dp(9f))
        }
        listOf(
            UiFilter.ALL to "All",
            UiFilter.USER to "User",
            UiFilter.SYSTEM to "System",
            UiFilter.DISABLED to "Disabled"
        ).forEach { (type, title) ->
            val button = actionButton(this, title) {
                if (filter != type) {
                    filter = type
                    updateFilterButtons()
                    updateAppList()
                }
            }
            filterButtons[type] = button
            filterStrip.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(7f) })
        }
        sortButton = actionButton(this, "Sort: Name") { showSortOptions() }
        filterStrip.addView(sortButton)
        // Horizontal scroll keeps every filter reachable on narrow screens
        // and at large font scales instead of clipping the strip.
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = false
        }
        filterScroll.addView(filterStrip, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        column.addView(filterScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        resultLabel = label(this, "", 12f, HarborPalette.muted).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPaddingRelative(dp(2f), dp(2f), dp(2f), dp(6f))
        }
        column.addView(resultLabel)

        errorBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(HarborPalette.surfaceRaised, dp(12f).toFloat())
            setPaddingRelative(dp(12f), dp(6f), dp(6f), dp(6f))
            visibility = View.GONE
        }
        errorLabel = label(this, "", 12f, HarborPalette.danger).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        errorBar.addView(errorLabel, LinearLayout.LayoutParams(
            0,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f
        ))
        errorBar.addView(actionButton(this, "Retry") { refreshInventory(coalesceOnly = true) }.apply {
            contentDescription = "Retry loading app inventory"
        })
        column.addView(errorBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8f) })

        appAdapter = AppAdapter(
            onClick = { app ->
                if (selectionMode) {
                    toggleSelection(app)
                } else {
                    startActivity(
                        Intent(this, DetailsActivity::class.java)
                            .putExtra(DetailsActivity.EXTRA_PACKAGE, app.packageName)
                    )
                }
            },
            onLongClick = { app -> toggleSelection(app) }
        )
        recyclerView = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, gridColumns())
            adapter = appAdapter
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2f), 0, dp(7f))
            addItemDecoration(object : RecyclerView.ItemDecoration() {
                override fun getItemOffsets(
                    outRect: Rect,
                    view: View,
                    parent: RecyclerView,
                    state: RecyclerView.State
                ) {
                    val gutter = this@MainActivity.dp(3f)
                    outRect.set(gutter, gutter, gutter, gutter)
                }
            })
            itemAnimator = null
        }

        stateHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(24f), dp(24f), dp(24f))
            visibility = View.GONE
        }
        stateProgress = ProgressBar(this).apply {
            isIndeterminate = true
            contentDescription = "Loading apps"
        }
        stateHost.addView(stateProgress, LinearLayout.LayoutParams(dp(36f), dp(36f)))
        stateTitle = label(this, "", 16f, HarborPalette.text, true, Gravity.CENTER).apply {
            setPadding(0, dp(14f), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        stateHost.addView(stateTitle)
        stateMessage = label(this, "", 13f, HarborPalette.muted, gravity = Gravity.CENTER).apply {
            setPadding(0, dp(6f), 0, 0)
        }
        stateHost.addView(stateMessage)
        stateActionButton = actionButton(this, "Retry", active = true) {
            stateAction?.invoke()
        }
        stateHost.addView(stateActionButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14f) })

        val listHost = FrameLayout(this)
        listHost.addView(recyclerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        listHost.addView(stateHost, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        column.addView(listHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        updateFilterButtons()
        updateSortButton()
        return column
    }

    private fun statBlock(title: String, value: String, color: Int): LinearLayout {
        val block = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        block.addView(label(this, title, 9f, HarborPalette.muted, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        block.addView(label(this, value, 21f, color, bold = true).apply {
            tag = "value"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3f), 0, 0)
        })
        return block
    }

    private fun gridColumns(): Int {
        val widthDp = resources.configuration.screenWidthDp
            .takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        return when {
            widthDp >= 900 -> 3
            widthDp >= 620 -> 2
            else -> 1
        }
    }

    private fun filteredApps(): List<AppRecord> = UiStateLogic.filterAndSort(
        items = allApps,
        query = query,
        filter = filter,
        includeSystem = includeSystem,
        includeDisabled = includeDisabled,
        sort = if (sortByRecent) UiSort.RECENT else UiSort.NAME,
        label = { it.label },
        packageName = { it.packageName },
        system = { it.system },
        enabled = { it.enabled },
        lastUpdateTime = { it.lastUpdateTime }
    )

    // In-place list update: no page rebuild, so scroll and focus stay put.
    private fun updateAppList() {
        if (!::libraryView.isInitialized) return
        shownApps = filteredApps()
        appAdapter.submit(shownApps, selectedPackages, showUpdatedDate = sortByRecent)
        val counts = UiStateLogic.counts(
            total = allApps.size,
            shownSystem = shownApps.count { it.system },
            shownCount = shownApps.size
        )
        summaryShown.text = counts.shown.toString()
        summarySystem.text = counts.shownSystem.toString()
        summaryUser.text = counts.shownUser.toString()
        updateResultAndState(counts)
        updateSelectionBar()
        updateToolStates()
        updateProfilesSelectionUi()
        if (pendingScrollRestore >= 0 && shownApps.isNotEmpty()) {
            recyclerView.scrollToPosition(
                pendingScrollRestore.coerceAtMost(shownApps.lastIndex)
            )
            pendingScrollRestore = -1
        }
    }

    private fun updateResultAndState(counts: UiCounts) {
        val reason = UiStateLogic.resolveEmptyReason(
            isLoading = refreshInFlight,
            hasInventoryError = inventoryError != null,
            totalCount = counts.total,
            shownCount = counts.shown,
            query = query,
            filterActive = UiStateLogic.isFilterActive(
                filter, includeSystem, includeDisabled
            )
        )
        resultLabel.text = buildString {
            if (!hasLoaded && refreshInFlight) {
                append("Loading apps…")
            } else {
                append("Showing ").append(counts.shown)
                    .append(" of ").append(counts.total).append(" apps")
                if (filter != UiFilter.ALL) {
                    append(" · ").append(filterTitle(filter)).append(" filter")
                }
                if (query.isNotBlank()) {
                    append(" · Search \"").append(query.trim()).append('"')
                }
                append(" · Sorted by ")
                    .append(if (sortByRecent) "recently updated" else "name")
                if (refreshInFlight) append(" · Refreshing…")
            }
        }
        val showErrorBar = inventoryError != null && counts.shown > 0
        errorBar.visibility = if (showErrorBar) View.VISIBLE else View.GONE
        if (showErrorBar) {
            errorLabel.text = "Refresh failed: " + inventoryError +
                " Showing the previous list."
        }
        if (reason == UiEmptyReason.NONE) {
            stateHost.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            stateAction = null
            return
        }
        stateHost.visibility = View.VISIBLE
        recyclerView.visibility = View.INVISIBLE
        stateProgress.visibility =
            if (reason == UiEmptyReason.LOADING) View.VISIBLE else View.GONE
        when (reason) {
            UiEmptyReason.LOADING -> {
                stateTitle.text = "Loading apps"
                stateMessage.text = "Reading the installed package list from Android."
                stateActionButton.visibility = View.GONE
                stateAction = null
            }
            UiEmptyReason.INVENTORY_ERROR -> {
                stateTitle.text = "Could not load apps"
                stateMessage.text = inventoryError
                    ?: "Android did not return the package list."
                stateActionButton.text = "Retry"
                stateActionButton.contentDescription = "Retry loading app inventory"
                stateActionButton.visibility = View.VISIBLE
                stateAction = { refreshInventory() }
            }
            UiEmptyReason.INVENTORY_EMPTY -> {
                stateTitle.text = "No apps found"
                stateMessage.text = "Android returned an empty package list."
                stateActionButton.text = "Refresh"
                stateActionButton.contentDescription = "Refresh app inventory"
                stateActionButton.visibility = View.VISIBLE
                stateAction = { refreshInventory() }
            }
            UiEmptyReason.SEARCH_EMPTY -> {
                stateTitle.text = "No matches for \"" + query.trim() + "\""
                stateMessage.text = "No app or package name matches this search " +
                    "with the current filter."
                stateActionButton.text = "Clear search"
                stateActionButton.contentDescription = "Clear search"
                stateActionButton.visibility = View.VISIBLE
                stateAction = { clearSearch() }
            }
            UiEmptyReason.FILTER_EMPTY -> {
                stateTitle.text = "Nothing matches this filter"
                stateMessage.text = "The current filter or Settings choices hide " +
                    "every installed app."
                stateActionButton.text = "Reset filters"
                stateActionButton.contentDescription =
                    "Reset filter and show system and disabled apps"
                stateActionButton.visibility = View.VISIBLE
                stateAction = { resetFilters() }
            }
            UiEmptyReason.NONE -> Unit
        }
    }

    private fun filterTitle(type: UiFilter): String = when (type) {
        UiFilter.ALL -> "All"
        UiFilter.USER -> "User"
        UiFilter.SYSTEM -> "System"
        UiFilter.DISABLED -> "Disabled"
    }

    private fun updateFilterButtons() {
        filterButtons.forEach { (type, button) ->
            val active = type == filter
            // Check mark plus selected state, not colour alone.
            button.text = if (active) "✓ " + filterTitle(type) else filterTitle(type)
            button.styleActionButton(active)
            button.contentDescription = filterTitle(type) + " filter" +
                if (active) ", selected" else ""
        }
    }

    private fun updateSortButton() {
        if (!::sortButton.isInitialized) return
        sortButton.text = if (sortByRecent) "Sort: Recent" else "Sort: Name"
        sortButton.contentDescription = "Sort apps, currently by " +
            if (sortByRecent) "recently updated" else "name"
    }

    private fun clearSearch() {
        mainHandler.removeCallbacks(searchDebounce)
        suppressSearchCallback = true
        searchField.setText("")
        suppressSearchCallback = false
        query = ""
        clearSearchButton.visibility = View.GONE
        updateAppList()
        searchField.requestFocus()
    }

    private fun resetFilters() {
        filter = UiFilter.ALL
        includeSystem = true
        includeDisabled = true
        preferences.edit()
            .putBoolean("include_system", true)
            .putBoolean("include_disabled", true)
            .apply()
        updateFilterButtons()
        updateAppList()
    }

    private fun updateSelectionBar() {
        if (!::libraryView.isInitialized) return
        val visible = selectionMode || selectedPackages.isNotEmpty()
        selectionBar.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        selectionLabel.text = if (selectedPackages.isEmpty()) {
            "Selection mode: tap apps to select"
        } else {
            val inView = shownApps.count { it.packageName in selectedPackages }
            buildString {
                append(selectedPackages.size).append(" selected")
                if (inView != selectedPackages.size) {
                    append(" · ").append(inView).append(" in current view")
                }
            }
        }
        selectionOpsButton.isEnabled =
            selectedPackages.isNotEmpty() && busyOperations.isEmpty()
    }

    private fun updateSelectionUi() {
        if (::libraryView.isInitialized) {
            appAdapter.submit(shownApps, selectedPackages, showUpdatedDate = sortByRecent)
            updateSelectionBar()
        }
        renderNavigation()
        updateToolStates()
        updateProfilesSelectionUi()
    }

    private fun toggleSelection(app: AppRecord) {
        selectionMode = true
        val next = UiStateLogic.toggleSelection(selectedPackages, app.packageName)
        selectedPackages.clear()
        selectedPackages.addAll(next)
        updateSelectionUi()
    }

    private fun clearSelection() {
        selectedPackages.clear()
        selectionMode = false
        updateSelectionUi()
    }

    private fun refreshInventory(coalesceOnly: Boolean = false) {
        if (refreshInFlight) {
            if (!coalesceOnly) pendingRefresh = true
            return
        }
        refreshInFlight = true
        updateBusyUi()
        if (::libraryView.isInitialized) updateAppList()
        val submitted = safeExecute {
            val result = runCatching { repository.installedApps() }
            runOnUiThread {
                refreshInFlight = false
                if (!isDestroyed) {
                    var selectionPruned = false
                    result.onSuccess { loaded ->
                        allApps = loaded
                        hasLoaded = true
                        inventoryError = null
                        // Drop phantom selections for packages that are no
                        // longer in the inventory.
                        val available = loaded.mapTo(HashSet()) { it.packageName }
                        val kept = UiStateLogic.sanitizeSelection(
                            selectedPackages, available
                        )
                        val removed = selectedPackages.size - kept.size
                        if (removed > 0) {
                            selectionPruned = true
                            selectedPackages.clear()
                            selectedPackages.addAll(kept)
                            toast(
                                removed.toString() +
                                    " selected app(s) are no longer installed " +
                                    "and were removed from the selection."
                            )
                        }
                    }.onFailure { error ->
                        inventoryError = error.message
                            ?: "Android did not return the package list."
                    }
                    updateAppList()
                    if (selectionPruned) renderNavigation()
                    if (page == Page.PROFILES) refreshSavedLists()
                }
                updateBusyUi()
                if (pendingRefresh && !isDestroyed) {
                    pendingRefresh = false
                    refreshInventory()
                } else {
                    pendingRefresh = false
                }
            }
        }
        if (!submitted) {
            refreshInFlight = false
            pendingRefresh = false
            updateBusyUi()
        }
    }

    private fun safeExecute(task: () -> Unit): Boolean = try {
        worker.execute(task)
        true
    } catch (error: RejectedExecutionException) {
        false
    }

    // Anti double-tap guard for long operations triggered from the UI. The
    // backend work itself is unchanged; this only tracks UI busy state.
    private fun beginOperation(key: String): Boolean {
        if (!busyOperations.add(key)) {
            toast("That operation is already running.")
            return false
        }
        updateBusyUi()
        return true
    }

    private fun endOperation(key: String) {
        if (busyOperations.remove(key)) updateBusyUi()
    }

    private fun updateBusyUi() {
        if (::headerProgress.isInitialized) {
            headerProgress.visibility =
                if (busyOperations.isNotEmpty() || refreshInFlight) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
        }
        if (::importButton.isInitialized) {
            importButton.isEnabled = OP_IMPORT_PICKER !in busyOperations &&
                OP_IMPORT_COPY !in busyOperations
        }
        navActionsButton?.isEnabled =
            selectedPackages.isNotEmpty() && busyOperations.isEmpty()
        updateSelectionBar()
        updateToolStates()
        updateProfilesSelectionUi()
    }

    private fun buildToolsPage(): View {
        toolRows.clear()
        toolTitles.clear()
        toolSubtitles.clear()
        val scroll = ScrollView(this).apply {
            hideScrollbars()
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3f), 0, dp(18f))
        }
        column.addView(label(this, "Tools", 25f, HarborPalette.text, true))
        column.addView(label(this, "Inspect packages and move APK files.", 13f, HarborPalette.muted).apply {
            setPadding(0, dp(5f), 0, dp(17f))
        })
        toolCard(column, "inspect", "Inspect or install APK",
            "Choose an APK file to review its package details.") { chooseApk() }
        toolCard(column, "export", "Export installed apps",
            "Create a ZIP containing the selected APK files.") {
            exportApks(allApps.filter { it.packageName in selectedPackages })
        }
        toolCard(column, "refresh", "Refresh app inventory",
            "Read the current package list from Android.") { refreshInventory() }
        toolCard(column, "usage", "Usage access",
            "Open Android settings to grant usage access.") {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .onFailure { toast("Usage access settings are unavailable on this device.") }
        }
        toolCard(column, "inventory", "App inventory", "") {
            page = Page.LIBRARY
            renderPage()
        }
        scroll.addView(column)
        updateToolStates()
        return scroll
    }

    private fun toolCard(
        parent: LinearLayout,
        key: String,
        title: String,
        subtitle: String,
        action: () -> Unit
    ) {
        val icon = when (key) {
            "inspect" -> android.R.drawable.ic_menu_search
            "export" -> android.R.drawable.ic_menu_save
            "refresh" -> android.R.drawable.ic_popup_sync
            "usage" -> android.R.drawable.ic_menu_info_details
            else -> android.R.drawable.ic_menu_view
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56f)
            setPaddingRelative(dp(4f), dp(12f), dp(4f), dp(12f))
            useNativeSelectableBackground()
            isClickable = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { action() }
        }
        row.addView(ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(HarborPalette.accent)
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(24f), dp(24f)))
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(15f), 0, dp(8f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        text.addView(label(this, title, 15f, HarborPalette.text, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val subtitleView = label(this, subtitle, 13f, HarborPalette.muted).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4f), 0, 0)
        }
        text.addView(subtitleView)
        row.addView(text)
        row.addView(label(this, "›", 23f, HarborPalette.muted, gravity = Gravity.CENTER).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        toolRows[key] = row
        toolTitles[key] = title
        toolSubtitles[key] = subtitleView
        parent.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        parent.addView(View(this).apply { setBackgroundColor(HarborPalette.border) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)))
    }

    private fun updateToolStates() {
        if (toolRows.isEmpty()) return
        fun setRow(key: String, enabled: Boolean, subtitle: String) {
            val row = toolRows[key] ?: return
            row.isEnabled = enabled
            row.alpha = if (enabled) 1f else 0.45f
            toolSubtitles[key]?.text = subtitle
            row.contentDescription = (toolTitles[key] ?: key) + ". " + subtitle +
                if (enabled) "" else " Currently unavailable."
        }
        setRow(
            "inspect",
            OP_IMPORT_PICKER !in busyOperations && OP_IMPORT_COPY !in busyOperations,
            if (OP_IMPORT_COPY in busyOperations) {
                "Reading the selected APK…"
            } else {
                "Choose an APK file to review its package details."
            }
        )
        setRow(
            "export",
            selectedPackages.isNotEmpty() && OP_EXPORT !in busyOperations,
            when {
                OP_EXPORT in busyOperations -> "Preparing the APK archive…"
                selectedPackages.isEmpty() ->
                    "Select apps in Apps first, then export their APK files."
                else -> "Create a ZIP containing " + selectedPackages.size +
                    " selected APK file(s)."
            }
        )
        setRow(
            "refresh",
            !refreshInFlight,
            if (refreshInFlight) {
                "Refreshing the package list…"
            } else {
                "Read the current package list from Android."
            }
        )
        setRow(
            "inventory",
            true,
            "Total " + allApps.size + " packages · " +
                allApps.count { it.system } + " system · " +
                allApps.count { !it.system } + " user"
        )
    }

    private fun buildProfilesPage(): View {
        val scroll = ScrollView(this).apply {
            hideScrollbars()
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3f), 0, dp(18f))
        }
        column.addView(label(this, "Lists", 25f, HarborPalette.text, true))
        column.addView(label(this, "Save package groups for quick selection.", 13f, HarborPalette.muted).apply {
            setPadding(0, dp(5f), 0, dp(16f))
        })
        val saveButton = actionButton(this, "Save current selection", active = true) {
            saveSelectionAsList()
        }.apply { gravity = Gravity.CENTER }
        profilesSaveButton = saveButton
        column.addView(saveButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val hint = label(this, "", 12f, HarborPalette.muted, gravity = Gravity.CENTER).apply {
            setPadding(dp(8f), dp(8f), dp(8f), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        profilesHint = hint
        column.addView(hint)
        column.addView(label(this, "Saved lists", 15f, HarborPalette.accent, true).apply {
            setPadding(0, dp(19f), 0, dp(10f))
        })
        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        profilesListHost = listHost
        column.addView(listHost)
        scroll.addView(column)
        refreshSavedLists()
        updateProfilesSelectionUi()
        return scroll
    }

    private fun updateProfilesSelectionUi() {
        val button = profilesSaveButton ?: return
        button.isEnabled = selectedPackages.isNotEmpty() &&
            OP_SAVE_LIST !in busyOperations
        button.alpha = if (button.isEnabled) 1f else 0.45f
        profilesHint?.text = if (selectedPackages.isEmpty()) {
            "Select apps in Apps first, then save the group here."
        } else {
            selectedPackages.size.toString() + " app(s) currently selected."
        }
    }

    // Rebuilds only the saved-list section, not the whole page.
    private fun refreshSavedLists() {
        val host = profilesListHost ?: return
        host.removeAllViews()
        val saved = readLists()
        if (saved.length() == 0) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(18f), dp(36f), dp(18f), dp(28f))
            }
            empty.addView(ImageView(this).apply {
                setImageResource(android.R.drawable.ic_menu_agenda)
                setColorFilter(HarborPalette.muted)
                contentDescription = null
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(36f), dp(36f)))
            empty.addView(label(this, "No saved lists", 16f, HarborPalette.text, true, Gravity.CENTER).apply {
                setPadding(0, dp(12f), 0, 0)
            })
            empty.addView(label(this, "Select apps and save them as a group for quick access.",
                13f, HarborPalette.muted, gravity = Gravity.CENTER).apply {
                setPadding(0, dp(6f), 0, dp(12f))
            })
            empty.addView(actionButton(this, "Go to Apps") {
                page = Page.LIBRARY
                renderPage()
            })
            host.addView(empty, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            return
        }
        val available = allApps.mapTo(HashSet()) { it.packageName }
        for (i in 0 until saved.length()) {
            val item = saved.optJSONObject(i) ?: continue
            val name = item.optString("name", "List")
            val packages = item.optJSONArray("packages") ?: JSONArray()
            val packageNames = (0 until packages.length())
                .map { packages.optString(it) }
                .filter { it.isNotBlank() }
            val sanitation = if (hasLoaded) {
                UiStateLogic.sanitizeSavedList(packageNames, available)
            } else {
                null
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(dp(4f), dp(12f), dp(4f), dp(12f))
            }
            row.addView(label(this, name, 15f, HarborPalette.text, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(label(this, buildString {
                append(packageNames.size).append(" packages")
                if (sanitation != null) {
                    append(" · ").append(sanitation.keptPackages.size).append(" installed")
                    if (sanitation.missingCount > 0) {
                        append(" · ").append(sanitation.missingCount).append(" missing")
                    }
                }
            }, 12f, HarborPalette.muted).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4f), 0, dp(10f))
            })
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val selectButton = actionButton(this, "Select", active = true) {
                selectSavedList(name, packageNames)
            }.apply {
                contentDescription = "Select saved list " + name
                isEnabled = sanitation == null || sanitation.keptPackages.isNotEmpty()
                alpha = if (isEnabled) 1f else 0.45f
            }
            buttons.addView(selectButton, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(5f) })
            buttons.addView(actionButton(this, "Delete", danger = true) {
                confirmDeleteSavedList(i, name)
            }.apply {
                contentDescription = "Delete saved list " + name
            }, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(5f) })
            row.addView(buttons)
            host.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            host.addView(View(this).apply { setBackgroundColor(HarborPalette.border) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)))
        }
    }

    private fun selectSavedList(name: String, packageNames: List<String>) {
        val sanitation = if (hasLoaded) {
            UiStateLogic.sanitizeSavedList(
                packageNames,
                allApps.mapTo(HashSet()) { it.packageName }
            )
        } else {
            SavedListSanitation(packageNames.distinct(), 0)
        }
        if (sanitation.keptPackages.isEmpty()) {
            toast("None of the packages in \"" + name + "\" are installed.")
            return
        }
        if (selectedPackages.isEmpty()) {
            applySavedList(name, sanitation, addToCurrent = false)
            return
        }
        // Never silently overwrite an existing selection.
        AlertDialog.Builder(this)
            .setTitle("Apply \"" + name + "\"?")
            .setMessage(
                "You already have " + selectedPackages.size + " app(s) selected. " +
                    "This list has " + sanitation.keptPackages.size +
                    " installed package(s)" +
                    if (sanitation.missingCount > 0) {
                        " and " + sanitation.missingCount + " missing package(s)"
                    } else {
                        ""
                    } + "."
            )
            .setPositiveButton("Replace selection") { _, _ ->
                applySavedList(name, sanitation, addToCurrent = false)
            }
            .setNeutralButton("Add to selection") { _, _ ->
                applySavedList(name, sanitation, addToCurrent = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun applySavedList(
        name: String,
        sanitation: SavedListSanitation,
        addToCurrent: Boolean
    ) {
        if (!addToCurrent) selectedPackages.clear()
        selectedPackages.addAll(sanitation.keptPackages)
        selectionMode = true
        page = Page.LIBRARY
        renderPage()
        if (sanitation.missingCount > 0) {
            toast(
                sanitation.missingCount.toString() +
                    " package(s) from \"" + name +
                    "\" are not installed and were skipped."
            )
        }
    }

    private fun confirmDeleteSavedList(index: Int, name: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete \"" + name + "\"?")
            .setMessage("The saved list will be removed. Installed apps are not affected.")
            .setPositiveButton("Delete") { _, _ ->
                val current = readLists()
                val updated = JSONArray()
                for (j in 0 until current.length()) {
                    val candidate = current.optJSONObject(j) ?: continue
                    if (j != index) updated.put(candidate)
                }
                preferences.edit().putString("saved_lists", updated.toString()).apply()
                refreshSavedLists()
                toast("List deleted.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildSettingsPage(): View {
        val scroll = ScrollView(this).apply {
            hideScrollbars()
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3f), 0, dp(18f))
        }
        column.addView(label(this, "Settings", 25f, HarborPalette.text, true))
        column.addView(label(this, "Choose what appears in the app inventory.", 13f, HarborPalette.muted).apply {
            setPadding(0, dp(5f), 0, dp(15f))
        })
        settingRow(column, "Include system apps", "Show built-in and updated system packages.", includeSystem) {
            includeSystem = it
            preferences.edit().putBoolean("include_system", it).apply()
            updateAppList()
        }
        settingRow(column, "Include disabled apps", "Keep disabled packages visible in the inventory.", includeDisabled) {
            includeDisabled = it
            preferences.edit().putBoolean("include_disabled", it).apply()
            updateAppList()
        }
        settingRow(column, "Sort by recent update", "Place recently updated apps first.", sortByRecent) {
            sortByRecent = it
            preferences.edit().putBoolean("sort_recent", it).apply()
            updateSortButton()
            updateAppList()
        }
        column.addView(label(this, "AppHarbor 1.0.0", 12f, HarborPalette.muted).apply {
            setPaddingRelative(dp(3f), dp(18f), 0, 0)
        })
        scroll.addView(column)
        return scroll
    }

    private fun settingRow(parent: LinearLayout, title: String, subtitle: String, checked: Boolean, changed: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56f)
            useNativeSelectableBackground()
            isClickable = true
            // The switch is the single focusable control for this row.
            isFocusable = false
            setPaddingRelative(dp(4f), dp(10f), dp(4f), dp(10f))
        }
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleView = label(this, title, 14f, HarborPalette.text, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        text.addView(titleView)
        text.addView(label(this, subtitle, 11f, HarborPalette.muted).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4f), 0, 0)
        })
        val toggle = android.widget.Switch(this).apply {
            id = View.generateViewId()
            isChecked = checked
            contentDescription = title
            minimumHeight = dp(48f)
            minimumWidth = dp(48f)
            setOnCheckedChangeListener { _, value -> changed(value) }
        }
        titleView.labelFor = toggle.id
        row.addView(text)
        row.addView(toggle)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        parent.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        parent.addView(View(this).apply { setBackgroundColor(HarborPalette.border) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)))
    }

    private fun showSortOptions() {
        AlertDialog.Builder(this)
            .setTitle("Sort app inventory")
            .setSingleChoiceItems(arrayOf("Name", "Recently updated"), if (sortByRecent) 1 else 0) { dialog, which ->
                sortByRecent = which == 1
                preferences.edit().putBoolean("sort_recent", sortByRecent).apply()
                dialog.dismiss()
                updateSortButton()
                updateAppList()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun readLists(): JSONArray = runCatching {
        JSONArray(preferences.getString("saved_lists", "[]"))
    }.getOrDefault(JSONArray())

    private fun saveSelectionAsList() {
        if (selectedPackages.isEmpty()) {
            toast("Select apps in Apps first, then save the group.")
            return
        }
        val input = EditText(this).apply {
            hint = "List name"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            contentDescription = "Saved list name"
            setTextColor(HarborPalette.text)
            setHintTextColor(HarborPalette.muted)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        }
        AlertDialog.Builder(this)
            .setTitle("Save app list")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                if (!beginOperation(OP_SAVE_LIST)) return@setPositiveButton
                try {
                    val name = input.text.toString().trim().ifBlank { "Saved list" }
                    val current = readLists()
                    val packages = JSONArray()
                    selectedPackages.forEach(packages::put)
                    current.put(JSONObject().put("name", name).put("packages", packages))
                    preferences.edit().putString("saved_lists", current.toString()).apply()
                    toast("List saved.")
                    refreshSavedLists()
                } finally {
                    endOperation(OP_SAVE_LIST)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBatchActions() {
        val chosen = allApps.filter { it.packageName in selectedPackages }
        if (chosen.isEmpty()) {
            toast("Select one or more apps first.")
            return
        }
        if (busyOperations.isNotEmpty()) {
            toast("Wait for the current operation to finish.")
            return
        }
        val actions = arrayOf(
            "Export APK files",
            "Disable packages (root)",
            "Enable packages (root)",
            "Force stop (root)",
            "Clear app data (root)",
            "Uninstall for this user (root)"
        )
        AlertDialog.Builder(this)
            .setTitle(chosen.size.toString() + " selected")
            .setItems(actions) { _, index ->
                when (index) {
                    0 -> exportApks(chosen)
                    1 -> confirmRootAction(chosen, "Disable packages", "pm disable-user --user 0", refresh = true)
                    2 -> confirmRootAction(chosen, "Enable packages", "pm enable", refresh = true)
                    3 -> confirmRootAction(chosen, "Force stop apps", "am force-stop --user 0", refresh = false)
                    4 -> confirmRootAction(chosen, "Clear app data", "pm clear", refresh = false)
                    5 -> confirmRootAction(chosen, "Uninstall apps for user 0", "pm uninstall --user 0", refresh = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmRootAction(apps: List<AppRecord>, title: String, command: String, refresh: Boolean) {
        val packages = RootController.safePackages(apps.map { it.packageName })
        if (packages.isEmpty()) {
            toast("No valid package names were selected.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("This operation needs root access. Android will ask the root manager to authorize it. Continue for " +
                packages.size + " package(s)?")
            .setPositiveButton("Continue") { _, _ ->
                if (!beginOperation(OP_ROOT)) return@setPositiveButton
                val submitted = safeExecute {
                    val script = buildString {
                        append("result=0; ")
                        packages.forEach { packageName ->
                            append(command).append(' ').append(packageName)
                                .append("; code=\$?; echo '").append(packageName)
                                .append(": exit '\"\$code\"; [ \"\$code\" -eq 0 ] || result=1; ")
                        }
                        append("exit \$result")
                    }
                    val result = RootController.run(script)
                    runOnUiThread {
                        endOperation(OP_ROOT)
                        if (isDestroyed || isFinishing) return@runOnUiThread
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle(if (result.success) "Operation finished" else "Operation failed")
                            .setMessage(result.output.take(3500))
                            .setPositiveButton("OK", null)
                            .show()
                        if (refresh) refreshInventory()
                    }
                }
                if (!submitted) endOperation(OP_ROOT)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseApk() {
        if (!beginOperation(OP_IMPORT_PICKER)) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.android.package-archive"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivityForResult(intent, REQUEST_OPEN_APK) }
            .onFailure {
                endOperation(OP_IMPORT_PICKER)
                toast("No file picker is available.")
            }
    }

    @Deprecated("Uses the platform file picker result API for compatibility with API 23.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_OPEN_APK -> {
                endOperation(OP_IMPORT_PICKER)
                if (resultCode == RESULT_OK && data?.data != null) {
                    copySelectedApk(data.data!!)
                }
            }
            REQUEST_SAVE_ARCHIVE -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    copyArchiveToDestination(data.data!!)
                } else {
                    // Picker cancelled: release the export busy state and the
                    // temporary archive instead of leaving both behind.
                    pendingExportFile?.delete()
                    pendingExportFile = null
                    endOperation(OP_EXPORT)
                }
            }
        }
    }

    private fun copySelectedApk(uri: Uri) {
        if (!beginOperation(OP_IMPORT_COPY)) return
        val submitted = safeExecute {
            val target = File(cacheDir, "inspect-" + UUID.randomUUID() + ".apk")
            val copied = runCatching {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                } ?: error("The file could not be opened.")
                target
            }.getOrNull()
            // Inspect on the worker too so opening Details never blocks the UI.
            val info = copied?.let { repository.inspectArchive(it) }
            runOnUiThread {
                endOperation(OP_IMPORT_COPY)
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (copied == null) {
                    toast("Could not read the selected APK.")
                    return@runOnUiThread
                }
                if (info == null) {
                    copied.delete()
                    toast("This file is not a readable Android APK.")
                    return@runOnUiThread
                }
                startActivity(Intent(this@MainActivity, DetailsActivity::class.java)
                    .putExtra(DetailsActivity.EXTRA_ARCHIVE_PATH, copied.absolutePath))
            }
        }
        if (!submitted) endOperation(OP_IMPORT_COPY)
    }

    private fun exportApks(apps: List<AppRecord>) {
        if (apps.isEmpty()) {
            toast("Select apps first. Long press an app card to select it.")
            return
        }
        if (!beginOperation(OP_EXPORT)) return
        val submitted = safeExecute {
            val archive = File(cacheDir, "appharbor-" + System.currentTimeMillis() + ".zip")
            val result = runCatching {
                ZipOutputStream(FileOutputStream(archive)).use { zip ->
                    apps.forEach { app ->
                        val apkPaths = listOfNotNull(app.sourceApk) + app.splitApks
                        apkPaths.distinct().forEachIndexed { index, path ->
                            val source = File(path)
                            if (source.isFile && source.canRead()) {
                                val suffix = if (index == 0) ".apk" else "-split$index.apk"
                                zip.putNextEntry(ZipEntry(app.packageName + suffix))
                                FileInputStream(source).use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
                archive
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed || isFinishing) {
                    result?.delete()
                    endOperation(OP_EXPORT)
                    return@runOnUiThread
                }
                if (result == null || result.length() == 0L) {
                    result?.delete()
                    endOperation(OP_EXPORT)
                    toast("No readable APK files were found.")
                } else {
                    pendingExportFile = result
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, "appharbor-export.zip")
                    }
                    runCatching { startActivityForResult(intent, REQUEST_SAVE_ARCHIVE) }
                        .onFailure {
                            pendingExportFile?.delete()
                            pendingExportFile = null
                            endOperation(OP_EXPORT)
                            toast("No save location is available.")
                        }
                }
            }
        }
        if (!submitted) endOperation(OP_EXPORT)
    }

    private fun copyArchiveToDestination(uri: Uri) {
        val archive = pendingExportFile
        pendingExportFile = null
        if (archive == null || !archive.isFile) {
            endOperation(OP_EXPORT)
            toast("The archive is no longer available.")
            return
        }
        val submitted = safeExecute {
            val success = runCatching {
                contentResolver.openOutputStream(uri, "w")?.use { output ->
                    FileInputStream(archive).use { it.copyTo(output) }
                } ?: error("The destination could not be opened.")
            }.isSuccess
            archive.delete()
            runOnUiThread {
                endOperation(OP_EXPORT)
                if (!isDestroyed && !isFinishing) {
                    toast(if (success) "APK archive saved." else "Could not save the APK archive.")
                }
            }
        }
        if (!submitted) endOperation(OP_EXPORT)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val REQUEST_OPEN_APK = 301
        private const val REQUEST_SAVE_ARCHIVE = 302
        private const val SEARCH_DEBOUNCE_MS = 180L
        private const val OP_ROOT = "root"
        private const val OP_EXPORT = "export"
        private const val OP_IMPORT_PICKER = "import-picker"
        private const val OP_IMPORT_COPY = "import-copy"
        private const val OP_SAVE_LIST = "save-list"
        private const val KEY_PAGE = "ui.page"
        private const val KEY_FILTER = "ui.filter"
        private const val KEY_QUERY = "ui.query"
        private const val KEY_SORT_RECENT = "ui.sort_recent"
        private const val KEY_SELECTION_MODE = "ui.selection_mode"
        private const val KEY_SELECTION = "ui.selection"
        private const val KEY_PENDING_EXPORT = "ui.pending_export"
        private const val KEY_SCROLL_POSITION = "ui.scroll_position"
        private const val KEY_SEARCH_FOCUSED = "ui.search_focused"
    }
}
