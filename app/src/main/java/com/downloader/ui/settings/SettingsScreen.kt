package com.downloader.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloader.BuildConfig
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.SchedulingConfig
import com.downloader.ui.common.FolderLabels
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(snackbarHostState: SnackbarHostState, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.setDestination(Destination.Folder(it.toString())) }
    }
    var notificationsOn by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        // Re-read when coming back from the system settings page.
        notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) { viewModel.errors.collect { snackbarHostState.showSnackbar(it) } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = { TopAppBar(title = { Text("Settings") }) },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { padding ->
        SettingsContent(
            state = state,
            notificationsOn = notificationsOn,
            onDestination = { destination ->
                if (destination is Destination.Folder) pickFolder.launch(null) else viewModel.setDestination(destination)
            },
            onMaxConcurrent = viewModel::setMaxConcurrent,
            onWifiOnly = viewModel::setWifiOnly,
            onWaitBattery = viewModel::setWaitWhileBatteryLow,
            onOpenNotificationSettings = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
                }
                context.startActivity(intent)
            },
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun SettingsContent(
    state: SettingsUiState,
    notificationsOn: Boolean,
    onDestination: (Destination) -> Unit,
    onMaxConcurrent: (Int) -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onWaitBattery: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SectionTitle("Save new downloads to")
        Column(Modifier.selectableGroup()) {
            val folder = state.destination as? Destination.Folder
            DestinationOption(
                "By file type",
                "Pictures, Movies, Music or Download, each in a Downloader folder",
                state.destination == Destination.ByFileType,
            ) { onDestination(Destination.ByFileType) }
            DestinationOption(
                "Download folder",
                "Everything in Download/Downloader",
                state.destination == Destination.Downloads,
            ) { onDestination(Destination.Downloads) }
            DestinationOption(
                "A folder I choose",
                folder?.let { FolderLabels.folderName(it.treeUri) + " · tap to change" } ?: "Pick any folder, including an SD card",
                folder != null,
            ) { onDestination(Destination.Folder("")) }
            DestinationOption(
                "App storage only",
                "Private to this app and removed when it is uninstalled",
                state.destination == Destination.AppStorage,
            ) { onDestination(Destination.AppStorage) }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Downloading")
        ConcurrencySlider(state.scheduling.maxConcurrent, onMaxConcurrent)
        SwitchRow(
            "Only on Wi-Fi",
            "Downloads wait for Wi-Fi and pause when you switch to mobile data",
            state.scheduling.wifiOnly,
            onWifiOnly,
        )
        SwitchRow(
            "Wait while battery is low",
            "Pauses downloads until the battery is no longer low",
            state.scheduling.waitWhileBatteryLow,
            onWaitBattery,
        )
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        SectionTitle("Notifications")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (notificationsOn) "Notifications are on" else "Notifications are off", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (notificationsOn) {
                        "Progress, Pause and Cancel, and a notice when downloads finish"
                    } else {
                        "Downloads still work, but you won't see progress or finished notices"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onOpenNotificationSettings) { Text(if (notificationsOn) "Manage" else "Turn on") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))

        SectionTitle("About")
        Text(
            "Downloader ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun DestinationOption(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = checked, onClick = { onChange(!checked) }, role = Role.Switch)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ConcurrencySlider(value: Int, onChange: (Int) -> Unit) {
    val range = SchedulingConfig.ALLOWED_MAX_CONCURRENT
    // Local while dragging; saved when the finger lifts.
    var dragging by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Downloads at once: ${dragging.roundToInt()}", style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = dragging,
            onValueChange = { dragging = it },
            onValueChangeFinished = { onChange(dragging.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = range.last - range.first - 1,
        )
        Text(
            "More at once can finish a batch sooner on a fast connection",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
