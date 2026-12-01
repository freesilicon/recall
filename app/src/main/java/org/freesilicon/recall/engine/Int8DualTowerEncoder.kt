package org.freesilicon.recall.engine

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bundled INT8 dual-tower Vision+Text encoder backed by `dual_tower_int8.rcl1`
 * from the `:models_pack` Play Asset Delivery install-time pack.
 *
 * Extracts a 64-d normalized text/visual feature vector and runs the symmetric INT8
 * 2-layer projection (`W1: 64x128 -> ReLU -> centered W2: 128x512`) into a 512-d
 * L2-normalized INT8 `QuantizedVector`. Falls back cleanly to `LocalDeterministicEncoder`
 * if weights are unavailable.
 */
class Int8DualTowerEncoder(
    private val weights: DualTowerWeights?,
    private val fallback: VisionTextEncoder = LocalDeterministicEncoder(),
) : VisionTextEncoder {

    val isUsingBundledWeights: Boolean
        get() = weights != null && weights.dOut == VectorMath.EMBEDDING_DIM

    override fun encodeText(text: String): QuantizedVector {
        val w = weights ?: return fallback.encodeText(text)
        if (w.dOut != VectorMath.EMBEDDING_DIM) return fallback.encodeText(text)
        if (text.isBlank()) return VectorMath.quantize(FloatArray(VectorMath.EMBEDDING_DIM))

        val input = FloatArray(w.dIn)
        accumulateTextFeatures(text, input, weight = 1.0f)
        l2Normalize(input)
        return projectAndQuantize(input, w)
    }

    override fun encodeImageAndText(
        bitmap: Bitmap?,
        ocrText: String,
        displayName: String,
    ): QuantizedVector {
        val w = weights ?: return fallback.encodeImageAndText(bitmap, ocrText, displayName)
        if (w.dOut != VectorMath.EMBEDDING_DIM) {
            return fallback.encodeImageAndText(bitmap, ocrText, displayName)
        }

        val textVec = FloatArray(w.dIn)
        val hasOcr = ocrText.isNotBlank()
        if (hasOcr) accumulateTextFeatures(ocrText, textVec, weight = 1.0f)
        if (displayName.isNotBlank()) {
            accumulateTextFeatures(displayName, textVec, weight = if (hasOcr) 0.30f else 0.75f)
        }
        val textNorm = l2Normalize(textVec)

        val visualVec = FloatArray(w.dIn)
        val hasVisual = bitmap != null && bitmap.width > 0 && bitmap.height > 0
        if (hasVisual) {
            accumulateVisualFeatures(bitmap!!, visualVec)
        }
        val visualNorm = l2Normalize(visualVec)

        val combined = FloatArray(w.dIn)
        val textWeight = if (hasOcr) 0.85f else 0.65f
        val visualWeight = if (hasOcr) 0.15f else 0.35f
        for (i in combined.indices) {
            combined[i] = (if (textNorm > 1e-6f) textVec[i] * textWeight else 0f) +
                (if (visualNorm > 1e-6f) visualVec[i] * visualWeight else 0f)
        }
        val combinedNorm = l2Normalize(combined)
        if (combinedNorm <= 1e-6f) {
            return VectorMath.quantize(FloatArray(VectorMath.EMBEDDING_DIM))
        }
        return projectAndQuantize(combined, w)
    }

    private fun projectAndQuantize(input: FloatArray, w: DualTowerWeights): QuantizedVector {
        val dIn = w.dIn
        val dMid = w.dMid
        val dOut = w.dOut
        val w1 = w.w1
        val w2 = w.w2
        val s1 = w.scale1
        val s2 = w.scale2

        // Layer 1: INT8 matmul + ReLU
        val hidden = FloatArray(dMid)
        for (j in 0 until dMid) {
            var acc = 0f
            for (i in 0 until dIn) {
                acc += input[i] * w1[i * dMid + j].toFloat()
            }
            hidden[j] = max(0f, acc * s1)
        }

        // Zero-center hidden activations so unrelated queries stay near-orthogonal.
        var hiddenMean = 0f
        for (h in hidden) hiddenMean += h
        hiddenMean /= dMid.toFloat()
        for (j in 0 until dMid) {
            hidden[j] -= hiddenMean
        }

        // Layer 2: INT8 matmul -> 512-d embedding
        val out = FloatArray(dOut)
        for (k in 0 until dOut) {
            var acc = 0f
            for (j in 0 until dMid) {
                acc += hidden[j] * w2[j * dOut + k].toFloat()
            }
            out[k] = acc * s2
        }

        l2Normalize(out)
        return VectorMath.quantize(out)
    }

    private fun accumulateTextFeatures(raw: String, out: FloatArray, weight: Float) {
        val dim = out.size
        val normalized = raw.lowercase(Locale.ROOT)
        val tokens = TOKEN_REGEX.findAll(normalized).map { it.value }.toList()
        for (token in tokens) {
            val idx = positiveMod(fnv1a(token), dim)
            val sign = if ((fnv1a("s:$token") and 1) == 0) 1f else -1f
            out[idx] += sign * weight * 1.4f
            if (token.length >= 3) {
                for (i in 0..token.length - 3) {
                    val tri = token.substring(i, i + 3)
                    val tIdx = positiveMod(fnv1a(tri), dim)
                    val tSign = if ((fnv1a("t:$tri") and 1) == 0) 1f else -1f
                    out[tIdx] += tSign * weight * 0.45f
                }
            }
        }
    }

    private fun accumulateVisualFeatures(bitmap: Bitmap, out: FloatArray) {
        val grid = 4
        val stepX = (bitmap.width / grid).coerceAtLeast(1)
        val stepY = (bitmap.height / grid).coerceAtLeast(1)
        var bucket = 0
        var gy = 0
        while (gy < bitmap.height && bucket < 16) {
            var gx = 0
            while (gx < bitmap.width && bucket < 16) {
                val pixel = bitmap.getPixel(gx, gy)
                val r = ((pixel ushr 16) and 0xFF) / 255f - 0.5f
                val g = ((pixel ushr 8) and 0xFF) / 255f - 0.5f
                val b = (pixel and 0xFF) / 255f - 0.5f
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val base = (bucket * 4) % out.size
                out[base] += r
                if (base + 1 < out.size) out[base + 1] += g
                if (base + 2 < out.size) out[base + 2] += b
                if (base + 3 < out.size) out[base + 3] += luma
                bucket++
                gx += stepX
            }
            gy += stepY
        }
    }

    private fun l2Normalize(vec: FloatArray): Float {
        var sum = 0.0
        for (v in vec) sum += v.toDouble() * v.toDouble()
        val norm = sqrt(sum).toFloat()
        if (norm > 1e-8f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return norm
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
