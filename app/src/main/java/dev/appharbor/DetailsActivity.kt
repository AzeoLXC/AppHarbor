package dev.appharbor

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import java.text.DateFormat
import java.io.File
import java.io.FileInputStream
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class DetailsActivity : Activity() {
    private val repository by lazy { AppRepository(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private var app: AppRecord? = null
    private var packageName: String? = null
    private var archivePath: String? = null
    private var loading = false
    private var busy = false
    private var pendingScrollY = 0

    private lateinit var contentHost: FrameLayout
    private lateinit var headerTitle: android.widget.TextView
    private lateinit var headerProgress: ProgressBar
    private lateinit var overflowButton: Button
    private var scrollView: ScrollView? = null
    private val actionButtons = mutableListOf<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.applyAppSystemBars()
        archivePath = savedInstanceState?.getString(KEY_ARCHIVE_PATH)
            ?: intent.getStringExtra(EXTRA_ARCHIVE_PATH)
        packageName = savedInstanceState?.getString(KEY_PACKAGE)
            ?: intent.getStringExtra(EXTRA_PACKAGE)
        pendingScrollY = savedInstanceState?.getInt(KEY_SCROLL_Y, 0) ?: 0
        buildShell()
        loadDetails()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PACKAGE, packageName)
        outState.putString(KEY_ARCHIVE_PATH, archivePath)
        outState.putInt(KEY_SCROLL_Y, scrollView?.scrollY ?: pendingScrollY)
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HarborPalette.background)
        }
        root.applySystemBarInsets(dp(17f), dp(12f), dp(17f), dp(12f))
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3f), 0, dp(13f))
        }
        header.addView(actionButton(this, "‹  Apps") { finish() }.apply {
            contentDescription = "Back to apps"
        })
        headerTitle = label(
            this,
            if (archivePath == null) "Package details" else "APK inspection",
            16f, HarborPalette.text, true
        ).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(headerTitle)
        headerProgress = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            contentDescription = "Operation in progress"
        }
        header.addView(headerProgress, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply {
            marginEnd = dp(4f)
        })
        overflowButton = actionButton(this, "⋮") {
            app?.let { showActions(it) }
        }.apply {
            contentDescription = "More actions"
            isEnabled = false
            alpha = 0.45f
        }
        header.addView(overflowButton)
        root.addView(header)
        contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(contentHost)
        setContentView(root)
    }

    private fun setContent(view: View) {
        contentHost.removeAllViews()
        contentHost.addView(view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    // Same repository query as before, just off the UI thread with explicit
    // loading and error states instead of blocking onCreate.
    private fun loadDetails() {
        if (loading) return
        loading = true
        updateBusyUi()
        renderLoading()
        val submitted = safeExecute {
            val result = runCatching {
                if (archivePath != null) {
                    repository.inspectArchive(File(archivePath!!))
                } else {
                    packageName?.let(repository::get)
                }
            }
            runOnUiThread {
                loading = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                val record = result.getOrNull()
                if (record == null) {
                    app = null
                    renderError(result.exceptionOrNull()?.message)
                } else {
                    app = record
                    headerTitle.text = if (archivePath == null) {
                        "Package details"
                    } else {
                        "APK inspection"
                    }
                    setContent(buildPage(record))
                    restoreScroll()
                }
                updateBusyUi()
            }
        }
        if (!submitted) {
            loading = false
            renderError("The details loader is unavailable.")
            updateBusyUi()
        }
    }

    private fun restoreScroll() {
        val target = pendingScrollY
        if (target <= 0) return
        pendingScrollY = 0
        scrollView?.post { scrollView?.scrollTo(0, target) }
    }

    private fun renderLoading() {
        scrollView = null
        actionButtons.clear()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(24f), dp(24f), dp(24f))
        }
        column.addView(ProgressBar(this).apply {
            isIndeterminate = true
            contentDescription = "Loading package details"
        }, LinearLayout.LayoutParams(dp(36f), dp(36f)))
        column.addView(label(this, "Loading package details", 16f,
            HarborPalette.text, true, Gravity.CENTER).apply {
            setPadding(0, dp(14f), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        column.addView(label(this, "Reading package information from Android.", 13f,
            HarborPalette.muted, gravity = Gravity.CENTER).apply {
            setPadding(0, dp(6f), 0, 0)
        })
        setContent(column)
    }

    private fun renderError(detail: String?) {
        scrollView = null
        actionButtons.clear()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(24f), dp(24f), dp(24f))
        }
        column.addView(label(this, "Package details are no longer available.", 16f,
            HarborPalette.text, true, Gravity.CENTER).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        column.addView(label(
            this,
            detail ?: if (archivePath != null) {
                "The selected APK could not be read."
            } else {
                "The package may have been uninstalled."
            },
            13f, HarborPalette.muted, gravity = Gravity.CENTER
        ).apply { setPadding(0, dp(6f), 0, 0) })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(16f), 0, 0)
        }
        buttons.addView(actionButton(this, "Retry", active = true) { loadDetails() }.apply {
            contentDescription = "Retry loading package details"
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6f) })
        buttons.addView(actionButton(this, "Back to Apps") { finish() }.apply {
            contentDescription = "Back to apps"
        })
        column.addView(buttons)
        setContent(column)
    }

    private fun buildPage(record: AppRecord): View {
        actionButtons.clear()
        val scroll = ScrollView(this).apply {
            hideScrollbars()
            isFillViewport = true
        }
        scrollView = scroll
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2f), 0, dp(18f))
        }
        body.addView(identityCard(record))
        if (archivePath != null) {
            section(body, "INSTALL FROM FILE") {
                addView(label(this@DetailsActivity,
                    "The APK will be passed to Android's package installer. Android may ask you to confirm the install.",
                    12f, HarborPalette.muted))
                val install = actionButton(this@DetailsActivity, "Install APK", active = true) {
                    installArchive()
                }.apply {
                    contentDescription = "Install this APK"
                    setPadding(dp(19f), dp(12f), dp(19f), dp(12f))
                }
                actionButtons.add(install)
                addView(install, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12f) })
            }
        } else {
            section(body, "PACKAGE ACTIONS") {
                val actions = LinearLayout(this@DetailsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val open = actionButton(this@DetailsActivity, "Open") {
                    openApplication(record.packageName)
                }.apply { contentDescription = "Open " + record.label }
                val info = actionButton(this@DetailsActivity, "Android info") {
                    openSystemDetails(record.packageName)
                }.apply { contentDescription = "Open Android app settings" }
                actionButtons.add(open)
                actionButtons.add(info)
                actions.addView(open, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(5f) })
                actions.addView(info, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = dp(5f) })
                addView(actions)
                val rootActions = LinearLayout(this@DetailsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8f), 0, 0)
                }
                val forceStop = actionButton(this@DetailsActivity, "Force stop · root") {
                    rootAction(record, "Force stop", "am force-stop --user 0")
                }.apply { contentDescription = "Force stop with root" }
                val toggleEnabled = actionButton(this@DetailsActivity,
                    if (record.enabled) "Disable · root" else "Enable · root") {
                    rootAction(record, if (record.enabled) "Disable" else "Enable",
                        if (record.enabled) "pm disable-user --user 0" else "pm enable")
                }.apply {
                    contentDescription =
                        if (record.enabled) "Disable with root" else "Enable with root"
                }
                actionButtons.add(forceStop)
                actionButtons.add(toggleEnabled)
                rootActions.addView(forceStop, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(5f) })
                rootActions.addView(toggleEnabled, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = dp(5f) })
                addView(rootActions)
            }
        }
        section(body, "OVERVIEW") {
            infoRow("Package", record.packageName)
            infoRow("Version", record.versionName + " (" + record.versionCode + ")")
            infoRow("Category", if (record.system) "System app" else "User app")
            infoRow("State", if (record.enabled) "Enabled" else "Disabled")
            infoRow("First installed", dateText(record.firstInstallTime))
            infoRow("Last updated", dateText(record.lastUpdateTime))
            infoRow("Base APK", record.sourceApk ?: "Not available")
            infoRow("Split APKs", record.splitApks.size.toString())
        }
        section(body, "REQUESTED PERMISSIONS · " + record.permissions.size) {
            if (record.permissions.isEmpty()) addView(label(this@DetailsActivity, "No permissions declared.", 12f, HarborPalette.muted))
            record.permissions.forEach { permission ->
                val color = when {
                    permission.dangerous && permission.granted -> HarborPalette.warning
                    permission.granted -> HarborPalette.accent
                    else -> HarborPalette.muted
                }
                infoRow(
                    permission.name.substringAfterLast('.'),
                    (if (permission.granted) "Granted" else "Not granted") +
                        (if (permission.dangerous) " · dangerous" else ""),
                    color
                )
            }
        }
        section(body, "COMPONENTS · " + record.components.size) {
            if (record.components.isEmpty()) addView(label(this@DetailsActivity, "No components returned by Android.", 12f, HarborPalette.muted))
            record.components.forEach { component ->
                val state = if (component.enabled) "Enabled" else "Disabled"
                infoRow(component.type + " · " + component.name.substringAfterLast('.'),
                    state + (if (component.exported) " · exported" else " · private"))
            }
        }
        scroll.addView(body)
        return scroll
    }

    private fun identityCard(record: AppRecord): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(HarborPalette.surface, dp(12f).toFloat())
            setPaddingRelative(dp(14f), dp(14f), dp(14f), dp(14f))
        }
        card.addView(ImageView(this).apply {
            setImageDrawable(record.icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(13f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        text.addView(label(this, record.label, 18f, HarborPalette.text, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        text.addView(label(this, record.packageName, 13f, HarborPalette.muted).apply {
            setPadding(0, dp(5f), 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        text.addView(label(this, (if (record.system) "SYSTEM" else "USER") +
            "  ·  " + (if (record.enabled) "ENABLED" else "DISABLED"), 10f, HarborPalette.accent, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(9f), 0, 0)
        })
        card.addView(text)
        return card
    }

    private fun section(parent: LinearLayout, title: String, fill: LinearLayout.() -> Unit) {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(1f), dp(8f), dp(1f), 0)
            addView(label(this@DetailsActivity, title, 13f, HarborPalette.accent, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, 0)
            fill()
        }
        parent.addView(section, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12f) })
    }

    private fun LinearLayout.infoRow(title: String, value: String, color: Int = HarborPalette.muted) {
        val row = LinearLayout(this@DetailsActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(10f), 0, dp(10f))
        }
        row.addView(label(this@DetailsActivity, title, 13f, HarborPalette.text, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(0, 0, dp(8f), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f))
        row.addView(label(this@DetailsActivity, value, 13f, color).apply {
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f))
        addView(row)
        addView(View(this@DetailsActivity).apply { setBackgroundColor(HarborPalette.border) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)))
    }

    private fun showActions(record: AppRecord) {
        if (busy || loading) {
            toast("Wait for the current operation to finish.")
            return
        }
        val items = if (archivePath == null) arrayOf("Open application", "Android app settings", "Clear app data · root", "Uninstall for user · root")
        else arrayOf("Install this APK")
        AlertDialog.Builder(this)
            .setTitle(record.label)
            .setItems(items) { _, which ->
                if (archivePath != null) {
                    installArchive()
                } else when (which) {
                    0 -> openApplication(record.packageName)
                    1 -> openSystemDetails(record.packageName)
                    2 -> rootAction(record, "Clear app data", "pm clear")
                    3 -> rootAction(record, "Uninstall for user 0", "pm uninstall --user 0", closeAfter = true)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openApplication(packageName: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) toast("This package has no launch activity.")
        else runCatching { startActivity(launch) }.onFailure { toast("Could not open this app.") }
    }

    private fun openSystemDetails(packageName: String) {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + packageName)))
        }.onFailure { toast("Android app settings are unavailable.") }
    }

    private fun rootAction(record: AppRecord, title: String, prefix: String, closeAfter: Boolean = false) {
        if (busy || loading) {
            toast("Wait for the current operation to finish.")
            return
        }
        val safePackage = RootController.safePackages(listOf(record.packageName)).firstOrNull()
        if (safePackage == null) {
            toast("Invalid package name.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(title + " · root")
            .setMessage("This operation requires root access and can affect the app or its data. Continue?")
            .setPositiveButton("Continue") { _, _ ->
                if (!beginBusy()) return@setPositiveButton
                val submitted = safeExecute {
                    val result = RootController.run(prefix + " " + safePackage)
                    runOnUiThread {
                        endBusy()
                        if (isDestroyed || isFinishing) return@runOnUiThread
                        AlertDialog.Builder(this@DetailsActivity)
                            .setTitle(if (result.success) "Operation finished" else "Operation failed")
                            .setMessage(result.output.take(3000))
                            .setPositiveButton("OK") { _, _ ->
                                if (closeAfter && result.success) {
                                    finish()
                                } else {
                                    // Reload so enabled state and actions
                                    // reflect the operation result.
                                    pendingScrollY = scrollView?.scrollY ?: 0
                                    loadDetails()
                                }
                            }
                            .show()
                    }
                }
                if (!submitted) endBusy()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun installArchive() {
        if (busy || loading) {
            toast("Wait for the current operation to finish.")
            return
        }
        val file = archivePath?.let(::File)
        if (file == null || !file.isFile) {
            toast("The selected APK file is no longer available.")
            return
        }
        if (!beginBusy()) return
        val submitted = safeExecute {
            val outcome = runCatching {
                val installer = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setSize(file.length())
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, file.length()).use { output ->
                        FileInputStream(file).use { input -> input.copyTo(output) }
                        session.fsync(output)
                    }
                    val callback = Intent(this, InstallStatusReceiver::class.java)
                        .setAction(InstallStatusReceiver.ACTION_INSTALL_STATUS)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(this, sessionId, callback, flags)
                    session.commit(pending.intentSender)
                }
                "Install request sent to Android."
            }.getOrElse { it.message ?: "Unable to start APK installation." }
            runOnUiThread {
                endBusy()
                if (!isDestroyed && !isFinishing) {
                    Toast.makeText(this@DetailsActivity, outcome, Toast.LENGTH_LONG).show()
                }
            }
        }
        if (!submitted) endBusy()
    }

    private fun beginBusy(): Boolean {
        if (busy) {
            toast("That operation is already running.")
            return false
        }
        busy = true
        updateBusyUi()
        return true
    }

    private fun endBusy() {
        busy = false
        updateBusyUi()
    }

    private fun updateBusyUi() {
        if (!::headerProgress.isInitialized) return
        headerProgress.visibility = if (busy || loading) View.VISIBLE else View.GONE
        val actionsEnabled = !busy && !loading && app != null
        overflowButton.isEnabled = actionsEnabled
        overflowButton.alpha = if (actionsEnabled) 1f else 0.45f
        actionButtons.forEach { button ->
            button.isEnabled = !busy && !loading
            button.alpha = if (button.isEnabled) 1f else 0.45f
        }
    }

    private fun safeExecute(task: () -> Unit): Boolean = try {
        worker.execute(task)
        true
    } catch (error: RejectedExecutionException) {
        false
    }

    private fun dateText(time: Long): String =
        if (time <= 0L) "Unknown" else DateFormat.getDateTimeInstance(
            DateFormat.MEDIUM,
            DateFormat.SHORT
        ).format(Date(time))

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_PACKAGE = "dev.appharbor.extra.PACKAGE"
        const val EXTRA_ARCHIVE_PATH = "dev.appharbor.extra.ARCHIVE_PATH"
        private const val KEY_PACKAGE = "ui.details.package"
        private const val KEY_ARCHIVE_PATH = "ui.details.archive_path"
        private const val KEY_SCROLL_Y = "ui.details.scroll_y"
    }
}
