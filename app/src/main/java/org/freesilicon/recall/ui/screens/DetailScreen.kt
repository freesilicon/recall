package org.freesilicon.recall.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.freesilicon.recall.model.OcrBox
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.ui.theme.LabelRole
import org.freesilicon.recall.ui.theme.LabelText
import org.freesilicon.recall.ui.theme.LocalStatusColors
import java.io.File

/**
 * Locked Stitch R3-A (Immersive Sheet) in borderless Material 3 Google tonal style:
 * hero 24dp screenshot canvas with soft crop-focus highlight + jump-to-crop toggle,
 * rounded tonal extracted-text sheet with inline Copy, and a clean bottom action bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    result: SearchResult,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onBack: () -> Unit,
    onCopyText: () -> Unit,
    onShare: () -> Unit,
    onRedactPiiStub: () -> Unit,
    onDelete: () -> Unit,
) {
    val rec = result.screenshot
    val hasOcrText = rec.ocrText.isNotBlank()
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val matchedBox = result.matchedBox
    val boxSpanWidth = matchedBox?.let { (it.right - it.left).coerceIn(0.05f, 1f) } ?: 1f
    val croppedScale = if (matchedBox != null && boxSpanWidth < 0.65f) 1.35f else 1.08f
    val focusOrigin = if (matchedBox != null) {
        TransformOrigin(
            pivotFractionX = ((matchedBox.left + matchedBox.right) * 0.5f).coerceIn(0.15f, 0.85f),
            pivotFractionY = ((matchedBox.top + matchedBox.bottom) * 0.5f).coerceIn(0.15f, 0.85f),
        )
    } else {
        TransformOrigin.Center
    }

    var zoomedToCrop by remember(rec.id) { mutableStateOf(matchedBox != null) }
    var scale by remember(rec.id) { mutableFloatStateOf(if (matchedBox != null) croppedScale else 1f) }
    var offsetX by remember(rec.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(rec.id) { mutableFloatStateOf(0f) }

    val imageBitmap = remember(rec.localImagePath) {
        val f = File(rec.localImagePath)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }

    Scaffold(
        containerColor = scheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = rec.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LabelText(
                            text = "gen ${rec.importGeneration} · sha ${rec.contentSha256.take(10)}",
                            role = LabelRole.META,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.background,
                    titleContentColor = scheme.onBackground,
                    navigationIconContentColor = scheme.onBackground,
                ),
            )
        },
        bottomBar = {
            Surface(color = scheme.background) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onCopyText,
                        enabled = hasOcrText,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        LabelText("Copy text", LabelRole.BUTTON)
                    }
                    FilledTonalIconButton(onClick = onShare) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share screenshot")
                    }
                    // v1.1 Share-Safe PII redact hook — visibly muted/unavailable until v1.1 lands.
                    FilledTonalIconButton(
                        onClick = onRedactPiiStub,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = scheme.surfaceContainerHigh,
                            contentColor = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Icon(Icons.Rounded.PrivacyTip, contentDescription = "Redact PII (v1.1)")
                    }
                    FilledTonalIconButton(
                        onClick = { showDeleteConfirm = true },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = status.failing.container,
                            contentColor = status.failing.onContainer,
                        ),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete screenshot")
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(scheme.surfaceContainer)
                    .pointerInput(rec.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 4f)
                            offsetX += pan.x
                            offsetY += pan.y
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            transformOrigin = focusOrigin,
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                ) {
                    if (imageBitmap != null) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = rec.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        PreviewScreenshotCanvas(ocrText = rec.ocrText)
                    }

                    HighlightBoxesOverlay(
                        boxes = rec.ocrBoxes,
                        matchedBox = matchedBox,
                        accentColor = scheme.primary,
                    )
                }

                if (matchedBox != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = scheme.surfaceContainerLowest.copy(alpha = 0.92f),
                            shape = CircleShape,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(status.ok.ink),
                                )
                                Spacer(Modifier.width(6.dp))
                                LabelText(
                                    text = "matched region",
                                    role = LabelRole.META,
                                    color = scheme.onSurface,
                                )
                            }
                        }

                        Surface(
                            onClick = {
                                zoomedToCrop = !zoomedToCrop
                                scale = if (zoomedToCrop) croppedScale else 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            color = scheme.primaryContainer,
                            shape = CircleShape,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.CenterFocusStrong,
                                    contentDescription = null,
                                    tint = scheme.onPrimaryContainer,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                LabelText(
                                    text = if (zoomedToCrop) "fit" else "jump to crop",
                                    role = LabelRole.META,
                                    color = scheme.onPrimaryContainer,
                                )
                            }
                        }
                    }
                }
            }

            // Immersive rounded extracted-text sheet card (locked R3-A)
            Surface(
                color = scheme.surfaceContainer,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LabelText(
                            text = "Extracted text",
                            role = LabelRole.SECTION,
                            color = scheme.onSurface,
                        )
                        FilledTonalButton(
                            onClick = onCopyText,
                            enabled = hasOcrText,
                            shape = CircleShape,
                        ) {
                            LabelText("Copy", LabelRole.CHIP)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = scheme.surfaceContainerLowest,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(88.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                        ) {
                            Text(
                                text = rec.ocrText.ifBlank { "No text extracted yet for this screenshot." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete screenshot?") },
            text = {
                Text("Atomically removes this screenshot, its FTS index entry, and quantized embedding from Recall's private store.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) {
                    LabelText("Delete", LabelRole.BUTTON, color = status.failing.ink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    LabelText("Cancel", LabelRole.BUTTON)
                }
            },
        )
    }
}

@Composable
private fun HighlightBoxesOverlay(
    boxes: List<OcrBox>,
    matchedBox: OcrBox?,
    accentColor: Color,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        for (box in boxes) {
            val isMatched = box == matchedBox
            val left = box.left.coerceIn(0f, 1f) * size.width
            val top = box.top.coerceIn(0f, 1f) * size.height
            val width = ((box.right - box.left).coerceIn(0.02f, 1f)) * size.width
            val height = ((box.bottom - box.top).coerceIn(0.02f, 1f)) * size.height
            val corner = CornerRadius(14f, 14f)
            if (isMatched) {
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.14f),
                    topLeft = Offset(left, top),
                    size = Size(width, height),
                    cornerRadius = corner,
                )
            }
            drawRoundRect(
                color = if (isMatched) accentColor else accentColor.copy(alpha = 0.35f),
                topLeft = Offset(left, top),
                size = Size(width, height),
                cornerRadius = corner,
                style = Stroke(width = if (isMatched) 4f else 2f),
            )
        }
    }
}

@Composable
private fun PreviewScreenshotCanvas(ocrText: String) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 36.dp, vertical = 28.dp),
    ) {
        Text(
            text = ocrText,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        LabelText(
            text = "0600 app-private cache",
            role = LabelRole.META,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}
