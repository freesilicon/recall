package org.freesilicon.recall.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.freesilicon.recall.card.HardwareCardRenderer
import org.freesilicon.recall.engine.BitmapOcrExtractor
import org.freesilicon.recall.engine.FreeSchedBackendProbe
import org.freesilicon.recall.engine.FreeSchedEngine
import org.freesilicon.recall.engine.Int8DualTowerEncoder
import org.freesilicon.recall.engine.MobileClipOnnxEncoder
import org.freesilicon.recall.engine.ModelPackLoader
import org.freesilicon.recall.engine.OcrExtractor
import org.freesilicon.recall.engine.PaddleOcrOnnxExtractor
import org.freesilicon.recall.engine.VisionTextEncoder
import org.freesilicon.recall.imports.ImportManager
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import org.freesilicon.recall.model.IndexingProgress
import org.freesilicon.recall.model.SearchResult
import org.freesilicon.recall.store.RecallDatabase
import java.io.File

enum class RecallDestination {
    HOME,
    BENCHMARK,
    DETAIL,
}

data class RecallUiState(
    val destination: RecallDestination = RecallDestination.HOME,
    val query: String = "",
    val results: List<SearchResult> = emptyList(),
    val selectedResult: SearchResult? = null,
    val totalIndexedCount: Int = 0,
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val hardware: HardwareTelemetrySnapshot? = null,
    val isCalibrating: Boolean = false,
    val statusMessage: String? = null,
)

class RecallViewModel(application: Application) : AndroidViewModel(application) {

    private val database = RecallDatabase(application)
    private val dualTowerWeights = ModelPackLoader.loadDualTower(application)
    private val ocrGlyphPack = ModelPackLoader.loadOcrGlyphs(application)
    private val fallbackEncoder: VisionTextEncoder = Int8DualTowerEncoder(dualTowerWeights)
    private val mobileClipEncoder = MobileClipOnnxEncoder(application, fallback = fallbackEncoder)
    private val encoder: VisionTextEncoder = mobileClipEncoder
    private val paddleOcrExtractor = PaddleOcrOnnxExtractor(application, fallback = BitmapOcrExtractor(ocrGlyphPack))
    private val ocrExtractor: OcrExtractor = paddleOcrExtractor
    private val importManager = ImportManager(application, database, encoder, ocrExtractor)
    private val backendProbe: FreeSchedBackendProbe = FreeSchedEngine(dualTowerWeights, application)

    private val _uiState = MutableStateFlow(RecallUiState())
    val uiState: StateFlow<RecallUiState> = _uiState.asStateFlow()
    private var searchJob: Job? = null

    init {
        refreshSearch()
        runCalibration()
        viewModelScope.launch {
            val reindexed = importManager.reindexPendingScreenshots()
            if (reindexed > 0) refreshSearch()
        }
    }

    fun updateQuery(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        refreshSearch()
    }

    fun openDestination(destination: RecallDestination) {
        _uiState.update { it.copy(destination = destination) }
    }

    fun openDetail(result: SearchResult) {
        _uiState.update {
            it.copy(
                selectedResult = result,
                destination = RecallDestination.DETAIL,
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    indexingProgress = state.indexingProgress.copy(
                        activeJobs = state.indexingProgress.activeJobs + 1,
                        completedInBatch = 0,
                        totalInBatch = uris.size,
                    ),
                )
            }
            val summary = importManager.importUris(uris) { done, total, dupes ->
                _uiState.update { state ->
                    state.copy(
                        indexingProgress = state.indexingProgress.copy(
                            completedInBatch = done,
                            totalInBatch = total,
                            duplicatesSkipped = dupes,
                        ),
                    )
                }
                refreshSearch()
            }
            _uiState.update { state ->
                val remaining = (state.indexingProgress.activeJobs - 1).coerceAtLeast(0)
                state.copy(
                    indexingProgress = state.indexingProgress.copy(activeJobs = remaining),
                    statusMessage = "Indexed ${summary.importedCount} new · ${summary.duplicateCount} duplicates skipped",
                )
            }
            refreshSearch()
        }
    }

    fun importFolderTree(treeUri: Uri) {
        viewModelScope.launch {
            val uris = importManager.collectTreeImageUris(treeUri)
            if (uris.isEmpty()) {
                _uiState.update { it.copy(statusMessage = "No images found in selected folder") }
            } else {
                importUris(uris)
            }
        }
    }

    fun deleteSelectedScreenshot() {
        val selected = _uiState.value.selectedResult ?: return
        viewModelScope.launch(Dispatchers.IO) {
            importManager.deleteScreenshotAndFiles(selected.screenshot.id)
            _uiState.update {
                it.copy(
                    selectedResult = null,
                    destination = RecallDestination.HOME,
                    statusMessage = "Screenshot deleted atomically",
                )
            }
            refreshSearch()
        }
    }

    fun copySelectedOcrText(context: Context) {
        val text = _uiState.value.selectedResult?.screenshot?.ocrText.orEmpty()
        if (text.isBlank()) {
            _uiState.update { it.copy(statusMessage = "No extracted text to copy") }
            return
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Recall OCR Text", text))
        _uiState.update { it.copy(statusMessage = "Text copied to clipboard") }
    }

    fun shareSelectedScreenshot(context: Context) {
        val path = _uiState.value.selectedResult?.screenshot?.localImagePath ?: return
        val file = File(path)
        if (!file.exists()) {
            _uiState.update { it.copy(statusMessage = "Local image file unavailable") }
            return
        }
        // Only files inside files/ or cache/ are exposed via FileProvider; copy cleanly to cache for share.
        viewModelScope.launch(Dispatchers.IO) {
            val shareDir = File(context.cacheDir, "hardware_cards").apply { mkdirs() }
            val outFile = File(shareDir, "recall-share-${file.nameWithoutExtension}.png")
            file.copyTo(outFile, overwrite = true)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) {
                context.startActivity(Intent.createChooser(intent, "Share Screenshot"))
            }
        }
    }

    fun shareHardwareCard(
        context: Context,
        darkMode: Boolean = false,
        palette: org.freesilicon.recall.card.HardwareCardPalette? = null,
    ) {
        val snapshot = _uiState.value.hardware ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedPalette = palette ?: org.freesilicon.recall.card.HardwareCardPalette.defaults(
                darkMode = darkMode,
                npuAccelerated = snapshot.npuAccelerated,
            )
            val pngFile = HardwareCardRenderer.writeCardPng(
                context = context,
                snapshot = snapshot,
                darkMode = darkMode,
                palette = resolvedPalette,
            )
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pngFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Recall offline screenshot search powered by FreeSilicon FreeSched (${snapshot.backendLabel})",
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            withContext(Dispatchers.Main) {
                context.startActivity(Intent.createChooser(intent, "Share Hardware Card"))
            }
        }
    }

    fun notifyRedactPiiStub() {
        _uiState.update {
            it.copy(statusMessage = "v1.1 Share-Safe offline PII Redact hook ready")
        }
    }

    fun runCalibration() {
        viewModelScope.launch(Dispatchers.Default) {
            _uiState.update { it.copy(isCalibrating = true) }
            val snapshot = backendProbe.discoverAndMeasure()
            _uiState.update { it.copy(hardware = snapshot, isCalibrating = false) }
        }
    }

    private fun refreshSearch() {
        searchJob?.cancel()
        val q = _uiState.value.query
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val qVec = if (q.isBlank()) {
                encoder.encodeText("")
            } else {
                encoder.encodeText(q)
            }
            val results = database.search(q, qVec)
            val total = database.getAllScreenshots().size
            _uiState.update { state ->
                if (state.query != q) return@update state
                val updatedSelection = state.selectedResult?.let { sel ->
                    results.firstOrNull { it.screenshot.id == sel.screenshot.id } ?: sel
                }
                state.copy(
                    results = results,
                    totalIndexedCount = total,
                    selectedResult = updatedSelection,
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        mobileClipEncoder.close()
        paddleOcrExtractor.close()
        database.close()
    }
}
