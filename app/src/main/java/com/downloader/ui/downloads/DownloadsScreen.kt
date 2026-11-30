package com.downloader.ui.downloads

import android.content.ActivityNotFoundException
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloader.core.download.FileIntents
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import com.downloader.ui.theme.LocalCategoryColors
import kotlinx.coroutines.launch

/** Callbacks from the Downloads screen, so the content can be shown with any state (previews, tests). */
interface DownloadsActions {
    fun onStatusFilter(filter: StatusFilter)
    fun onCategoryFilter(category: DownloadCategory?)
    fun onRowAction(download: Download)
    fun onOpen(download: Download)
    fun onDismiss(download: Download)
    fun onToggleSelection(download: Download)
    fun onSelectAll()
    fun onClearSelection()
    fun onPauseSelected()
    fun onResumeSelected()
    fun onRemoveSelected(deleteFiles: Boolean)
    fun onBatchPauseResume(card: BatchCard)
    fun onBatchCancel(card: BatchCard)
    fun onAdd()
}

@Composable
fun DownloadsScreen(snackbarHostState: SnackbarHostState, onAdd: () -> Unit, viewModel: DownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val actions = remember(viewModel) {
        object : DownloadsActions {
            override fun onStatusFilter(filter: StatusFilter) = viewModel.setStatusFilter(filter)
            override fun onCategoryFilter(category: DownloadCategory?) = viewModel.setCategoryFilter(category)
            override fun onRowAction(download: Download) = when (download.status) {
                DownloadStatus.RUNNING -> viewModel.pause(download)
                DownloadStatus.PAUSED -> viewModel.resume(download)
                DownloadStatus.QUEUED -> viewModel.cancel(download)
                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> viewModel.retry(download)
                DownloadStatus.COMPLETED -> onOpen(download)
            }

            override fun onOpen(download: Download) {
                val uri = download.destinationUri ?: return
                try {
                    context.startActivity(FileIntents.view(context, uri, download.mimeType))
                } catch (e: ActivityNotFoundException) {
                    scope.launch { snackbarHostState.showSnackbar("No app on this phone can open ${download.fileName}") }
                } catch (e: IllegalArgumentException) {
                    scope.launch { snackbarHostState.showSnackbar("The file is no longer there") }
                }
            }

            override fun onDismiss(download: Download) {
                viewModel.dismiss(download)
                val verb = if (DownloadsLogic.isActive(download)) "Cancelled" else "Removed"
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = "$verb ${download.fileName ?: "download"}",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.undoDismiss(download)
                }
            }

            override fun onToggleSelection(download: Download) = viewModel.toggleSelection(download)
            override fun onSelectAll() = viewModel.selectAll()
            override fun onClearSelection() = viewModel.clearSelection()
            override fun onPauseSelected() = viewModel.pauseSelected()
            override fun onResumeSelected() = viewModel.resumeSelected()
            override fun onRemoveSelected(deleteFiles: Boolean) = viewModel.removeSelected(deleteFiles)
            override fun onBatchPauseResume(card: BatchCard) =
                if (card.paused) viewModel.resumeBatch(card.group) else viewModel.pauseBatch(card.group)
            override fun onBatchCancel(card: BatchCard) = viewModel.cancelBatch(card.group)
            override fun onAdd() = onAdd()
        }
    }
    DownloadsContent(state, actions, snackbarHost = { SnackbarHost(snackbarHostState) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsContent(state: DownloadsUiState, actions: DownloadsActions, snackbarHost: @Composable () -> Unit = {}) {
    var confirmRemove by remember { mutableStateOf(false) }
    var batchToCancel by remember { mutableStateOf<BatchCard?>(null) }

    Scaffold(
        // Hosted here rather than app-wide so the Add button moves up above a snackbar.
        snackbarHost = snackbarHost,
        topBar = {
            if (state.selecting) {
                TopAppBar(
                    title = { Text("${state.selection.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = actions::onClearSelection) { Icon(Icons.Default.Close, "Clear selection") }
                    },
                    actions = {
                        IconButton(onClick = actions::onSelectAll) { Icon(Icons.Default.SelectAll, "Select all") }
                        IconButton(onClick = actions::onPauseSelected) { Icon(Icons.Default.Pause, "Pause selected") }
                        IconButton(onClick = actions::onResumeSelected) { Icon(Icons.Default.PlayArrow, "Resume selected") }
                        IconButton(onClick = { confirmRemove = true }) { Icon(Icons.Default.Delete, "Remove selected") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(title = { Text("Downloads") })
            }
        },
        floatingActionButton = {
            AnimatedVisibility(visible = !state.selecting) {
                ExtendedFloatingActionButton(
                    onClick = actions::onAdd,
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Add") },
                    modifier = Modifier.testTag("add_button"),
                )
            }
        },
        // The app scaffold already handles the navigation bar inset.
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            FilterRow(state, actions)
            when {
                state.loading -> Unit

                state.items.isEmpty() && state.batches.isEmpty() -> EmptyState(state.filter)

                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("downloads_list"),
                ) {
                    items(state.batches, key = { "batch-${it.group.id}" }) { card ->
                        BatchCardView(card, onPauseResume = { actions.onBatchPauseResume(card) }, onCancel = { batchToCancel = card })
                    }
                    items(state.items, key = { it.id }) { download ->
                        SwipeableRow(
                            download = download,
                            selected = download.id in state.selection,
                            selecting = state.selecting,
                            actions = actions,
                        )
                    }
                }
            }
        }
    }

    if (confirmRemove) {
        RemoveDialog(
            count = state.selection.size,
            onConfirm = { deleteFiles ->
                confirmRemove = false
                actions.onRemoveSelected(deleteFiles)
            },
            onDismiss = { confirmRemove = false },
        )
    }
    batchToCancel?.let { card ->
        AlertDialog(
            onDismissRequest = { batchToCancel = null },
            title = { Text("Cancel ${card.group.name}?") },
            text = { Text("Files that haven't finished will stop and their partial data is deleted. Finished files stay.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onBatchCancel(card)
                    batchToCancel = null
                }) { Text("Cancel batch") }
            },
            dismissButton = { TextButton(onClick = { batchToCancel = null }) { Text("Keep downloading") } },
        )
    }
}

@Composable
private fun FilterRow(state: DownloadsUiState, actions: DownloadsActions) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(StatusFilter.entries) { filter ->
            FilterChip(
                selected = state.filter.status == filter,
                onClick = { actions.onStatusFilter(filter) },
                label = { Text("${filter.label} ${state.counts[filter] ?: 0}") },
                modifier = Modifier.testTag("filter_${filter.name}"),
            )
        }
        if (state.categories.size > 1) {
            items(state.categories) { category ->
                val selected = state.filter.category == category
                FilterChip(
                    selected = selected,
                    onClick = { actions.onCategoryFilter(if (selected) null else category) },
                    label = { Text(DownloadsLogic.categoryChipLabel(category)) },
                )
            }
        }
    }
}

@Composable
private fun EmptyState(filter: DownloadsFilter) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.Download, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        val all = filter.status == StatusFilter.ALL && filter.category == null
        Text(
            if (all) "No downloads yet" else "Nothing here",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (all) {
                "Tap Add to paste links, share a link to Downloader from another app, or pick photos in Browse."
            } else {
                "No downloads match this filter."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BatchCardView(card: BatchCard, onPauseResume: () -> Unit, onCancel: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("batch_${card.group.id}"),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.group.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(DownloadsLogic.batchLine(card), style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onPauseResume) {
                    if (card.paused) Icon(Icons.Default.PlayArrow, "Resume batch") else Icon(Icons.Default.Pause, "Pause batch")
                }
                IconButton(onClick = onCancel) { Icon(Icons.Default.Close, "Cancel batch") }
            }
            LinearProgressIndicator(
                progress = { card.group.progress },
                modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRow(download: Download, selected: Boolean, selecting: Boolean, actions: DownloadsActions) {
    // Deliberately not rememberSwipeToDismissBoxState(): that one is saveable, and LazyColumn keeps
    // saved state per key, so a row brought back by Undo would come back "dismissed" and fire again.
    val swipeState = remember(download.id) {
        SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positionalThreshold = { distance -> distance * 0.4f })
    }
    SwipeToDismissBox(
        state = swipeState,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = !selecting,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) actions.onDismiss(download) },
        backgroundContent = {
            val label = if (DownloadsLogic.isActive(download)) "Cancel" else "Remove"
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(label, color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        DownloadRow(download, selected, selecting, actions)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadRow(download: Download, selected: Boolean, selecting: Boolean, actions: DownloadsActions) {
    val container = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = {
                    when {
                        selecting -> actions.onToggleSelection(download)
                        download.status == DownloadStatus.COMPLETED -> actions.onOpen(download)
                    }
                },
                onLongClick = { actions.onToggleSelection(download) },
            )
            .testTag("row_${download.id}"),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(download, selected)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    download.fileName ?: download.url.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    DownloadsLogic.statusLine(download),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (download.status == DownloadStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ProgressLine(download)
            }
            if (!selecting) RowAction(download, actions)
        }
    }
}

@Composable
private fun ProgressLine(download: Download) {
    val progress = download.progress
    val modifier = Modifier.fillMaxWidth().padding(top = 6.dp, end = 8.dp)
    when (download.status) {
        DownloadStatus.RUNNING ->
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, modifier = modifier)
            } else {
                LinearProgressIndicator(modifier = modifier)
            }

        DownloadStatus.PAUSED -> LinearProgressIndicator(
            progress = { progress ?: 0f },
            modifier = modifier,
            color = MaterialTheme.colorScheme.outline,
        )

        else -> Unit
    }
}

@Composable
private fun RowAction(download: Download, actions: DownloadsActions) {
    val (icon, label) = when (download.status) {
        DownloadStatus.RUNNING -> Icons.Default.Pause to "Pause"
        DownloadStatus.PAUSED -> Icons.Default.PlayArrow to "Resume"
        DownloadStatus.QUEUED -> Icons.Default.Close to "Cancel"
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> Icons.Default.Refresh to "Retry"
        DownloadStatus.COMPLETED -> Icons.AutoMirrored.Filled.OpenInNew to "Open"
    }
    IconButton(onClick = { actions.onRowAction(download) }, modifier = Modifier.testTag("action_${download.id}")) {
        Icon(icon, "$label ${download.fileName ?: ""}".trim())
    }
}

@Composable
private fun TypeBadge(download: Download, selected: Boolean) {
    val color = if (selected) MaterialTheme.colorScheme.primary else LocalCategoryColors.current.of(download.category)
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text(DownloadsLogic.badgeText(download), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RemoveDialog(count: Int, onConfirm: (deleteFiles: Boolean) -> Unit, onDismiss: () -> Unit) {
    var deleteFiles by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Remove 1 download?" else "Remove $count downloads?") },
        text = {
            Column {
                Text("They disappear from this list. Unfinished ones are cancelled.")
                // The whole row toggles, so tapping the label works too.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .toggleable(value = deleteFiles, role = Role.Checkbox, onValueChange = { deleteFiles = it }),
                ) {
                    Checkbox(checked = deleteFiles, onCheckedChange = null)
                    Text("Also delete the saved files")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(deleteFiles) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep") } },
    )
}
