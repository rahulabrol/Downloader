package com.downloader.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.downloader.core.download.LinkExtractor
import com.downloader.ui.add.AddDownloadsSheet
import com.downloader.ui.browse.BrowseScreen
import com.downloader.ui.downloads.DownloadsScreen
import com.downloader.ui.settings.SettingsScreen
import com.downloader.ui.theme.DownloaderTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object DownloadsRoute

@Serializable data object BrowseRoute

@Serializable data object SettingsRoute

/**
 * The only activity. Also the share target: "Share → Downloader" from another app opens the
 * Add downloads sheet with the shared links filled in.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** Text shared in from another app, waiting to be shown in the Add sheet. */
    private var sharedText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) sharedText = sharedTextOf(intent)
        setContent {
            DownloaderTheme {
                DownloaderAppUi(sharedText = sharedText, onSharedTextConsumed = { sharedText = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedTextOf(intent)?.let { sharedText = it }
    }

    private fun sharedTextOf(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = listOfNotNull(
            intent.getStringExtra(Intent.EXTRA_TEXT),
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
        ).joinToString("\n")
        // Show the links only, one per line, rather than the whole shared message.
        return LinkExtractor.extract(text).joinToString("\n").ifBlank { text }.ifBlank { null }
    }
}

private data class Tab(val route: Any, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(DownloadsRoute, "Downloads", Icons.Default.Download),
    Tab(BrowseRoute, "Browse", Icons.Default.PhotoLibrary),
    Tab(SettingsRoute, "Settings", Icons.Default.Settings),
)

@Composable
fun DownloaderAppUi(sharedText: String?, onSharedTextConsumed: () -> Unit) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val askForPermissions = rememberDownloadPermissionsRequest()
    var addSheetText by remember { mutableStateOf<String?>(null) }

    // A share opens the sheet on the Downloads tab. In an effect, not during composition: on a cold
    // start the NavHost below has not set its graph yet, and navigating then crashes.
    val sheetClosed = addSheetText == null
    LaunchedEffect(sharedText, sheetClosed) {
        if (sharedText != null && sheetClosed) {
            addSheetText = sharedText
            onSharedTextConsumed()
            navController.navigate(DownloadsRoute) { launchSingleTop = true }
        }
    }

    val confirmQueued: (Int) -> Unit = { count ->
        scope.launch { snackbarHostState.showSnackbar(if (count == 1) "Download started" else "Downloading $count files") }
    }

    // Each screen hosts the shared snackbar state in its own scaffold.
    Scaffold(
        bottomBar = {
            val entry by navController.currentBackStackEntryAsState()
            NavigationBar {
                tabs.forEach { tab ->
                    val selected = entry?.destination?.hasRoute(tab.route::class) == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("tab_${tab.label}"),
                    )
                }
            }
        },
    ) { padding ->
        // Only the bottom bar's space: each screen's own top app bar handles the status bar.
        NavHost(navController, startDestination = DownloadsRoute, modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            composable<DownloadsRoute> {
                DownloadsScreen(snackbarHostState = snackbarHostState, onAdd = { addSheetText = "" })
            }
            composable<BrowseRoute> {
                BrowseScreen(snackbarHostState = snackbarHostState, beforeDownload = askForPermissions, onQueued = confirmQueued)
            }
            composable<SettingsRoute> {
                SettingsScreen(snackbarHostState = snackbarHostState)
            }
        }
    }

    addSheetText?.let { text ->
        AddDownloadsSheet(
            initialText = text,
            onDismiss = { addSheetText = null },
            onQueued = { count ->
                addSheetText = null
                askForPermissions()
                confirmQueued(count)
            },
        )
    }
}

/**
 * Returns an action that asks for what downloads need and is not granted yet: notifications on
 * Android 13+, and storage on Android 9 and below (to save into the public Pictures, Movies, Music
 * and Download folders; without it files go to the app's own folder). Called when the user starts
 * a download, so the request has an obvious reason.
 */
@Composable
private fun rememberDownloadPermissionsRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    return remember(context, launcher) {
        {
            val wanted = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            val missing = wanted.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
        }
    }
}
