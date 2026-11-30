package com.downloader.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil3.compose.AsyncImage
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadStatus
import com.downloader.data.model.PicsumPhoto

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    snackbarHostState: SnackbarHostState,
    beforeDownload: () -> Unit,
    onQueued: (Int) -> Unit,
    viewModel: BrowseViewModel = hiltViewModel(),
) {
    val photos = viewModel.photos.collectAsLazyPagingItems()
    val downloads by viewModel.downloadsByUrl.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) { viewModel.queued.collect(onQueued) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(if (selection.isEmpty()) "Browse" else "${selection.size} selected") },
                navigationIcon = {
                    if (selection.isNotEmpty()) {
                        IconButton(onClick = viewModel::clearSelection) { Icon(Icons.Default.Close, "Clear selection") }
                    }
                },
            )
        },
        bottomBar = {
            if (selection.isNotEmpty()) {
                SelectionBar(
                    count = selection.size,
                    onClear = viewModel::clearSelection,
                    onDownload = {
                        beforeDownload()
                        viewModel.downloadSelected()
                    },
                )
            }
        },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { padding ->
        val refresh = photos.loadState.refresh
        when {
            refresh is LoadState.Loading && photos.itemCount == 0 -> CenteredMessage(Modifier.padding(padding)) {
                CircularProgressIndicator()
            }

            refresh is LoadState.Error && photos.itemCount == 0 -> CenteredMessage(Modifier.padding(padding)) {
                Text("Couldn't load photos. Check your connection.", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Button(onClick = photos::retry) { Text("Try again") }
            }

            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(padding).fillMaxSize().testTag("photo_grid"),
            ) {
                items(photos.itemCount, key = photos.itemKey { it.id }) { index ->
                    val photo = photos[index] ?: return@items
                    PhotoTile(
                        photo = photo,
                        download = downloads[photo.downloadUrl],
                        selected = photo.id in selection,
                        onClick = { viewModel.toggle(photo) },
                    )
                }
                if (photos.loadState.append is LoadState.Loading) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                        }
                    }
                }
                if (photos.loadState.append is LoadState.Error) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton(onClick = photos::retry, modifier = Modifier.fillMaxWidth()) { Text("Couldn't load more · Try again") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
fun PhotoTile(photo: PicsumPhoto, download: Download?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(shape)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clickable(onClick = onClick)
            .testTag("photo_${photo.id}"),
    ) {
        AsyncImage(
            model = photo.thumbnailUrl(),
            contentDescription = "Photo by ${photo.author}",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        Text(
            photo.author,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
                .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
        when (download?.status) {
            DownloadStatus.COMPLETED -> Badge("Saved", Modifier.align(Alignment.TopStart))

            DownloadStatus.QUEUED, DownloadStatus.RUNNING -> Box(
                Modifier.align(Alignment.TopStart).padding(6.dp).size(28.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val progress = download.progress
                if (progress != null) {
                    CircularProgressIndicator(progress = {
                        progress
                    }, color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(20.dp))
                } else {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(20.dp))
                }
            }

            else -> Unit
        }
        SelectionDot(selected, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        modifier = modifier
            .padding(6.dp)
            .background(Color(0xD9146E3C), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun SelectionDot(selected: Boolean, modifier: Modifier) {
    Box(
        modifier
            .padding(6.dp)
            .size(24.dp)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.25f), CircleShape)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onDownload: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (count == 1) "1 photo" else "$count photos",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClear) { Text("Clear") }
            Button(onClick = onDownload, modifier = Modifier.testTag("download_selected")) { Text("Download") }
        }
    }
}
