package org.freesilicon.recall

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.freesilicon.recall.card.HardwareCardRenderer
import org.freesilicon.recall.engine.FilenameSeedOcrExtractor
import org.freesilicon.recall.engine.FreeSchedEngine
import org.freesilicon.recall.engine.LocalDeterministicEncoder
import org.freesilicon.recall.imports.ImportManager
import org.freesilicon.recall.store.RecallDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecallImportAndCardTest {

    @Test
    fun mergedManifestContainsZeroPlatformPermissions() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS,
        )
        val requested = pkgInfo.requestedPermissions?.toList().orEmpty()
        val platformPerms = requested.filter { !it.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }
        assertTrue(
            "Recall must declare zero platform permissions, found: $platformPerms",
            platformPerms.isEmpty(),
        )
        assertFalse(requested.contains(android.Manifest.permission.INTERNET))
        assertFalse(requested.contains(android.Manifest.permission.ACCESS_NETWORK_STATE))
        assertFalse(requested.contains(android.Manifest.permission.READ_MEDIA_IMAGES))
        assertFalse(requested.contains(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE))
    }

    @Test
    fun importManagerDeduplicatesAndDeletesPrivateFiles() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("import_test.db")
        val db = RecallDatabase(context, "import_test.db")
        val manager = ImportManager(
            context = context,
            database = db,
            encoder = LocalDeterministicEncoder(),
            ocrExtractor = FilenameSeedOcrExtractor(),
        )

        val tempPng = File(context.cacheDir, "wifi_sticky_note.png")
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        FileOutputStream(tempPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val uri = Uri.fromFile(tempPng)
        val summary = manager.importUris(listOf(uri, uri))
        assertEquals(1, summary.importedCount)
        assertEquals(1, summary.duplicateCount)
        assertEquals(0, summary.failedCount)

        val records = db.getAllScreenshots()
        assertEquals(1, records.size)
        val rec = records.first()
        assertTrue(File(rec.localImagePath).exists())
        assertTrue(File(rec.thumbnailPath).exists())

        manager.deleteScreenshotAndFiles(rec.id)
        assertTrue(db.getAllScreenshots().isEmpty())
        assertFalse(File(rec.localImagePath).exists())
        assertFalse(File(rec.thumbnailPath).exists())
        db.close()
        context.deleteDatabase("import_test.db")
    }

    @Test
    fun freeSchedEngineReportsHonestFallbackWhenNpuUnavailable() {
        val snapshot = FreeSchedEngine().discoverAndMeasure()
        assertFalse(snapshot.npuAccelerated)
        assertTrue(snapshot.isHonestFallback)
        assertNull("Energy must not be fabricated when rail telemetry is absent", snapshot.mjPerImage)
        assertTrue(snapshot.backendLabel.contains("Fallback"))
    }

    @Test
    fun hardwareCardRendererWritesValidPng() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val snapshot = FreeSchedEngine().discoverAndMeasure()
        val pngFile = HardwareCardRenderer.writeCardPng(context, snapshot)
        assertTrue(pngFile.exists())
        assertTrue(pngFile.length() > 1024)
        val bytes = pngFile.readBytes()
        // PNG magic: 89 50 4E 47 0D 0A 1A 0A
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals('P'.code.toByte(), bytes[1])
        assertEquals('N'.code.toByte(), bytes[2])
        assertEquals('G'.code.toByte(), bytes[3])

        val darkPng = HardwareCardRenderer.writeCardPng(context, snapshot, darkMode = true)
        assertTrue(darkPng.exists() && darkPng.length() > 1024)
    }

    @Test
    fun themePrefsRoundTripsLightDarkAndSystem() {
        val context: Context = ApplicationProvider.getApplicationContext()
        org.freesilicon.recall.ui.theme.ThemePrefs.choose(context, org.freesilicon.recall.ui.theme.ThemeChoice.LIGHT)
        assertEquals(
            org.freesilicon.recall.ui.theme.ThemeChoice.LIGHT,
            org.freesilicon.recall.ui.theme.ThemePrefs.read(context),
        )
        org.freesilicon.recall.ui.theme.ThemePrefs.choose(context, org.freesilicon.recall.ui.theme.ThemeChoice.DARK)
        assertEquals(
            org.freesilicon.recall.ui.theme.ThemeChoice.DARK,
            org.freesilicon.recall.ui.theme.ThemePrefs.read(context),
        )
        org.freesilicon.recall.ui.theme.ThemePrefs.choose(context, org.freesilicon.recall.ui.theme.ThemeChoice.SYSTEM)
        assertEquals(
            org.freesilicon.recall.ui.theme.ThemeChoice.SYSTEM,
            org.freesilicon.recall.ui.theme.ThemePrefs.read(context),
        )
    }
}
