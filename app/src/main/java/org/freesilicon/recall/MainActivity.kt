package org.freesilicon.recall

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.freesilicon.recall.card.HardwareCardPalette
import org.freesilicon.recall.ui.RecallDestination
import org.freesilicon.recall.ui.RecallViewModel
import org.freesilicon.recall.ui.screens.BenchmarkScreen
import org.freesilicon.recall.ui.screens.ChooseThemeDialog
import org.freesilicon.recall.ui.screens.DetailScreen
import org.freesilicon.recall.ui.screens.SearchHomeScreen
import org.freesilicon.recall.ui.theme.LocalStatusColors
import org.freesilicon.recall.ui.theme.RecallTheme
import org.freesilicon.recall.ui.theme.ThemeChoice
import org.freesilicon.recall.ui.theme.ThemePrefs

class MainActivity : ComponentActivity() {

    private val viewModel: RecallViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.read(this).apply(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }

        setContent {
            val savedChoice = remember { mutableStateOf(ThemePrefs.read(this)) }
            val darkTheme = when (savedChoice.value) {
                ThemeChoice.LIGHT -> false
                ThemeChoice.DARK -> true
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
            }
            RecallTheme(darkTheme = darkTheme) {
                RecallAppRoot(
                    viewModel = viewModel,
                    darkTheme = darkTheme,
                    themeChoice = savedChoice.value,
                    onChooseTheme = { choice ->
                        savedChoice.value = choice
                        ThemePrefs.choose(this, choice)
                    },
                )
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
private fun RecallAppRoot(
    viewModel: RecallViewModel,
    darkTheme: Boolean,
    themeChoice: ThemeChoice,
    onChooseTheme: (ThemeChoice) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showThemeDialog by remember { mutableStateOf(false) }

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

    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current

    Box(modifier = Modifier.fillMaxSize()) {
        when (state.destination) {
            RecallDestination.HOME -> SearchHomeScreen(
                query = state.query,
                results = state.results,
                totalIndexedCount = state.totalIndexedCount,
                indexingProgress = state.indexingProgress,
                hardware = state.hardware,
                snackbarHostState = snackbarHostState,
                onQueryChange = viewModel::updateQuery,
                onResultClick = viewModel::openDetail,
                onOpenBenchmark = { viewModel.openDestination(RecallDestination.BENCHMARK) },
                onOpenThemePicker = { showThemeDialog = true },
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
                snackbarHostState = snackbarHostState,
                onBack = { viewModel.openDestination(RecallDestination.HOME) },
                onOpenThemePicker = { showThemeDialog = true },
                onRunCalibration = viewModel::runCalibration,
                onShareHardwareCard = {
                    val npu = state.hardware?.npuAccelerated == true
                    val tone = if (npu) statusColors.ok else statusColors.working
                    val palette = HardwareCardPalette(
                        background = scheme.background.toArgb(),
                        cardSurface = scheme.surfaceContainer.toArgb(),
                        tileSurface = scheme.surfaceContainerLowest.toArgb(),
                        inkPrimary = scheme.onSurface.toArgb(),
                        inkSecondary = scheme.onSurfaceVariant.toArgb(),
                        accent = scheme.primary.toArgb(),
                        statusContainer = tone.container.toArgb(),
                        statusInk = tone.onContainer.toArgb(),
                    )
                    viewModel.shareHardwareCard(context, darkTheme, palette)
                },
            )

            RecallDestination.DETAIL -> {
                val selected = state.selectedResult
                if (selected == null) {
                    viewModel.openDestination(RecallDestination.HOME)
                } else {
                    DetailScreen(
                        result = selected,
                        snackbarHostState = snackbarHostState,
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

    if (showThemeDialog) {
        ChooseThemeDialog(
            current = themeChoice,
            onDismiss = { showThemeDialog = false },
            onConfirm = { choice ->
                showThemeDialog = false
                onChooseTheme(choice)
            },
        )
    }
}
