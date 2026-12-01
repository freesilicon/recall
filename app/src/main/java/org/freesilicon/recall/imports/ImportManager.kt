package org.freesilicon.recall.imports

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.freesilicon.recall.engine.OcrExtractor
import org.freesilicon.recall.engine.VisionTextEncoder
import org.freesilicon.recall.store.BeginImportResult
import org.freesilicon.recall.store.RecallDatabase
import java.io.File
import java.io.FileOutputStream

data class ImportBatchSummary(
    val importedCount: Int,
    val duplicateCount: Int,
    val failedCount: Int,
    val staleGenerationDrops: Int,
)

/**
 * Handles Photo Picker, Share Sheet, and SAF DocumentTree imports with:
 * - Streaming SHA-256 content-hash deduplication
 * - Owner-only (0600/0700) private storage inside noBackupFilesDir
 * - Monotonic import_generation guard so concurrent deletes never resurrect items
 */
class ImportManager(
    private val context: Context,
    private val database: RecallDatabase,
    private val encoder: VisionTextEncoder,
    private val ocrExtractor: OcrExtractor,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val imagesDir: File by lazy {
        File(appContext.noBackupFilesDir, "recall_images").apply {
            mkdirs()
            chmodOwnerOnly(this, MODE_0700)
        }
    }
    private val thumbsDir: File by lazy {
        File(appContext.noBackupFilesDir, "recall_thumbs").apply {
            mkdirs()
            chmodOwnerOnly(this, MODE_0700)
        }
    }

    suspend fun importUris(
        uris: List<Uri>,
        onProgress: (completed: Int, total: Int, duplicates: Int) -> Unit = { _, _, _ -> },
    ): ImportBatchSummary = withContext(ioDispatcher) {
        var imported = 0
        var duplicates = 0
        var failed = 0
        var staleDrops = 0
        val total = uris.size

        uris.forEachIndexed { index, uri ->
            when (val outcome = importSingleUri(uri)) {
                SingleImportOutcome.Imported -> imported++
                SingleImportOutcome.Duplicate -> duplicates++
                SingleImportOutcome.StaleDeleted -> staleDrops++
                SingleImportOutcome.Failed -> failed++
            }
            onProgress(index + 1, total, duplicates)
        }

        ImportBatchSummary(
            importedCount = imported,
            duplicateCount = duplicates,
            failedCount = failed,
            staleGenerationDrops = staleDrops,
        )
    }

    suspend fun collectTreeImageUris(treeUri: Uri): List<Uri> = withContext(ioDispatcher) {
        val root = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@withContext emptyList()
        val collected = ArrayList<Uri>()
        collectImagesRecursive(root, collected, maxCount = MAX_TREE_IMPORT_COUNT)
        collected
    }

    private fun collectImagesRecursive(
        node: DocumentFile,
        out: MutableList<Uri>,
        maxCount: Int,
    ) {
        if (out.size >= maxCount) return
        if (node.isDirectory) {
            for (child in node.listFiles()) {
                collectImagesRecursive(child, out, maxCount)
                if (out.size >= maxCount) break
            }
        } else if (node.isFile) {
            val mime = node.type ?: ""
            val name = node.name?.lowercase().orEmpty()
            if (mime.startsWith("image/") || name.endsWith(".png") || name.endsWith(".jpg") ||
                name.endsWith(".jpeg") || name.endsWith(".webp")
            ) {
                out.add(node.uri)
            }
        }
    }

    private fun importSingleUri(uri: Uri): SingleImportOutcome {
        val resolver = appContext.contentResolver
        val sha256 = try {
            resolver.openInputStream(uri)?.use { Sha256Hasher.hash(it) } ?: return SingleImportOutcome.Failed
        } catch (_: Throwable) {
            return SingleImportOutcome.Failed
        }

        val displayName = resolveDisplayName(resolver, uri) ?: "screenshot_${sha256.take(8)}.png"
        val imageFile = File(imagesDir, "$sha256.bin")
        val thumbFile = File(thumbsDir, "$sha256.jpg")

        // Copy raw bytes to app-private 0600 store if not already staged.
        if (!imageFile.exists()) {
            try {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(imageFile).use { output ->
                        input.copyTo(output, bufferSize = 16 * 1024)
                    }
                } ?: return SingleImportOutcome.Failed
                chmodOwnerOnly(imageFile, MODE_0600)
            } catch (_: Throwable) {
                imageFile.delete()
                return SingleImportOutcome.Failed
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
        val width = bounds.outWidth.coerceAtLeast(1)
        val height = bounds.outHeight.coerceAtLeast(1)

        val reservation = database.beginImport(
            contentSha256 = sha256,
            sourceUri = uri.toString(),
            localImagePath = imageFile.absolutePath,
            thumbnailPath = thumbFile.absolutePath,
            displayName = displayName,
            width = width,
            height = height,
        )

        if (reservation is BeginImportResult.Duplicate) {
            return SingleImportOutcome.Duplicate
        }
        val reserved = reservation as BeginImportResult.Reserved

        return try {
            val decoded = decodeSampledBitmap(imageFile, maxDim = 960)
            if (decoded != null && !thumbFile.exists()) {
                val thumb = createScaledThumbnail(decoded, maxDim = 420)
                FileOutputStream(thumbFile).use { out ->
                    thumb.compress(Bitmap.CompressFormat.JPEG, 86, out)
                }
                chmodOwnerOnly(thumbFile, MODE_0600)
                if (thumb !== decoded) thumb.recycle()
            }

            val ocrResult = ocrExtractor.extract(decoded, displayName)
            val vector = encoder.encodeImageAndText(decoded, ocrResult.fullText, displayName)
            decoded?.recycle()

            val committed = database.commitIndexResult(
                screenshotId = reserved.id,
                expectedGeneration = reserved.generation,
                ocrText = ocrResult.fullText,
                ocrBoxes = ocrResult.boxes,
                quantizedVector = vector,
            )
            if (committed) {
                SingleImportOutcome.Imported
            } else {
                // Item was deleted while indexing was in flight; clean private staged files.
                imageFile.delete()
                thumbFile.delete()
                SingleImportOutcome.StaleDeleted
            }
        } catch (_: Throwable) {
            database.markFailed(reserved.id, reserved.generation)
            SingleImportOutcome.Failed
        }
    }

    fun deleteScreenshotAndFiles(screenshotId: Long) {
        val paths = database.deleteScreenshot(screenshotId) ?: return
        File(paths.localImagePath).delete()
        File(paths.thumbnailPath).delete()
    }

    private fun resolveDisplayName(resolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return uri.lastPathSegment
        }
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    private fun createScaledThumbnail(src: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxDim) return src
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun chmodOwnerOnly(file: File, mode: Int) {
        try {
            Os.chmod(file.absolutePath, mode)
        } catch (_: Throwable) {
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    private enum class SingleImportOutcome {
        Imported,
        Duplicate,
        StaleDeleted,
        Failed,
    }

    companion object {
        private const val MAX_TREE_IMPORT_COUNT = 500
        private const val MODE_0600 = 384
        private const val MODE_0700 = 448
    }
}
