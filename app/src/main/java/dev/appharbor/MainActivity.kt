package dev.appharbor

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.appharbor.ui.AppHarborApp
import dev.appharbor.ui.theme.AppHarborTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: AppHarborViewModel by viewModels()
    private var hasResumedOnce = false

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                viewModel.importCancelled()
            } else {
                viewModel.importApk(uri)
            }
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri == null) {
                viewModel.exportCancelled()
            } else {
                viewModel.completeExport(uri)
            }
        }

    private val installReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != InstallStatusReceiver.ACTION_FEEDBACK) return
            viewModel.onInstallFeedback(
                success = intent.getBooleanExtra(
                    InstallStatusReceiver.EXTRA_SUCCESS,
                    false
                ),
                message = intent.getStringExtra(InstallStatusReceiver.EXTRA_MESSAGE)
                    ?: "Install finished.",
                timestamp = intent.getLongExtra(
                    InstallStatusReceiver.EXTRA_TIMESTAMP,
                    0L
                ),
                feedbackId = intent.getLongExtra(
                    InstallStatusReceiver.EXTRA_FEEDBACK_ID,
                    0L
                )
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreState(savedInstanceState)
        registerInstallReceiver()
        collectEffects()

        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (state.settings.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
            }

            val snackbarHostState = remember { SnackbarHostState() }
            LaunchedEffect(snackbarHostState) {
                viewModel.messages.collect { message ->
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        message = message,
                        duration = SnackbarDuration.Long
                    )
                }
            }

            BackHandler(
                enabled = state.dialog != null ||
                    state.route != AppRoute.Main ||
                    state.selectionMode ||
                    state.selectedPackages.isNotEmpty() ||
                    state.tab != AppTab.APPS
            ) {
                handleBack()
            }

            AppHarborTheme(
                themeMode = state.settings.themeMode,
                dynamicColor = state.settings.dynamicColor
            ) {
                AppHarborApp(
                    state = state,
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState,
                    onCopy = ::copyText
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume(refresh = hasResumedOnce)
        hasResumedOnce = true
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(installReceiver) }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = viewModel.state.value
        outState.putString(KEY_TAB, state.tab.name)
        outState.putString(KEY_FILTER, state.filter.name)
        outState.putString(KEY_QUERY, state.query)
        outState.putBoolean(KEY_SELECTION_MODE, state.selectionMode)
        outState.putStringArrayList(
            KEY_SELECTED_PACKAGES,
            ArrayList(state.selectedPackages)
        )
        when (val route = state.route) {
            AppRoute.Main -> outState.putString(KEY_ROUTE_TYPE, ROUTE_MAIN)
            is AppRoute.PackageDetails -> {
                outState.putString(KEY_ROUTE_TYPE, ROUTE_PACKAGE)
                outState.putString(KEY_ROUTE_VALUE, route.packageName)
            }
            is AppRoute.ArchiveDetails -> {
                outState.putString(KEY_ROUTE_TYPE, ROUTE_ARCHIVE)
                outState.putString(KEY_ROUTE_VALUE, route.path)
            }
        }
    }

    private fun restoreState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            viewModel.markRestored()
            return
        }
        val tab = runCatching {
            AppTab.valueOf(savedInstanceState.getString(KEY_TAB) ?: "")
        }.getOrDefault(AppTab.APPS)
        val filter = runCatching {
            UiFilter.valueOf(savedInstanceState.getString(KEY_FILTER) ?: "")
        }.getOrDefault(UiFilter.ALL)
        val route = when (savedInstanceState.getString(KEY_ROUTE_TYPE)) {
            ROUTE_PACKAGE -> savedInstanceState.getString(KEY_ROUTE_VALUE)
                ?.let(AppRoute::PackageDetails)
                ?: AppRoute.Main
            ROUTE_ARCHIVE -> savedInstanceState.getString(KEY_ROUTE_VALUE)
                ?.let(AppRoute::ArchiveDetails)
                ?: AppRoute.Main
            else -> AppRoute.Main
        }
        viewModel.restore(
            tab = tab,
            filter = filter,
            query = savedInstanceState.getString(KEY_QUERY).orEmpty(),
            selectionMode = savedInstanceState.getBoolean(KEY_SELECTION_MODE),
            selectedPackages = savedInstanceState
                .getStringArrayList(KEY_SELECTED_PACKAGES)
                .orEmpty(),
            route = route
        )
    }

    private fun collectEffects() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.effects.collect { effect ->
                    when (effect) {
                        is AppEffect.Message -> Unit
                        is AppEffect.OpenApp -> openApp(effect.packageName)
                        is AppEffect.OpenAppSettings ->
                            openAppSettings(effect.packageName)
                        AppEffect.PickApk -> runCatching {
                            importLauncher.launch(
                                arrayOf(
                                    "application/vnd.android.package-archive",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        }.onFailure {
                            viewModel.importCancelled()
                            viewModel.message(
                                "No file picker is available on this device."
                            )
                        }
                        AppEffect.CreateExport -> runCatching {
                            exportLauncher.launch("appharbor-apks.zip")
                        }.onFailure {
                            viewModel.exportCancelled()
                            viewModel.message(
                                "No file picker is available on this device."
                            )
                        }
                    }
                }
            }
        }
    }

    private fun handleBack() {
        val state = viewModel.state.value
        when {
            state.dialog != null -> viewModel.dismissDialog()
            state.route != AppRoute.Main -> viewModel.closeDetails()
            state.selectionMode || state.selectedPackages.isNotEmpty() ->
                viewModel.clearSelection()
            state.tab != AppTab.APPS -> viewModel.selectTab(AppTab.APPS)
            else -> finish()
        }
    }

    private fun openApp(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            viewModel.message("This app has no launchable screen.")
            return
        }
        runCatching { startActivity(intent) }
            .onFailure { viewModel.message("Could not open this app.") }
    }

    private fun openAppSettings(packageName: String) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }
            .onFailure { viewModel.message("Could not open Android app settings.") }
    }

    private fun copyText(label: String, value: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        viewModel.message("$label copied.")
    }

    private fun registerInstallReceiver() {
        val filter = IntentFilter(InstallStatusReceiver.ACTION_FEEDBACK)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(installReceiver, filter)
        }
    }

    private companion object {
        const val KEY_TAB = "tab"
        const val KEY_FILTER = "filter"
        const val KEY_QUERY = "query"
        const val KEY_SELECTION_MODE = "selection_mode"
        const val KEY_SELECTED_PACKAGES = "selected_packages"
        const val KEY_ROUTE_TYPE = "route_type"
        const val KEY_ROUTE_VALUE = "route_value"
        const val ROUTE_MAIN = "main"
        const val ROUTE_PACKAGE = "package"
        const val ROUTE_ARCHIVE = "archive"
    }
}
