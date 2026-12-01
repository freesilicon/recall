package org.freesilicon.recall.engine

import android.graphics.Bitmap
import org.freesilicon.recall.model.OcrBox
import java.util.Locale
import kotlin.math.sqrt

data class OcrExtractionResult(
    val fullText: String,
    val boxes: List<OcrBox>,
)

interface VisionTextEncoder {
    fun encodeText(text: String): QuantizedVector
    fun encodeImageAndText(bitmap: Bitmap?, ocrText: String, displayName: String): QuantizedVector
}

interface OcrExtractor {
    fun extract(bitmap: Bitmap?, displayName: String): OcrExtractionResult
}

/**
 * Deterministic Days 1-2 local encoder producing 512-d INT8 embeddings from character
 * trigrams, word tokens, and downsampled visual luminance/chrominance histograms.
 * Replaced cleanly by the quantized MobileCLIP/SigLIP INT8 tower on FreeSched in Days 3-5.
 */
class LocalDeterministicEncoder : VisionTextEncoder {

    override fun encodeText(text: String): QuantizedVector {
        val vec = FloatArray(VectorMath.EMBEDDING_DIM)
        accumulateTextFeatures(text, vec, weight = 1.0f)
        l2Normalize(vec)
        return VectorMath.quantize(vec)
    }

    override fun encodeImageAndText(
        bitmap: Bitmap?,
        ocrText: String,
        displayName: String,
    ): QuantizedVector {
        val vec = FloatArray(VectorMath.EMBEDDING_DIM)
        accumulateTextFeatures(ocrText, vec, weight = 1.0f)
        accumulateTextFeatures(displayName, vec, weight = 0.35f)
        if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
            accumulateVisualSignature(bitmap, vec, weight = 0.25f)
        }
        l2Normalize(vec)
        return VectorMath.quantize(vec)
    }

    private fun accumulateTextFeatures(raw: String, out: FloatArray, weight: Float) {
        if (raw.isBlank()) return
        val normalized = raw.lowercase(Locale.ROOT)
        val tokens = TOKEN_REGEX.findAll(normalized).map { it.value }.toList()
        for (token in tokens) {
            val idx = positiveMod(fnv1a(token), VectorMath.EMBEDDING_DIM)
            val sign = if ((fnv1a("s:$token") and 1) == 0) 1f else -1f
            out[idx] += sign * weight * 1.4f
            if (token.length >= 3) {
                for (i in 0..token.length - 3) {
                    val tri = token.substring(i, i + 3)
                    val tIdx = positiveMod(fnv1a(tri), VectorMath.EMBEDDING_DIM)
                    val tSign = if ((fnv1a("t:$tri") and 1) == 0) 1f else -1f
                    out[tIdx] += tSign * weight * 0.45f
                }
            }
        }
    }

    private fun accumulateVisualSignature(bitmap: Bitmap, out: FloatArray, weight: Float) {
        val grid = 4
        val stepX = (bitmap.width / grid).coerceAtLeast(1)
        val stepY = (bitmap.height / grid).coerceAtLeast(1)
        var bucket = 0
        var gy = 0
        while (gy < bitmap.height && bucket < 16) {
            var gx = 0
            while (gx < bitmap.width && bucket < 16) {
                val pixel = bitmap.getPixel(gx, gy)
                val r = ((pixel ushr 16) and 0xFF) / 255f
                val g = ((pixel ushr 8) and 0xFF) / 255f
                val b = (pixel and 0xFF) / 255f
                val base = (VectorMath.EMBEDDING_DIM - 48) + bucket * 3
                out[base] += (r - 0.5f) * weight
                out[base + 1] += (g - 0.5f) * weight
                out[base + 2] += (b - 0.5f) * weight
                bucket++
                gx += stepX
            }
            gy += stepY
        }
    }

    private fun l2Normalize(vec: FloatArray) {
        var sum = 0.0
        for (v in vec) sum += v.toDouble() * v.toDouble()
        val norm = sqrt(sum).toFloat()
        if (norm > 1e-8f) {
            for (i in vec.indices) vec[i] /= norm
        }
    }

    private fun fnv1a(s: String): Int {
        var h = -2128831035
        for (ch in s) {
            h = h xor ch.code
            h *= 16777619
        }
        return h
    }

    private fun positiveMod(value: Int, mod: Int): Int {
        val m = value % mod
        return if (m < 0) m + mod else m
    }

    companion object {
        private val TOKEN_REGEX = Regex("[a-z0-9]{2,}")
    }
}

/**
 * Days 1-2 filename/metadata OCR stub hook until the bundled on-device OCR model lands
 * in Days 3-5. Produces clean normalized bounding regions without fabricating fake words.
 */
class FilenameSeedOcrExtractor : OcrExtractor {
    override fun extract(bitmap: Bitmap?, displayName: String): OcrExtractionResult {
        val cleanName = displayName
            .substringBeforeLast('.')
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
        if (cleanName.isBlank()) {
            return OcrExtractionResult("", emptyList())
        }
        return OcrExtractionResult(
            fullText = cleanName,
            boxes = listOf(
                OcrBox(
                    text = cleanName,
                    left = 0.08f,
                    top = 0.08f,
                    right = 0.92f,
                    bottom = 0.22f,
                ),
            ),
        )
    }
}
