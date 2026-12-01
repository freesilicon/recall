package org.freesilicon.recall.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.model.ScreenshotStatus
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.ui.theme.LabelRole
import org.freesilicon.recall.ui.theme.LabelText
import org.freesilicon.recall.ui.theme.LocalStatusColors
import java.io.File
import java.util.Locale

/**
 * Locked Stitch R1-C (Minimal Photos Canvas) in borderless Material 3 Google tonal style:
 * search-first top pill, quiet air-gapped + FreeSched status strip, borderless 8dp filter
 * chips, full-bleed 24dp staggered screenshot tiles with floating tonal match snippet pills.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchHomeScreen(
    query: String,
    results: List<SearchResult>,
    totalIndexedCount: Int,
    indexingProgress: IndexingProgress,
    hardware: HardwareTelemetrySnapshot?,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onQueryChange: (String) -> Unit,
    onResultClick: (SearchResult) -> Unit,
    onOpenBenchmark: () -> Unit,
    onOpenThemePicker: () -> Unit,
    onPickPhotos: () -> Unit,
    onPickFolder: () -> Unit,
) {
    var showImportSheet by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    Scaffold(
        containerColor = scheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showImportSheet = true },
                containerColor = scheme.primaryContainer,
                contentColor = scheme.onPrimaryContainer,
                shape = CircleShape,
            ) {
                Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                LabelText("Import", LabelRole.BUTTON)
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            TopSearchPill(
                query = query,
                onQueryChange = onQueryChange,
                onOpenThemePicker = onOpenThemePicker,
            )

            Spacer(Modifier.height(10.dp))
            StatusAndHardwareRow(
                totalIndexedCount = totalIndexedCount,
                hardware = hardware,
                onOpenBenchmark = onOpenBenchmark,
            )

            Spacer(Modifier.height(10.dp))
            FilterChipsRow(
                activeQuery = query,
                onSelect = onQueryChange,
            )

            if (indexingProgress.isIndexing) {
                Spacer(Modifier.height(10.dp))
                IndexingProgressPill(
                    progress = indexingProgress,
                    onClick = onOpenBenchmark,
                )
            }

            Spacer(Modifier.height(12.dp))
            if (results.isEmpty()) {
                EmptyLibraryCard(
                    hasQuery = query.isNotBlank(),
                    onClearQuery = { onQueryChange("") },
                    onPickPhotos = onPickPhotos,
                    onPickFolder = onPickFolder,
                )
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    verticalItemSpacing = 12.dp,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 92.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(results, key = { it.screenshot.id }) { item ->
                        PhotosMasonryTile(
                            item = item,
                            showScore = query.isNotBlank(),
                            onClick = { onResultClick(item) },
                        )
                    }
                }
            }
        }
    }

    if (showImportSheet) {
        ModalBottomSheet(
            onDismissRequest = { showImportSheet = false },
            containerColor = scheme.surfaceContainerLow,
            contentColor = scheme.onSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(
                    "Import screenshots",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "No gallery permissions required. Imported screenshots stay in 0600 app-private storage.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = {
                        showImportSheet = false
                        onPickPhotos()
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    LabelText("Photo picker", LabelRole.BUTTON)
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = {
                        showImportSheet = false
                        onPickFolder()
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    LabelText("Folder picker (SAF)", LabelRole.BUTTON)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TopSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenThemePicker: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = CircleShape,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 18.dp, end = 6.dp),
        ) {
            Icon(
                Icons.Rounded.Search,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        "Search screenshots",
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onOpenThemePicker) {
                Icon(
                    Icons.Rounded.DarkMode,
                    contentDescription = "Choose theme",
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusAndHardwareRow(
    totalIndexedCount: Int,
    hardware: HardwareTelemetrySnapshot?,
    onOpenBenchmark: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = status.ok.container,
            shape = CircleShape,
            modifier = Modifier.weight(1f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(status.ok.ink),
                )
                Spacer(Modifier.width(8.dp))
                LabelText(
                    text = "air-gapped · 0 perms · $totalIndexedCount",
                    role = LabelRole.META,
                    color = status.ok.onContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val hwTone = if (hardware?.npuAccelerated == true) status.ok else status.neutral
        Surface(
            onClick = onOpenBenchmark,
            color = hwTone.container,
            shape = CircleShape,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Icon(
                    Icons.Rounded.Memory,
                    contentDescription = "Hardware benchmark",
                    tint = if (hardware?.npuAccelerated == true) hwTone.ink else scheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                val label = when {
                    hardware == null -> "freesched"
                    hardware.npuAccelerated -> hardware.vendorName.substringAfter(" ").lowercase(Locale.ROOT)
                    hardware.discoveredDevices.isNotEmpty() -> "edgetpu"
                    else -> "cpu"
                }
                LabelText(
                    text = label,
                    role = LabelRole.META,
                    color = hwTone.onContainer,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FilterChipsRow(
    activeQuery: String,
    onSelect: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val filters = listOf("all", "wifi", "tracking", "receipt", "boarding", "notes")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(filters) { chip ->
            val selected = if (chip == "all") activeQuery.isBlank() else activeQuery.equals(chip, ignoreCase = true)
            Surface(
                onClick = { onSelect(if (chip == "all" || selected) "" else chip) },
                color = if (selected) scheme.primary else scheme.surfaceContainerHigh,
                shape = RoundedCornerShape(8.dp),
            ) {
                LabelText(
                    text = chip,
                    role = LabelRole.CHIP,
                    color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun IndexingProgressPill(
    progress: IndexingProgress,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    Surface(
        onClick = onClick,
        color = status.working.container,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LabelText(
                    "Indexing batch",
                    role = LabelRole.SECTION,
                    color = status.working.onContainer,
                )
                LabelText(
                    "${progress.completedInBatch}/${progress.totalInBatch}",
                    role = LabelRole.META,
                    color = status.working.onContainer,
                )
            }
            Spacer(Modifier.height(6.dp))
            val fraction = if (progress.totalInBatch > 0) {
                progress.completedInBatch.toFloat() / progress.totalInBatch.toFloat()
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                color = status.working.ink,
                trackColor = scheme.surfaceContainerLowest.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun PhotosMasonryTile(
    item: SearchResult,
    showScore: Boolean,
    onClick: () -> Unit,
) {
    val rec = item.screenshot
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val aspect = (rec.width.toFloat() / rec.height.coerceAtLeast(1).toFloat()).coerceIn(0.62f, 1.2f)
    val thumbBitmap = remember(rec.thumbnailPath) {
        val f = File(rec.thumbnailPath)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.surfaceContainer)
            .clickable(onClick = onClick),
    ) {
        if (thumbBitmap != null) {
            Image(
                bitmap = thumbBitmap,
                contentDescription = rec.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scheme.surfaceContainerHigh)
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = rec.displayName.substringBeforeLast('.').replace('_', ' '),
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = rec.ocrText.ifBlank { "Indexed offline" },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (rec.status == ScreenshotStatus.INDEXING) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(status.working.ink),
            )
        }

        // Floating tonal match pill at bottom edge (only when searching or real OCR text exists)
        val snippet = item.matchedSnippet?.takeIf { it.isNotBlank() }
        if (showScore || snippet != null) {
            Surface(
                color = scheme.surfaceContainerLowest.copy(alpha = 0.94f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    if (showScore) {
                        LabelText(
                            text = String.format(Locale.US, "%.0f%% match", item.score * 100f),
                            role = LabelRole.META,
                            color = status.ok.ink,
                        )
                        if (snippet != null) Spacer(Modifier.height(2.dp))
                    }
                    if (snippet != null) {
                        Text(
                            text = snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(
    hasQuery: Boolean,
    onClearQuery: () -> Unit,
    onPickPhotos: () -> Unit,
    onPickFolder: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            Text(
                text = if (hasQuery) "No screenshots match" else "Search screenshots offline",
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (hasQuery) {
                    "Try a different word or clear the search to view your library."
                } else {
                    "Import screenshots with Photo Picker, Share Sheet, or a folder. Everything stays in 0600 app-private storage with zero internet access."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            if (hasQuery) {
                FilledTonalButton(onClick = onClearQuery, shape = CircleShape) {
                    LabelText("Clear search", LabelRole.BUTTON)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onPickPhotos, shape = CircleShape) {
                        LabelText("Pick photos", LabelRole.BUTTON)
                    }
                    TextButton(onClick = onPickFolder, shape = CircleShape) {
                        LabelText("Pick folder", LabelRole.BUTTON, color = scheme.primary)
                    }
                }
            }
        }
    }
}
