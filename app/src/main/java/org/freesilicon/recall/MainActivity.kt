package org.freesilicon.recall

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.freesilicon.recall.ui.RecallDestination
import org.freesilicon.recall.ui.RecallViewModel
import org.freesilicon.recall.ui.screens.BenchmarkScreen
import org.freesilicon.recall.ui.screens.DetailScreen
import org.freesilicon.recall.ui.screens.SearchHomeScreen
import org.freesilicon.recall.ui.theme.RecallColors
import org.freesilicon.recall.ui.theme.RecallTheme

class MainActivity : ComponentActivity() {

    private val viewModel: RecallViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingShareIntent(intent)

        setContent {
            RecallTheme {
                RecallAppRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: emptyList()
            }
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            viewModel.importUris(uris)
        }
    }
}

@Composable
private fun RecallAppRoot(viewModel: RecallViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importUris(uris)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.importFolderTree(treeUri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    BackHandler(enabled = state.destination != RecallDestination.HOME) {
        viewModel.openDestination(RecallDestination.HOME)
    }

    Scaffold(
        containerColor = RecallColors.Bg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (state.destination) {
                RecallDestination.HOME -> SearchHomeScreen(
                    query = state.query,
                    results = state.results,
                    totalIndexedCount = state.totalIndexedCount,
                    indexingProgress = state.indexingProgress,
                    hardware = state.hardware,
                    onQueryChange = viewModel::updateQuery,
                    onResultClick = viewModel::openDetail,
                    onOpenBenchmark = { viewModel.openDestination(RecallDestination.BENCHMARK) },
                    onPickPhotos = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onPickFolder = { folderPickerLauncher.launch(null) },
                )

                RecallDestination.BENCHMARK -> BenchmarkScreen(
                    hardware = state.hardware,
                    indexingProgress = state.indexingProgress,
                    isCalibrating = state.isCalibrating,
                    onBack = { viewModel.openDestination(RecallDestination.HOME) },
                    onRunCalibration = viewModel::runCalibration,
                    onShareHardwareCard = { viewModel.shareHardwareCard(context) },
                )

                RecallDestination.DETAIL -> {
                    val selected = state.selectedResult
                    if (selected == null) {
                        viewModel.openDestination(RecallDestination.HOME)
                    } else {
                        DetailScreen(
                            result = selected,
                            onBack = { viewModel.openDestination(RecallDestination.HOME) },
                            onCopyText = { viewModel.copySelectedOcrText(context) },
                            onShare = { viewModel.shareSelectedScreenshot(context) },
                            onRedactPiiStub = viewModel::notifyRedactPiiStub,
                            onDelete = viewModel::deleteSelectedScreenshot,
                        )
                    }
                }
            }
        }
    }
}
