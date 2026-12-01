package org.freesilicon.recall.engine

import android.content.Context
import android.content.res.AssetManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Symmetric INT8 dual-tower projection weights loaded from `recall_models/dual_tower_int8.rcl1`
 * (packaged via Play Asset Delivery `:models_pack` install-time asset pack).
 */
class DualTowerWeights(
    val dIn: Int,
    val dMid: Int,
    val dOut: Int,
    val scale1: Float,
    val scale2: Float,
    val w1: ByteArray,
    val w2: ByteArray,
) {
    /** Dequantize W1 (`dIn x dMid`) into row-major float32 for FreeSched FFN calibration. */
    fun dequantizeW1(): FloatArray {
        val out = FloatArray(w1.size)
        for (i in w1.indices) {
            out[i] = w1[i].toFloat() * scale1
        }
        return out
    }

    /**
     * Dequantize the first `outCols` columns of W2 (`dMid x dOut`) into a `dMid x outCols`
     * float32 matrix for apples-to-apples FreeSched calibration.
     */
    fun dequantizeW2Slice(outCols: Int): FloatArray {
        val cols = outCols.coerceIn(1, dOut)
        val out = FloatArray(dMid * cols)
        for (r in 0 until dMid) {
            val srcRow = r * dOut
            val dstRow = r * cols
            for (c in 0 until cols) {
                out[dstRow + c] = w2[srcRow + c].toFloat() * scale2
            }
        }
        return out
    }
}

class OcrGlyphTemplate(
    val char: Char,
    val vector: ByteArray,
    val norm: Float,
)

class OcrGlyphPack(
    val gridW: Int,
    val gridH: Int,
    val templates: List<OcrGlyphTemplate>,
)

/**
 * Loads verified RCL1 / OCR1 INT8 model packs from Android assets (Play Asset Delivery
 * install-time `:models_pack` in AABs and generated assets in debug APKs / Robolectric).
 */
object ModelPackLoader {
    const val DUAL_TOWER_ASSET = "recall_models/dual_tower_int8.rcl1"
    const val OCR_GLYPHS_ASSET = "recall_models/ocr_glyphs_int8.rcl1"

    private const val MAX_DIM = 4096
    private const val MAX_GLYPHS = 256
    private const val MAX_GRID = 32

    fun loadDualTower(context: Context): DualTowerWeights? =
        loadDualTower(context.assets)

    fun loadDualTower(assets: AssetManager): DualTowerWeights? = try {
        assets.open(DUAL_TOWER_ASSET).use { parseDualTower(it.readBytes()) }
    } catch (_: Throwable) {
        ModelPackLoader::class.java.classLoader
            ?.getResourceAsStream(DUAL_TOWER_ASSET)
            ?.use { parseDualTower(it.readBytes()) }
    }

    fun loadOcrGlyphs(context: Context): OcrGlyphPack? =
        loadOcrGlyphs(context.assets)

    fun loadOcrGlyphs(assets: AssetManager): OcrGlyphPack? = try {
        assets.open(OCR_GLYPHS_ASSET).use { parseOcrGlyphs(it.readBytes()) }
    } catch (_: Throwable) {
        ModelPackLoader::class.java.classLoader
            ?.getResourceAsStream(OCR_GLYPHS_ASSET)
            ?.use { parseOcrGlyphs(it.readBytes()) }
    }

    internal fun parseDualTower(bytes: ByteArray): DualTowerWeights? {
        if (bytes.size < 28) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        buf.get(magic)
        if (!magic.contentEquals(MAGIC_RCL1)) return null
        val version = buf.int
        val dIn = buf.int
        val dMid = buf.int
        val dOut = buf.int
        val scale1 = buf.float
        val scale2 = buf.float
        if (version != 1 || dIn !in 1..MAX_DIM || dMid !in 1..MAX_DIM || dOut !in 1..MAX_DIM) {
            return null
        }
        if (!scale1.isFinite() || !scale2.isFinite() || scale1 <= 0f || scale2 <= 0f) {
            return null
        }
        val w1Size = dIn.toLong() * dMid.toLong()
        val w2Size = dMid.toLong() * dOut.toLong()
        val expected = 28L + w1Size + w2Size
        if (bytes.size.toLong() != expected) return null

        val w1 = ByteArray(w1Size.toInt())
        val w2 = ByteArray(w2Size.toInt())
        buf.get(w1)
        buf.get(w2)
        return DualTowerWeights(dIn, dMid, dOut, scale1, scale2, w1, w2)
    }

    internal fun parseOcrGlyphs(bytes: ByteArray): OcrGlyphPack? {
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        buf.get(magic)
        if (!magic.contentEquals(MAGIC_OCR1)) return null
        val version = buf.int
        val count = buf.int
        val gridW = buf.int
        val gridH = buf.int
        if (version != 1 || count !in 1..MAX_GLYPHS || gridW !in 2..MAX_GRID || gridH !in 2..MAX_GRID) {
            return null
        }
        val vecLen = gridW * gridH
        val expected = 20L + count.toLong() * (1L + vecLen.toLong())
        if (bytes.size.toLong() != expected) return null

        val templates = ArrayList<OcrGlyphTemplate>(count)
        repeat(count) {
            val ch = (buf.get().toInt() and 0xFF).toChar()
            val vec = ByteArray(vecLen)
            buf.get(vec)
            var sumSq = 0.0
            for (v in vec) sumSq += v.toDouble() * v.toDouble()
            templates.add(OcrGlyphTemplate(ch, vec, sqrt(sumSq).toFloat()))
        }
        return OcrGlyphPack(gridW, gridH, templates)
    }

    private val MAGIC_RCL1 = byteArrayOf('R'.code.toByte(), 'C'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte())
    private val MAGIC_OCR1 = byteArrayOf('O'.code.toByte(), 'C'.code.toByte(), 'R'.code.toByte(), '1'.code.toByte())
}
