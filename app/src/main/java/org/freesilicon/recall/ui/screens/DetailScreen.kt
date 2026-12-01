package org.freesilicon.recall.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.freesilicon.recall.model.OcrBox
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.ui.theme.RecallColors
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    result: SearchResult,
    onBack: () -> Unit,
    onCopyText: () -> Unit,
    onShare: () -> Unit,
    onRedactPiiStub: () -> Unit,
    onDelete: () -> Unit,
) {
    val rec = result.screenshot
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Focus zoom cleanly on the matched OCR bounding box without clipping edges.
    val matchedBox = result.matchedBox
    val boxSpanWidth = matchedBox?.let { (it.right - it.left).coerceIn(0.05f, 1f) } ?: 1f
    val initialScale = if (matchedBox != null && boxSpanWidth < 0.65f) 1.35f else 1.08f
    val focusOrigin = if (matchedBox != null) {
        TransformOrigin(
            pivotFractionX = ((matchedBox.left + matchedBox.right) * 0.5f).coerceIn(0.15f, 0.85f),
            pivotFractionY = ((matchedBox.top + matchedBox.bottom) * 0.5f).coerceIn(0.15f, 0.85f),
        )
    } else {
        TransformOrigin.Center
    }
    var scale by remember(rec.id) { mutableFloatStateOf(initialScale) }
    var offsetX by remember(rec.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(rec.id) { mutableFloatStateOf(0f) }

    val imageBitmap = remember(rec.localImagePath) {
        val f = File(rec.localImagePath)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }

    Scaffold(
        containerColor = RecallColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            rec.displayName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "GEN #${rec.importGeneration} · SHA ${rec.contentSha256.take(10)}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = RecallColors.TextMuted,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RecallColors.Bg,
                    titleContentColor = RecallColors.TextPrimary,
                    navigationIconContentColor = RecallColors.TextPrimary,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(RecallColors.Surface)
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
                        PreviewScreenshotCanvas(
                            ocrText = rec.ocrText,
                        )
                    }

                    HighlightBoxesOverlay(
                        boxes = rec.ocrBoxes,
                        matchedBox = result.matchedBox,
                    )
                }

                if (result.matchedBox != null) {
                    Surface(
                        color = RecallColors.Bg.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, RecallColors.Teal.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                    ) {
                        Text(
                            "CROP FOCUS · MATCH REGION",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = RecallColors.Teal,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Surface(
                color = RecallColors.Surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, RecallColors.Border),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    Text(
                        "EXTRACTED TEXT & SNIPPET",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = RecallColors.TextMuted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = rec.ocrText.ifBlank { "No OCR text recorded yet for this screenshot." },
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = RecallColors.TextPrimary,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionButton(
                    icon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = RecallColors.Cyan) },
                    label = "Copy",
                    onClick = onCopyText,
                    modifier = Modifier.weight(1f),
                )
                ActionButton(
                    icon = { Icon(Icons.Rounded.Share, contentDescription = null, tint = RecallColors.Teal) },
                    label = "Share",
                    onClick = onShare,
                    modifier = Modifier.weight(1f),
                )
                ActionButton(
                    icon = { Icon(Icons.Rounded.PrivacyTip, contentDescription = null, tint = RecallColors.Amber) },
                    label = "Redact",
                    onClick = onRedactPiiStub,
                    modifier = Modifier.weight(1f),
                )
                ActionButton(
                    icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = RecallColors.Danger) },
                    label = "Delete",
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = RecallColors.Surface,
            titleContentColor = RecallColors.TextPrimary,
            textContentColor = RecallColors.TextSecondary,
            title = { Text("Delete Screenshot?") },
            text = {
                Text("Atomically removes this screenshot, OCR index, and quantized embedding from Recall's private store.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) {
                    Text("Delete", color = RecallColors.Danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = RecallColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun HighlightBoxesOverlay(
    boxes: List<OcrBox>,
    matchedBox: OcrBox?,
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        for (box in boxes) {
            val isMatched = box == matchedBox
            val left = box.left.coerceIn(0f, 1f) * size.width
            val top = box.top.coerceIn(0f, 1f) * size.height
            val width = ((box.right - box.left).coerceIn(0.02f, 1f)) * size.width
            val height = ((box.bottom - box.top).coerceIn(0.02f, 1f)) * size.height
            drawRect(
                color = if (isMatched) RecallColors.Teal.copy(alpha = 0.20f) else Color.Transparent,
                topLeft = Offset(left, top),
                size = Size(width, height),
            )
            drawRect(
                color = if (isMatched) RecallColors.Teal else RecallColors.Cyan.copy(alpha = 0.45f),
                topLeft = Offset(left, top),
                size = Size(width, height),
                style = Stroke(width = if (isMatched) 4f else 2f),
            )
        }
    }
}

@Composable
private fun PreviewScreenshotCanvas(
    ocrText: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1420))
            .padding(horizontal = 36.dp, vertical = 28.dp),
    ) {
        Text(
            ocrText,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace,
            color = RecallColors.TextPrimary,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            "OFFLINE APP-PRIVATE CACHE",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = RecallColors.TextMuted,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

@Composable
private fun ActionButton(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        border = BorderStroke(1.dp, RecallColors.Border),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Spacer(Modifier.height(2.dp))
            Text(label, fontSize = 11.sp, color = RecallColors.TextPrimary, maxLines = 1)
        }
    }
}
