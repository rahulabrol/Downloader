package com.downloader.ui.add

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloader.core.download.model.Destination
import com.downloader.ui.common.FolderLabels
import kotlinx.coroutines.launch

/**
 * Bottom sheet for adding downloads. [initialText] prefills the links (from a share); [onQueued]
 * gets the number of files queued.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDownloadsSheet(
    initialText: String,
    onDismiss: () -> Unit,
    onQueued: (Int) -> Unit,
    viewModel: AddDownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.pickFolder(it.toString()) }
    }

    LaunchedEffect(initialText) { viewModel.start(initialText) }
    LaunchedEffect(viewModel) {
        viewModel.done.collect { count ->
            sheetState.hide()
            onQueued(count)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AddDownloadsContent(
            state = state,
            onTextChange = viewModel::setText,
            onPaste = {
                scope.launch {
                    val clip: ClipData? = clipboard.getClipEntry()?.clipData
                    val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                    if (pasted.isNotBlank()) {
                        viewModel.setText(listOf(state.text.trimEnd(), pasted).filter { it.isNotBlank() }.joinToString("\n"))
                    }
                }
            },
            onBatchNameChange = viewModel::setBatchName,
            onFileNameChange = viewModel::setFileName,
            onDestinationChange = viewModel::setDestination,
            onPickFolder = { pickFolder.launch(null) },
            onWifiOnlyChange = viewModel::setWifiOnly,
            onCancel = {
                scope.launch {
                    sheetState.hide()
                    onDismiss()
                }
            },
            onSubmit = viewModel::submit,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDownloadsContent(
    state: AddDownloadsState,
    onTextChange: (String) -> Unit,
    onPaste: () -> Unit,
    onBatchNameChange: (String) -> Unit,
    onFileNameChange: (String) -> Unit,
    onDestinationChange: (Destination) -> Unit,
    onPickFolder: () -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding()
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Add downloads", style = MaterialTheme.typography.titleLarge)

        OutlinedTextField(
            value = state.text,
            onValueChange = onTextChange,
            label = { Text("Links") },
            placeholder = { Text("https://example.org/report.pdf") },
            supportingText = { Text(AddDownloadsLogic.linksSummary(state.links.size)) },
            trailingIcon = { IconButton(onClick = onPaste) { Icon(Icons.Default.ContentPaste, "Paste") } },
            minLines = 3,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().testTag("links_field"),
        )

        if (state.links.size == 1) {
            OutlinedTextField(
                value = state.fileName,
                onValueChange = onFileNameChange,
                label = { Text("File name (optional)") },
                placeholder = { Text("Taken from the download") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (state.links.size > 1) {
            OutlinedTextField(
                value = state.batchName,
                onValueChange = onBatchNameChange,
                label = { Text("Batch name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("batch_name_field"),
            )
        }

        Text("Save to", style = MaterialTheme.typography.labelLarge)
        val options = listOf("By type", "Download", "Folder", "App")
        val selectedIndex = when (state.destination) {
            Destination.ByFileType -> 0
            Destination.Downloads -> 1
            is Destination.Folder -> 2
            Destination.AppStorage -> 3
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = index == selectedIndex,
                    onClick = {
                        when (index) {
                            0 -> onDestinationChange(Destination.ByFileType)
                            1 -> onDestinationChange(Destination.Downloads)
                            2 -> onPickFolder()
                            else -> onDestinationChange(Destination.AppStorage)
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
        Text(
            FolderLabels.describe(state.destination),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Only on Wi-Fi", style = MaterialTheme.typography.bodyLarge)
                if (state.wifiOnlyEverywhere) {
                    Text(
                        "On for all downloads in Settings",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = state.wifiOnly || state.wifiOnlyEverywhere,
                onCheckedChange = onWifiOnlyChange,
                enabled = !state.wifiOnlyEverywhere,
            )
        }

        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onSubmit, enabled = state.canSubmit, modifier = Modifier.testTag("submit_button")) {
                Text(AddDownloadsLogic.submitLabel(state.links.size))
            }
        }
    }
}
