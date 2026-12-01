package org.freesilicon.recall.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.freesilicon.recall.card.HardwareCardRenderer
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.model.OcrBox
import org.freesilicon.recall.model.ScreenshotRecord
import org.freesilicon.recall.model.ScreenshotStatus
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.ui.theme.RecallTheme

private val sampleHardware = HardwareTelemetrySnapshot(
    backendLabel = "Google EdgeTPU + Vulkan",
    vendorName = "Google EdgeTPU",
    activeMode = "ASYNC_SYNC_FD",
    opLowering = "CONV1X1",
    npuAccelerated = true,
    syncFdAsyncSupported = true,
    discoveredDevices = listOf("google-edgetpu (Google EdgeTPU)"),
    imagesPerSec = 42.6f,
    msPerImage = 23.47f,
    mjPerImage = 1.82f,
    gpuBaselineMsPerImage = 61.8f,
    cpuBaselineMsPerImage = 148.0f,
    speedupVsGpu = 2.63f,
    speedupVsCpu = 6.31f,
    calibrationStatus = "Measured (8-batch FreeSched AHB+NNAPI)",
    deviceModel = "Reference ARM64 Device",
    androidRelease = "Android 15 (API 35)",
    isHonestFallback = false,
)

private val sampleResults = listOf(
    SearchResult(
        screenshot = ScreenshotRecord(
            id = 1L,
            contentSha256 = "a1b2c3d4e5f6",
            sourceUri = "content://picker/1",
            localImagePath = "",
            thumbnailPath = "",
            displayName = "studio_wifi_note.png",
            width = 1080,
            height = 1720,
            importedAtMs = 1733000000000L,
            importGeneration = 1L,
            status = ScreenshotStatus.INDEXED,
            ocrText = "Guest Wi-Fi: FreeSilicon-Lab\nPasscode: 4829-quartz-lattice",
            ocrBoxes = listOf(OcrBox("Passcode: 4829-quartz-lattice", 0.08f, 0.44f, 0.92f, 0.56f)),
        ),
        score = 0.96f,
        semanticScore = 0.92f,
        lexicalScore = 0.98f,
        matchedSnippet = "Passcode: 4829-quartz-lattice",
        matchedBox = OcrBox("Passcode: 4829-quartz-lattice", 0.08f, 0.44f, 0.92f, 0.56f),
    ),
    SearchResult(
        screenshot = ScreenshotRecord(
            id = 2L,
            contentSha256 = "b2c3d4e5f6a1",
            sourceUri = "content://picker/2",
            localImagePath = "",
            thumbnailPath = "",
            displayName = "parcel_return_label.png",
            width = 1080,
            height = 1440,
            importedAtMs = 1732999000000L,
            importGeneration = 2L,
            status = ScreenshotStatus.INDEXED,
            ocrText = "Return Tracking #1Z999AA10123456784\nDrop-off before Dec 14",
            ocrBoxes = listOf(OcrBox("Tracking #1Z999AA10123456784", 0.12f, 0.25f, 0.9f, 0.35f)),
        ),
        score = 0.89f,
        semanticScore = 0.84f,
        lexicalScore = 0.91f,
        matchedSnippet = "Tracking #1Z999AA10123456784",
        matchedBox = OcrBox("Tracking #1Z999AA10123456784", 0.12f, 0.25f, 0.9f, 0.35f),
    ),
)

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun SearchHomeLightPreview() {
    RecallTheme(darkTheme = false, dynamicColor = false) {
        SearchHomeScreen(
            query = "wifi",
            results = sampleResults,
            totalIndexedCount = 8,
            indexingProgress = IndexingProgress(),
            hardware = sampleHardware,
            onQueryChange = {},
            onResultClick = {},
            onOpenBenchmark = {},
            onOpenThemePicker = {},
            onPickPhotos = {},
            onPickFolder = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun SearchHomeDarkPreview() {
    RecallTheme(darkTheme = true, dynamicColor = false) {
        SearchHomeScreen(
            query = "wifi",
            results = sampleResults,
            totalIndexedCount = 8,
            indexingProgress = IndexingProgress(),
            hardware = sampleHardware,
            onQueryChange = {},
            onResultClick = {},
            onOpenBenchmark = {},
            onOpenThemePicker = {},
            onPickPhotos = {},
            onPickFolder = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun BenchmarkLightPreview() {
    RecallTheme(darkTheme = false, dynamicColor = false) {
        BenchmarkScreen(
            hardware = sampleHardware,
            indexingProgress = IndexingProgress(
                activeJobs = 1,
                completedInBatch = 6,
                totalInBatch = 8,
                duplicatesSkipped = 1,
            ),
            isCalibrating = false,
            onBack = {},
            onOpenThemePicker = {},
            onRunCalibration = {},
            onShareHardwareCard = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun BenchmarkDarkPreview() {
    RecallTheme(darkTheme = true, dynamicColor = false) {
        BenchmarkScreen(
            hardware = sampleHardware,
            indexingProgress = IndexingProgress(
                activeJobs = 1,
                completedInBatch = 6,
                totalInBatch = 8,
                duplicatesSkipped = 1,
            ),
            isCalibrating = false,
            onBack = {},
            onOpenThemePicker = {},
            onRunCalibration = {},
            onShareHardwareCard = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
fun DetailLightPreview() {
    RecallTheme(darkTheme = false, dynamicColor = false) {
        DetailScreen(
            result = sampleResults.first(),
            onBack = {},
            onCopyText = {},
            onShare = {},
            onRedactPiiStub = {},
            onDelete = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 420, heightDp = 525)
@Composable
fun ShareableHardwareCardPreview() {
    RecallTheme(darkTheme = false, dynamicColor = false) {
        val bmp = remember {
            HardwareCardRenderer.renderToBitmap(sampleHardware, darkMode = false).asImageBitmap()
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(8.dp),
        ) {
            Image(
                bitmap = bmp,
                contentDescription = "Shareable FreeSched Hardware Card",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
