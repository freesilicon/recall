package org.freesilicon.recall.model

enum class ScreenshotStatus {
    INDEXING,
    INDEXED,
    FAILED,
}

data class OcrBox(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class ScreenshotRecord(
    val id: Long,
    val contentSha256: String,
    val sourceUri: String,
    val localImagePath: String,
    val thumbnailPath: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val importedAtMs: Long,
    val importGeneration: Long,
    val status: ScreenshotStatus,
    val ocrText: String,
    val ocrBoxes: List<OcrBox>,
)

data class SearchResult(
    val screenshot: ScreenshotRecord,
    val score: Float,
    val semanticScore: Float,
    val lexicalScore: Float,
    val matchedSnippet: String?,
    val matchedBox: OcrBox?,
)

data class HardwareTelemetrySnapshot(
    val backendLabel: String,
    val vendorName: String,
    val activeMode: String,
    val opLowering: String,
    val npuAccelerated: Boolean,
    val syncFdAsyncSupported: Boolean,
    val discoveredDevices: List<String>,
    val imagesPerSec: Float?,
    val msPerImage: Float?,
    val mjPerImage: Float?,
    val gpuBaselineMsPerImage: Float?,
    val cpuBaselineMsPerImage: Float?,
    val speedupVsGpu: Float?,
    val speedupVsCpu: Float?,
    val calibrationStatus: String,
    val deviceModel: String,
    val androidRelease: String,
    val pageSizeLabel: String = "16 KiB PT_LOAD 0x4000",
    val ahbUsageFlag: String = "AHB 0x1000000 + sync_file",
    val isHonestFallback: Boolean,
)

data class IndexingProgress(
    val activeJobs: Int = 0,
    val completedInBatch: Int = 0,
    val totalInBatch: Int = 0,
    val duplicatesSkipped: Int = 0,
) {
    val isIndexing: Boolean get() = activeJobs > 0
}
