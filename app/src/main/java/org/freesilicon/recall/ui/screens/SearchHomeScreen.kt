package org.freesilicon.recall.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.model.ScreenshotStatus
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.ui.theme.RecallColors
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchHomeScreen(
    query: String,
    results: List<SearchResult>,
    totalIndexedCount: Int,
    indexingProgress: IndexingProgress,
    hardware: HardwareTelemetrySnapshot?,
    onQueryChange: (String) -> Unit,
    onResultClick: (SearchResult) -> Unit,
    onOpenBenchmark: () -> Unit,
    onPickPhotos: () -> Unit,
    onPickFolder: () -> Unit,
) {
    var showImportSheet by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = RecallColors.Bg,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showImportSheet = true },
                containerColor = RecallColors.Cyan,
                contentColor = Color(0xFF05131E),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import", fontWeight = FontWeight.Bold)
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            TopHeaderRow(
                hardware = hardware,
                onOpenBenchmark = onOpenBenchmark,
            )

            Spacer(Modifier.height(10.dp))
            PrivacyBadgeRow(totalIndexedCount = totalIndexedCount)

            Spacer(Modifier.height(12.dp))
            SearchBarField(
                query = query,
                onQueryChange = onQueryChange,
            )

            Spacer(Modifier.height(8.dp))
            QuickQueryPills(
                activeQuery = query,
                onSelect = onQueryChange,
            )

            if (indexingProgress.isIndexing) {
                Spacer(Modifier.height(8.dp))
                IndexingBanner(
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
                    verticalItemSpacing = 10.dp,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 88.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(results, key = { it.screenshot.id }) { item ->
                        ScreenshotMasonryCard(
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
            containerColor = RecallColors.Surface,
            contentColor = RecallColors.TextPrimary,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(
                    "Import Screenshots Offline",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = RecallColors.TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Zero gallery permissions required. Photos stay inside 0600 app-private storage.",
                    fontSize = 13.sp,
                    color = RecallColors.TextSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        showImportSheet = false
                        onPickPhotos()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecallColors.Cyan,
                        contentColor = Color(0xFF05131E),
                    ),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Android Photo Picker (Multi-Select)", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        showImportSheet = false
                        onPickFolder()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, RecallColors.Border),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = RecallColors.Teal)
                    Spacer(Modifier.width(10.dp))
                    Text("SAF Folder Picker (Bulk Library)", color = RecallColors.TextPrimary)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TopHeaderRow(
    hardware: HardwareTelemetrySnapshot?,
    onOpenBenchmark: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(RecallColors.Cyan.copy(alpha = 0.25f), RecallColors.Teal.copy(alpha = 0.2f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(RecallColors.Teal),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Recall",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = RecallColors.TextPrimary,
                )
                Text(
                    "FREESILICON · OFFLINE SEARCH",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.TextMuted,
                )
            }
        }

        Surface(
            onClick = onOpenBenchmark,
            color = RecallColors.SurfaceElevated,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, RecallColors.Border),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Memory,
                    contentDescription = "Hardware Benchmark",
                    tint = if (hardware?.npuAccelerated == true) RecallColors.Teal else RecallColors.Cyan,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = hardware?.backendLabel?.substringBefore(" +")?.take(16) ?: "FreeSched",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.TextPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PrivacyBadgeRow(totalIndexedCount: Int) {
    Surface(
        color = RecallColors.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = RecallColors.Teal,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Air-Gapped · 0 Permissions · 0 Internet",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.Teal,
                )
            }
            Text(
                "$totalIndexedCount stored",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = RecallColors.TextMuted,
            )
        }
    }
}

@Composable
private fun SearchBarField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = {
            Text(
                "Search meaning or text (Wi-Fi password, tracking…)",
                fontSize = 14.sp,
                color = RecallColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = RecallColors.Cyan)
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = RecallColors.TextSecondary)
                }
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = RecallColors.Surface,
            unfocusedContainerColor = RecallColors.Surface,
            focusedBorderColor = RecallColors.Cyan,
            unfocusedBorderColor = RecallColors.Border,
            focusedTextColor = RecallColors.TextPrimary,
            unfocusedTextColor = RecallColors.TextPrimary,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun QuickQueryPills(
    activeQuery: String,
    onSelect: (String) -> Unit,
) {
    val suggestions = listOf("wifi", "tracking", "receipt", "boarding", "code")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(suggestions) { chip ->
            val selected = activeQuery.equals(chip, ignoreCase = true)
            AssistChip(
                onClick = { onSelect(if (selected) "" else chip) },
                label = {
                    Text(
                        chip,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (selected) RecallColors.Bg else RecallColors.TextSecondary,
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = if (selected) RecallColors.Cyan else RecallColors.Surface,
                ),
                border = BorderStroke(1.dp, if (selected) RecallColors.Cyan else RecallColors.Border),
            )
        }
    }
}

@Composable
private fun IndexingBanner(
    progress: IndexingProgress,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = RecallColors.SurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, RecallColors.Cyan.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Indexing via FreeSched…",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RecallColors.Cyan,
                )
                Text(
                    "${progress.completedInBatch}/${progress.totalInBatch}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.TextSecondary,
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
                color = RecallColors.Cyan,
                trackColor = RecallColors.Border,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ScreenshotMasonryCard(
    item: SearchResult,
    showScore: Boolean,
    onClick: () -> Unit,
) {
    val rec = item.screenshot
    val aspect = (rec.width.toFloat() / rec.height.coerceAtLeast(1).toFloat()).coerceIn(0.55f, 1.35f)
    val thumbBitmap = remember(rec.thumbnailPath) {
        val f = File(rec.thumbnailPath)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = RecallColors.Surface,
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .background(RecallColors.SurfaceElevated),
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap,
                        contentDescription = rec.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xFF151E2E), Color(0xFF0E1522)),
                                ),
                            )
                            .padding(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.align(Alignment.CenterStart),
                        ) {
                            Text(
                                rec.displayName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = RecallColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                rec.ocrText.ifBlank { "Indexed offline" },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = RecallColors.TextSecondary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (showScore) {
                    Surface(
                        color = RecallColors.Bg.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, RecallColors.Teal.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Text(
                            String.format(Locale.US, "%.0f%%", item.score * 100f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = RecallColors.Teal,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }

                if (rec.status == ScreenshotStatus.INDEXING) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(RecallColors.Amber),
                    )
                }
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    rec.displayName,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = RecallColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!item.matchedSnippet.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        color = RecallColors.SurfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, RecallColors.Border),
                    ) {
                        Text(
                            item.matchedSnippet,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = RecallColors.Cyan,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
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
    Surface(
        color = RecallColors.Surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Surface(
                color = RecallColors.Teal.copy(alpha = 0.14f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    if (hasQuery) "NO MATCHES FOUND" else "AIR-GAPPED · 0 PERMISSIONS · 0 INTERNET",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = RecallColors.Teal,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (hasQuery) {
                    "No screenshots matched your query."
                } else {
                    "Find any screenshot by meaning or text — completely offline."
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = RecallColors.TextPrimary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (hasQuery) {
                    "Try another keyword or clear the search filter to browse all indexed screenshots."
                } else {
                    "Import screenshots with Photo Picker, Share Sheet, or SAF Folder Picker. Your SQLite FTS5 + INT8 index stays locked at 0600 on device."
                },
                fontSize = 13.sp,
                color = RecallColors.TextSecondary,
            )
            Spacer(Modifier.height(18.dp))
            if (hasQuery) {
                Button(
                    onClick = onClearQuery,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecallColors.Cyan,
                        contentColor = RecallColors.Bg,
                    ),
                ) {
                    Text("Clear Search", fontWeight = FontWeight.SemiBold)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onPickPhotos,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RecallColors.Cyan,
                            contentColor = RecallColors.Bg,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Pick Photos", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onPickFolder,
                        border = BorderStroke(1.dp, RecallColors.Border),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Pick Folder", color = RecallColors.TextPrimary)
                    }
                }
            }
        }
    }
}
