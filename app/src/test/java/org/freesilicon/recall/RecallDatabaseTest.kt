package org.freesilicon.recall

import android.content.Context
import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import org.freesilicon.recall.engine.LocalDeterministicEncoder
import org.freesilicon.recall.engine.MobileClipOnnxEncoder
import org.freesilicon.recall.imports.ImportManager
import org.freesilicon.recall.model.OcrBox
import org.freesilicon.recall.model.ScreenshotStatus
import org.freesilicon.recall.store.BeginImportResult
import org.freesilicon.recall.store.RecallDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecallDatabaseTest {

    private lateinit var context: Context
    private lateinit var db: RecallDatabase
    private val encoder = LocalDeterministicEncoder()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("test_recall.db")
        db = RecallDatabase(context, "test_recall.db")
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase("test_recall.db")
    }

    @Test
    fun sha256DeduplicationSkipsDuplicateImports() {
        val first = db.beginImport(
            contentSha256 = "deadbeef01",
            sourceUri = "content://picker/1",
            localImagePath = "/tmp/1.bin",
            thumbnailPath = "/tmp/1.jpg",
            displayName = "wifi_note.png",
            width = 1080,
            height = 1920,
        )
        assertTrue(first is BeginImportResult.Reserved)
        val reserved = first as BeginImportResult.Reserved

        val second = db.beginImport(
            contentSha256 = "deadbeef01",
            sourceUri = "content://picker/99",
            localImagePath = "/tmp/99.bin",
            thumbnailPath = "/tmp/99.jpg",
            displayName = "wifi_note_copy.png",
            width = 1080,
            height = 1920,
        )
        assertTrue(second is BeginImportResult.Duplicate)
        assertEquals(reserved.id, (second as BeginImportResult.Duplicate).existingId)
        assertEquals(1, db.getAllScreenshots().size)
    }

    @Test
    fun deleteWhileIndexingNeverResurrectsOnLateCommit() {
        val reserved = db.beginImport(
            contentSha256 = "cafebabe02",
            sourceUri = "content://picker/2",
            localImagePath = "/tmp/2.bin",
            thumbnailPath = "/tmp/2.jpg",
            displayName = "secret_receipt.png",
            width = 1080,
            height = 1920,
        ) as BeginImportResult.Reserved

        // User deletes screenshot while NPU/GPU indexing is still in flight.
        val deleted = db.deleteScreenshot(reserved.id)
        assertNotNull(deleted)
        assertNull(db.getScreenshotById(reserved.id))

        // Late indexing worker finishes and attempts to commit with stale generation.
        val vec = encoder.encodeImageAndText(null, "Order total 42.00", "secret_receipt.png")
        val committed = db.commitIndexResult(
            screenshotId = reserved.id,
            expectedGeneration = reserved.generation,
            ocrText = "Order total 42.00",
            ocrBoxes = listOf(OcrBox("Order total 42.00", 0.1f, 0.2f, 0.9f, 0.3f)),
            quantizedVector = vec,
        )

        assertFalse("Late commit after delete must fail closed", committed)
        assertEquals(0, db.getAllScreenshots().size)
        assertEquals(0, db.countFtsRows())
        assertEquals(0, db.countEmbeddingRows())

        // Re-importing same hash gets a strictly newer generation, and stale token still fails.
        val reimported = db.beginImport(
            contentSha256 = "cafebabe02",
            sourceUri = "content://picker/2",
            localImagePath = "/tmp/2.bin",
            thumbnailPath = "/tmp/2.jpg",
            displayName = "secret_receipt.png",
            width = 1080,
            height = 1920,
        ) as BeginImportResult.Reserved

        assertTrue(reimported.generation > reserved.generation)
        val staleCommitOnNewRow = db.commitIndexResult(
            screenshotId = reimported.id,
            expectedGeneration = reserved.generation,
            ocrText = "stale overwrite",
            ocrBoxes = emptyList(),
            quantizedVector = vec,
        )
        assertFalse(staleCommitOnNewRow)
        assertEquals(ScreenshotStatus.INDEXING, db.getScreenshotById(reimported.id)?.status)
    }

    @Test
    fun hybridFts5AndQuantizedCosineSearchRanksRelevantMatchFirst() {
        val wifi = db.beginImport(
            contentSha256 = "hash_wifi",
            sourceUri = "content://picker/10",
            localImagePath = "/tmp/10.bin",
            thumbnailPath = "/tmp/10.jpg",
            displayName = "guest_wifi.png",
            width = 1080,
            height = 1920,
        ) as BeginImportResult.Reserved
        val wifiText = "Guest Wi-Fi network FreeSilicon-Lab password quartz-lattice"
        assertTrue(
            db.commitIndexResult(
                screenshotId = wifi.id,
                expectedGeneration = wifi.generation,
                ocrText = wifiText,
                ocrBoxes = listOf(OcrBox("password quartz-lattice", 0.12f, 0.40f, 0.85f, 0.50f)),
                quantizedVector = encoder.encodeImageAndText(null, wifiText, "guest_wifi.png"),
            ),
        )

        val parcel = db.beginImport(
            contentSha256 = "hash_parcel",
            sourceUri = "content://picker/11",
            localImagePath = "/tmp/11.bin",
            thumbnailPath = "/tmp/11.jpg",
            displayName = "parcel_label.png",
            width = 1080,
            height = 1920,
        ) as BeginImportResult.Reserved
        val parcelText = "Return shipping label tracking 1Z999AA10123456784"
        assertTrue(
            db.commitIndexResult(
                screenshotId = parcel.id,
                expectedGeneration = parcel.generation,
                ocrText = parcelText,
                ocrBoxes = listOf(OcrBox("tracking 1Z999AA10123456784", 0.1f, 0.2f, 0.8f, 0.3f)),
                quantizedVector = encoder.encodeImageAndText(null, parcelText, "parcel_label.png"),
            ),
        )

        val results = db.search("quartz wifi password", encoder.encodeText("quartz wifi password"))
        assertTrue(results.isNotEmpty())
        assertEquals(wifi.id, results.first().screenshot.id)
        assertTrue(results.first().lexicalScore > 0f)
        assertTrue(results.first().semanticScore > 0f)
        assertEquals("password quartz-lattice", results.first().matchedBox?.text)
    }

    @Test
    fun deleteAfterIndexingRemovesFtsAndEmbeddingRowsCleanly() {
        val reserved = db.beginImport(
            contentSha256 = "hash_delete_after_index",
            sourceUri = "content://picker/77",
            localImagePath = "/tmp/77.bin",
            thumbnailPath = "/tmp/77.jpg",
            displayName = "boarding_pass.png",
            width = 1080,
            height = 1920,
        ) as BeginImportResult.Reserved
        val text = "Flight FS204 Gate B14 Seat 12A"
        assertTrue(
            db.commitIndexResult(
                screenshotId = reserved.id,
                expectedGeneration = reserved.generation,
                ocrText = text,
                ocrBoxes = listOf(OcrBox("Gate B14", 0.1f, 0.2f, 0.8f, 0.3f)),
                quantizedVector = encoder.encodeImageAndText(null, text, "boarding_pass.png"),
            ),
        )
        assertEquals(1, db.countFtsRows())
        assertEquals(1, db.countEmbeddingRows())

        assertNotNull(db.deleteScreenshot(reserved.id))
        assertEquals(0, db.getAllScreenshots().size)
        assertEquals("FTS row must be deleted via integer binding", 0, db.countFtsRows())
        assertEquals(0, db.countEmbeddingRows())
        assertTrue(db.search("Gate B14", encoder.encodeText("Gate B14")).isEmpty())
    }

    @Test
    fun databaseFileExistsWithPrivateStorage() {
        db.writableDatabase
        val dbFile: File = context.getDatabasePath("test_recall.db")
        assertTrue(dbFile.exists())
    }

    @Test
    fun domainStopwordScrubbingAndPromptFramingWorkCleanly() {
        assertEquals(listOf("dog"), RecallDatabase.extractSearchTokens("photo of a dog"))
        assertEquals(listOf("blue", "van"), RecallDatabase.extractSearchTokens("screenshot of my blue van"))
        assertEquals(listOf("screenshot"), RecallDatabase.extractSearchTokens("screenshot"))

        assertEquals(
            listOf("phone", "a photo of a phone"),
            MobileClipOnnxEncoder.buildVisualPrompts("phone"),
        )
        assertEquals(
            listOf("the red car", "a photo of the red car"),
            MobileClipOnnxEncoder.buildVisualPrompts("the red car"),
        )
        assertEquals(
            listOf("4829"),
            MobileClipOnnxEncoder.buildVisualPrompts("4829"),
        )
        assertEquals(
            listOf("a photo of a dog"),
            MobileClipOnnxEncoder.buildVisualPrompts("a photo of a dog"),
        )
    }

    @Test
    fun exifOrientationRotatesPortraitCameraBitmapsUpright() {
        val landscape = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        val rotated = ImportManager.applyExifOrientation(landscape, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(20, rotated.width)
        assertEquals(40, rotated.height)

        val unchanged = ImportManager.applyExifOrientation(rotated, ExifInterface.ORIENTATION_NORMAL)
        assertEquals(20, unchanged.width)
        assertEquals(40, unchanged.height)
    }

    @Test
    fun letterboxPreprocessorPreservesFullFrameWithNeutralGrayBars() {
        val tall = Bitmap.createBitmap(100, 400, Bitmap.Config.ARGB_8888)
        tall.eraseColor(android.graphics.Color.RED)
        val clip = MobileClipOnnxEncoder(context, encoder)
        val nchw = clip.preprocessImageLetterbox(tall)
        val plane = MobileClipOnnxEncoder.IMAGE_SIZE * MobileClipOnnxEncoder.IMAGE_SIZE
        assertEquals(3 * plane, nchw.size)
        // Top-left corner (0,0) is inside the left letterbox bar -> neutral gray (~128/255).
        assertTrue(nchw[0] in 0.45f..0.55f)
        assertTrue(nchw[plane] in 0.45f..0.55f)
        assertTrue(nchw[2 * plane] in 0.45f..0.55f)
        // Center pixel (128,128) is inside the red image -> R ~ 1.0, G ~ 0.0, B ~ 0.0.
        val centerIdx = 128 * MobileClipOnnxEncoder.IMAGE_SIZE + 128
        assertTrue(nchw[centerIdx] > 0.9f)
        assertTrue(nchw[plane + centerIdx] < 0.1f)
        assertTrue(nchw[2 * plane + centerIdx] < 0.1f)
    }
}
