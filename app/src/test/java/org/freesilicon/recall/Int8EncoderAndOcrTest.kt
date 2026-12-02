package org.freesilicon.recall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.freesilicon.recall.engine.BitmapOcrExtractor
import org.freesilicon.recall.engine.ClipBpeTokenizer
import org.freesilicon.recall.engine.FreeSchedEngine
import org.freesilicon.recall.engine.Int8DualTowerEncoder
import org.freesilicon.recall.engine.MobileClipOnnxEncoder
import org.freesilicon.recall.engine.ModelPackLoader
import org.freesilicon.recall.engine.PaddleOcrOnnxExtractor
import org.freesilicon.recall.engine.VectorMath
import org.freesilicon.recall.store.RecallDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Int8EncoderAndOcrTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun modelPackLoaderParsesBundledPacksAndRejectsCorruptInputs() {
        val dual = ModelPackLoader.loadDualTower(context)
        assertNotNull("dual_tower_int8.rcl1 must load from generated assets", dual)
        assertEquals(64, dual!!.dIn)
        assertEquals(128, dual.dMid)
        assertEquals(512, dual.dOut)
        assertEquals(64 * 128, dual.w1.size)
        assertEquals(128 * 512, dual.w2.size)

        val glyphs = ModelPackLoader.loadOcrGlyphs(context)
        assertNotNull("ocr_glyphs_int8.rcl1 must load from generated assets", glyphs)
        assertEquals(8, glyphs!!.gridW)
        assertEquals(12, glyphs.gridH)
        assertTrue("Expected >= 40 glyph templates", glyphs.templates.size >= 40)

        assertNull(ModelPackLoader.parseDualTower(ByteArray(12)))
        assertNull(ModelPackLoader.parseOcrGlyphs(ByteArray(12)))
    }

    @Test
    fun int8DualTowerEncoderRanksMatchingQueriesAboveUnrelated() {
        val dual = ModelPackLoader.loadDualTower(context)!!
        val encoder = Int8DualTowerEncoder(dual)
        assertTrue(encoder.isUsingBundledWeights)

        val wifiDoc = encoder.encodeImageAndText(
            bitmap = null,
            ocrText = "GUEST WIFI PASSWORD SOLAR4829",
            displayName = "wifi_card.png",
        )
        val receiptDoc = encoder.encodeImageAndText(
            bitmap = null,
            ocrText = "COFFEE RECEIPT TOTAL 14.50 ESPRESSO",
            displayName = "cafe.png",
        )
        val query = encoder.encodeText("wifi password solar4829")

        assertEquals(VectorMath.EMBEDDING_DIM, wifiDoc.values.size)
        assertEquals(VectorMath.EMBEDDING_DIM, query.values.size)

        val simWifi = VectorMath.cosineSimilarity(query, wifiDoc)
        val simReceipt = VectorMath.cosineSimilarity(query, receiptDoc)
        assertTrue(
            "Expected matching Wi-Fi doc ($simWifi) to score well above unrelated receipt ($simReceipt)",
            simWifi > simReceipt + 0.15f,
        )
    }

    @Test
    fun bitmapOcrExtractorReadsLightAndDarkScreenshotsAndIgnoresBlank() {
        val glyphs = ModelPackLoader.loadOcrGlyphs(context)!!
        val ocr = BitmapOcrExtractor(glyphs)

        // 1. Light-theme screenshot (dark ink on white background)
        val lightBmp = renderTextBitmap(
            lines = listOf("WIFI 4829"),
            bgColor = Color.WHITE,
            fgColor = Color.BLACK,
        )
        val lightRes = ocr.extract(lightBmp, "light.png")
        lightBmp.recycle()

        assertTrue("Expected WIFI in light OCR: '${lightRes.fullText}'", lightRes.fullText.contains("WIFI"))
        assertTrue("Expected 4829 in light OCR: '${lightRes.fullText}'", lightRes.fullText.contains("4829"))
        assertTrue("Expected >= 2 word boxes", lightRes.boxes.size >= 2)
        for (box in lightRes.boxes) {
            assertTrue(box.left in 0f..1f && box.right in 0f..1f && box.right > box.left)
            assertTrue(box.top in 0f..1f && box.bottom in 0f..1f && box.bottom > box.top)
        }

        // 2. Dark-theme screenshot with decimal amount (light ink on charcoal background)
        val darkBmp = renderTextBitmap(
            lines = listOf("TRACK 14.50"),
            bgColor = Color.rgb(18, 20, 24),
            fgColor = Color.rgb(240, 244, 248),
        )
        val darkRes = ocr.extract(darkBmp, "dark.png")
        darkBmp.recycle()

        assertTrue("Expected TRACK in dark OCR: '${darkRes.fullText}'", darkRes.fullText.contains("TRACK"))
        assertTrue("Expected 14.50 in dark OCR: '${darkRes.fullText}'", darkRes.fullText.contains("14.50"))
        assertTrue(darkRes.boxes.isNotEmpty())

        // 3. Blank uniform screenshot must never fabricate boxes or text
        val blankBmp = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        blankBmp.eraseColor(Color.WHITE)
        val blankRes = ocr.extract(blankBmp, "blank.png")
        blankBmp.recycle()

        assertEquals("", blankRes.fullText)
        assertTrue(blankRes.boxes.isEmpty())
    }

    @Test
    fun freeSchedEngineApplesToApplesCalibrationIsHonestOnHost() {
        val dual = ModelPackLoader.loadDualTower(context)!!
        val engine = FreeSchedEngine(dual)
        val snap = engine.discoverAndMeasure()

        assertNotNull(snap.cpuBaselineMsPerImage)
        assertTrue(snap.cpuBaselineMsPerImage!! > 0f)
        assertFalse(snap.npuAccelerated)
        assertNull(snap.mjPerImage)
        assertNull(snap.speedupVsCpu)
        assertTrue(snap.isHonestFallback)
        assertTrue(
            "Expected INT8 pack tag in calibrationStatus: '${snap.calibrationStatus}'",
            snap.calibrationStatus.contains("INT8 pack"),
        )
    }

    @Test
    fun clipBpeTokenizerLoadsAndEncodesWithExactControlTokens() {
        val tok = ClipBpeTokenizer.load(context)
        assertNotNull("mobileclip_s0_tokenizer.json must load", tok)

        val ids = tok!!.encode("a red coffee mug")
        assertEquals(ClipBpeTokenizer.CONTEXT_LENGTH, ids.size)
        assertEquals(ClipBpeTokenizer.DEFAULT_BOS_ID.toLong(), ids[0])
        // "a", "red", "coffee", "mug" -> 4 tokens + BOS + EOS at index 5
        assertEquals(ClipBpeTokenizer.DEFAULT_EOS_ID.toLong(), ids[5])
        assertEquals(ClipBpeTokenizer.DEFAULT_PAD_ID.toLong(), ids[6])
        assertTrue(ids[1] != ids[2] && ids[2] != ids[3] && ids[3] != ids[4])
    }

    @Test
    fun mobileClipPreprocessorOutputsNormalizedNchw256() {
        val fallback = Int8DualTowerEncoder(ModelPackLoader.loadDualTower(context))
        val encoder = MobileClipOnnxEncoder(context, fallback)
        val bmp = Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(255, 128, 0))
        val nchw = encoder.preprocessImage(bmp)
        bmp.recycle()
        encoder.close()

        val plane = MobileClipOnnxEncoder.IMAGE_SIZE * MobileClipOnnxEncoder.IMAGE_SIZE
        assertEquals(3 * plane, nchw.size)
        assertEquals(1.0f, nchw[0], 0.01f)
        assertEquals(128f / 255f, nchw[plane], 0.01f)
        assertEquals(0.0f, nchw[2 * plane], 0.01f)
    }

    @Test
    fun paddleOcrCtcDecoderAndDbNetBoxExtractorWorkDeterministically() {
        val dict = listOf("W", "I", "F", "4", "8")
        // Sequence: [blank, W, W, blank, I, F, I, space, 4, 8] -> "WIFI 48"
        val steps = intArrayOf(0, 1, 1, 0, 2, 3, 2, 6, 4, 5)
        val logits = Array(steps.size) { t ->
            FloatArray(dict.size + 2) { c -> if (c == steps[t]) 10f else -2f }
        }
        assertEquals("WIFI 48", PaddleOcrOnnxExtractor.decodeCtc(logits, dict))

        // Synthetic 64x64 DBNet probability map with a single crisp text region at [10..40, 20..28]
        val w = 64
        val h = 64
        val prob = FloatArray(w * h)
        for (y in 20..28) {
            for (x in 10..40) {
                prob[y * w + x] = 0.85f
            }
        }
        val boxes = PaddleOcrOnnxExtractor.extractBoxesFromProbMap(prob, w, h)
        assertEquals(1, boxes.size)
        val b = boxes[0]
        assertTrue(b.left in 0f..0.2f && b.right in 0.6f..1f)
        assertTrue(b.top in 0.1f..0.35f && b.bottom in 0.4f..0.7f)
    }

    @Test
    fun queryIntentClassifierDistinguishesCodesFromVisualDescriptions() {
        assertTrue(RecallDatabase.isCodeOrIdentifierQuery("4829"))
        assertTrue(RecallDatabase.isCodeOrIdentifierQuery("1Z999AA10123456784"))
        assertTrue(RecallDatabase.isCodeOrIdentifierQuery("$27.50"))
        assertTrue(RecallDatabase.isCodeOrIdentifierQuery("Gate B14"))
        assertFalse(RecallDatabase.isCodeOrIdentifierQuery("blue van"))
        assertFalse(RecallDatabase.isCodeOrIdentifierQuery("misty lake"))
        assertFalse(RecallDatabase.isCodeOrIdentifierQuery("coffee receipt"))
    }

    private fun renderTextBitmap(
        lines: List<String>,
        bgColor: Int,
        fgColor: Int,
        pixelScale: Int = 4,
    ): Bitmap {
        val charW = 5 * pixelScale
        val charH = 7 * pixelScale
        val charGap = 2 * pixelScale
        val spaceGap = 5 * pixelScale
        val pad = 24
        val width = 420
        val height = pad * 2 + lines.size * (charH + 16)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(bgColor)

        var y = pad
        for (line in lines) {
            var x = pad
            for (ch in line) {
                if (ch == ' ') {
                    x += spaceGap
                    continue
                }
                val rows = TEST_GLYPHS[ch] ?: continue
                for (ry in rows.indices) {
                    val row = rows[ry]
                    for (rx in row.indices) {
                        if (row[rx] == '1') {
                            for (dy in 0 until pixelScale) {
                                for (dx in 0 until pixelScale) {
                                    val px = x + rx * pixelScale + dx
                                    val py = y + ry * pixelScale + dy
                                    if (px in 0 until width && py in 0 until height) {
                                        bmp.setPixel(px, py, fgColor)
                                    }
                                }
                            }
                        }
                    }
                }
                x += charW + charGap
            }
            y += charH + 16
        }
        return bmp
    }

    companion object {
        private val TEST_GLYPHS = mapOf(
            '0' to listOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
            '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
            '2' to listOf("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
            '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
            '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
            '.' to listOf("00000", "00000", "00000", "00000", "00000", "01100", "01100"),
            '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
            '9' to listOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
            'A' to listOf("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
            'C' to listOf("01110", "10001", "10000", "10000", "10000", "10001", "01110"),
            'F' to listOf("11111", "10000", "10000", "11110", "10000", "10000", "10000"),
            'I' to listOf("01110", "00100", "00100", "00100", "00100", "00100", "01110"),
            'K' to listOf("10001", "10010", "10100", "11000", "10100", "10010", "10001"),
            'R' to listOf("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
            'T' to listOf("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
            'W' to listOf("10001", "10001", "10001", "10101", "10101", "11011", "10001"),
        )
    }
}
