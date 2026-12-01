package org.freesilicon.recall.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.ui.theme.LabelRole
import org.freesilicon.recall.ui.theme.LabelText
import org.freesilicon.recall.ui.theme.LocalStatusColors
import java.util.Locale

/**
 * Locked Stitch R2-A (Editorial Canvas) in borderless Material 3 Google tonal style:
 * live indexing batch pill, 2x2 tonal hardware receipt preview card, 8-image calibration
 * bars, discovered NNAPI accelerators, and Re-calibrate + Share hardware card actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BenchmarkScreen(
    hardware: HardwareTelemetrySnapshot?,
    indexingProgress: IndexingProgress,
    isCalibrating: Boolean,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onBack: () -> Unit,
    onOpenThemePicker: () -> Unit,
    onRunCalibration: () -> Unit,
    onShareHardwareCard: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme

    Scaffold(
        containerColor = scheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Hardware benchmark",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onOpenThemePicker) {
                        Icon(Icons.Rounded.DarkMode, contentDescription = "Choose theme")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = scheme.background,
                    titleContentColor = scheme.onBackground,
                    navigationIconContentColor = scheme.onBackground,
                    actionIconContentColor = scheme.onSurfaceVariant,
                ),
            )
        },
        bottomBar = {
            if (hardware != null) {
                Surface(color = scheme.background) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onRunCalibration,
                            enabled = !isCalibrating,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            LabelText(
                                if (isCalibrating) "Measuring…" else "Re-calibrate",
                                LabelRole.BUTTON,
                            )
                        }
                        Button(
                            onClick = onShareHardwareCard,
                            shape = CircleShape,
                            modifier = Modifier.weight(1.4f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            LabelText("Share card", LabelRole.BUTTON)
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (indexingProgress.isIndexing || indexingProgress.totalInBatch > 0) {
                BatchProgressCard(indexingProgress)
            }

            if (hardware != null) {
                EditorialHardwareCard(hardware)
                CalibrationCard(hardware)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun BatchProgressCard(progress: IndexingProgress) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    Surface(
        color = scheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (progress.isIndexing) status.working.ink else status.ok.ink),
                    )
                    Spacer(Modifier.width(8.dp))
                    LabelText(
                        text = if (progress.isIndexing) {
                            "Indexing batch · ${progress.completedInBatch} of ${progress.totalInBatch}"
                        } else {
                            "Last batch · ${progress.completedInBatch} of ${progress.totalInBatch}"
                        },
                        role = LabelRole.SECTION,
                        color = scheme.onSurface,
                    )
                }
                LabelText(
                    text = "${progress.duplicatesSkipped} skipped",
                    role = LabelRole.META,
                    color = scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            val fraction = if (progress.totalInBatch > 0) {
                progress.completedInBatch.toFloat() / progress.totalInBatch.toFloat()
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                color = scheme.primary,
                trackColor = scheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun EditorialHardwareCard(snapshot: HardwareTelemetrySnapshot) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val badgeTone = if (snapshot.npuAccelerated) status.ok else status.working

    Surface(
        color = scheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = scheme.surfaceContainerLowest,
                    shape = CircleShape,
                ) {
                    LabelText(
                        text = "Recall · freesched",
                        role = LabelRole.META,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                Surface(
                    color = badgeTone.container,
                    shape = CircleShape,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(badgeTone.ink),
                        )
                        Spacer(Modifier.width(6.dp))
                        LabelText(
                            text = if (snapshot.npuAccelerated) "npu active" else "honest fallback",
                            role = LabelRole.META,
                            color = badgeTone.onContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = snapshot.backendLabel,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${snapshot.deviceModel} · ${snapshot.androidRelease} · 16 KiB page size",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "throughput",
                    value = snapshot.imagesPerSec?.let { String.format(Locale.US, "%.1f", it) } ?: "—",
                    unit = "img/s",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "latency",
                    value = snapshot.msPerImage?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                    unit = "ms/img",
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "energy",
                    value = snapshot.mjPerImage?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                    unit = if (snapshot.mjPerImage != null) "mJ/img" else "unmeasured",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "vs cpu",
                    value = snapshot.speedupVsCpu?.let { String.format(Locale.US, "%.2fx", it) } ?: "—",
                    unit = if (snapshot.speedupVsCpu != null) "baseline" else "fallback",
                    accent = snapshot.speedupVsCpu != null,
                    modifier = Modifier.weight(1f),
                )
            }

            if (snapshot.isHonestFallback) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = status.working.container,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LabelText(
                        text = snapshot.calibrationStatus,
                        role = LabelRole.META,
                        color = status.working.onContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Surface(
                color = scheme.surfaceContainerLowest,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = status.ok.ink,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    LabelText(
                        text = "Air-gapped · 0 network calls · freesilicon.org",
                        role = LabelRole.META,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CalibrationCard(snapshot: HardwareTelemetrySnapshot) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val cpuMs = snapshot.cpuBaselineMsPerImage ?: 1f
    val activeMs = snapshot.msPerImage ?: cpuMs
    val maxMs = maxOf(cpuMs, activeMs, 0.1f)

    Surface(
        color = scheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            LabelText(
                text = "8-image calibration run",
                role = LabelRole.SECTION,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            CalibrationBar(
                label = "CPU baseline",
                valueText = String.format(Locale.US, "%.2f ms/img", cpuMs),
                fraction = (cpuMs / maxMs).coerceIn(0.14f, 1f),
                barColor = scheme.outline,
            )
            Spacer(Modifier.height(12.dp))
            CalibrationBar(
                label = "FreeSched active",
                valueText = String.format(Locale.US, "%.2f ms/img", activeMs),
                fraction = (activeMs / maxMs).coerceIn(0.14f, 1f),
                barColor = if (snapshot.npuAccelerated) status.ok.ink else scheme.primary,
            )

            Spacer(Modifier.height(16.dp))
            LabelText(
                text = "Discovered NNAPI accelerators",
                role = LabelRole.SECTION,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (snapshot.discoveredDevices.isEmpty()) {
                Surface(
                    color = scheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LabelText(
                        text = "No NNAPI hardware accelerators reported on this host",
                        role = LabelRole.META,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snapshot.discoveredDevices.forEach { dev ->
                        Surface(
                            color = scheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(status.ok.ink),
                                )
                                Spacer(Modifier.width(8.dp))
                                LabelText(
                                    text = dev,
                                    role = LabelRole.META,
                                    color = scheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalibrationBar(
    label: String,
    valueText: String,
    fraction: Float,
    barColor: Color,
) {
    val scheme = MaterialTheme.colorScheme
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            LabelText(valueText, LabelRole.META, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerLowest,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            LabelText(
                text = label,
                role = LabelRole.META,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (accent) scheme.primary else scheme.onSurface,
                )
                Spacer(Modifier.width(4.dp))
                LabelText(
                    text = unit,
                    role = LabelRole.META,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
    }
}
