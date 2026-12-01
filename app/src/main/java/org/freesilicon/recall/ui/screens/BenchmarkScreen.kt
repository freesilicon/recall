package org.freesilicon.recall.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.ui.theme.RecallColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchmarkScreen(
    hardware: HardwareTelemetrySnapshot?,
    indexingProgress: IndexingProgress,
    isCalibrating: Boolean,
    onBack: () -> Unit,
    onRunCalibration: () -> Unit,
    onShareHardwareCard: () -> Unit,
) {
    Scaffold(
        containerColor = RecallColors.Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("FreeSched Benchmark", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "LIVE GPU + NPU TELEMETRY",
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (indexingProgress.isIndexing || indexingProgress.totalInBatch > 0) {
                BatchProgressCard(indexingProgress)
            }

            if (hardware != null) {
                HardwareReceiptCard(hardware)
                CalibrationComparisonCard(hardware)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onRunCalibration,
                        enabled = !isCalibrating,
                        border = BorderStroke(1.dp, RecallColors.Border),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = RecallColors.Cyan)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isCalibrating) "Measuring…" else "Calibrate",
                            color = RecallColors.TextPrimary,
                        )
                    }
                    Button(
                        onClick = onShareHardwareCard,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RecallColors.Teal,
                            contentColor = Color(0xFF041C18),
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.45f),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Share Card",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BatchProgressCard(progress: IndexingProgress) {
    Surface(
        color = RecallColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (progress.isIndexing) "BATCH INDEXING ACTIVE" else "LAST IMPORT BATCH",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (progress.isIndexing) RecallColors.Cyan else RecallColors.TextMuted,
                )
                Text(
                    "${progress.completedInBatch}/${progress.totalInBatch} · ${progress.duplicatesSkipped} deduped",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.TextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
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
private fun HardwareReceiptCard(snapshot: HardwareTelemetrySnapshot) {
    val accent = if (snapshot.npuAccelerated) RecallColors.Teal else RecallColors.Cyan
    Surface(
        color = RecallColors.Surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                "FREESILICON // FREESCHED 16 KiB AAR",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                snapshot.backendLabel,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = RecallColors.TextPrimary,
            )
            Text(
                "${snapshot.deviceModel} · ${snapshot.androidRelease}",
                fontSize = 12.sp,
                color = RecallColors.TextSecondary,
            )

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricBox(
                    label = "THROUGHPUT",
                    value = snapshot.imagesPerSec?.let { String.format(Locale.US, "%.1f img/s", it) } ?: "—",
                    modifier = Modifier.weight(1f),
                )
                MetricBox(
                    label = "LATENCY",
                    value = snapshot.msPerImage?.let { String.format(Locale.US, "%.2f ms/img", it) } ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricBox(
                    label = "ENERGY",
                    value = snapshot.mjPerImage?.let { String.format(Locale.US, "%.2f mJ/img", it) } ?: "—",
                    modifier = Modifier.weight(1f),
                )
                MetricBox(
                    label = "VS CPU BASE",
                    value = snapshot.speedupVsCpu?.let { String.format(Locale.US, "%.2fx", it) } ?: "1.00x",
                    modifier = Modifier.weight(1f),
                )
            }

            if (snapshot.isHonestFallback) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = RecallColors.Amber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, RecallColors.Amber.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Honest Telemetry: ${snapshot.calibrationStatus}. No NPU acceleration numbers are faked.",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = RecallColors.Amber,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "RAIL: ${snapshot.ahbUsageFlag}\nABI : ${snapshot.pageSizeLabel} · ${snapshot.activeMode} (${snapshot.opLowering})",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = RecallColors.TextMuted,
            )
        }
    }
}

@Composable
private fun CalibrationComparisonCard(snapshot: HardwareTelemetrySnapshot) {
    Surface(
        color = RecallColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "8-IMAGE CALIBRATION BASELINE",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = RecallColors.TextMuted,
            )
            Spacer(Modifier.height(10.dp))
            val cpuMs = snapshot.cpuBaselineMsPerImage ?: 1f
            val activeMs = snapshot.msPerImage ?: cpuMs
            val maxMs = maxOf(cpuMs, activeMs, 0.1f)

            ComparisonBarRow(
                label = "CPU Baseline",
                valueText = String.format(Locale.US, "%.2f ms/img", cpuMs),
                fraction = (cpuMs / maxMs).coerceIn(0.12f, 1f),
                color = RecallColors.TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            ComparisonBarRow(
                label = snapshot.backendLabel,
                valueText = String.format(Locale.US, "%.2f ms/img", activeMs),
                fraction = (activeMs / maxMs).coerceIn(0.12f, 1f),
                color = if (snapshot.npuAccelerated) RecallColors.Teal else RecallColors.Cyan,
            )

            if (snapshot.discoveredDevices.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "DISCOVERED NNAPI ACCELERATORS",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = RecallColors.TextMuted,
                )
                Spacer(Modifier.height(4.dp))
                snapshot.discoveredDevices.forEach { dev ->
                    Text(
                        "• $dev",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = RecallColors.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ComparisonBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, fontSize = 12.sp, color = RecallColors.TextPrimary)
            Text(valueText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = color)
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(RecallColors.Bg),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = RecallColors.Bg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, RecallColors.Border),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                label,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = RecallColors.TextMuted,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                value,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = RecallColors.TextPrimary,
            )
        }
    }
}
