package org.freesilicon.recall.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class QuantizedVector(
    val values: ByteArray,
    val scale: Float,
    val norm: Float,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QuantizedVector) return false
        return scale == other.scale && norm == other.norm && values.contentEquals(other.values)
    }

    override fun hashCode(): Int {
        var result = values.contentHashCode()
        result = 31 * result + scale.hashCode()
        result = 31 * result + norm.hashCode()
        return result
    }
}

object VectorMath {
    const val EMBEDDING_DIM = 512

    fun quantize(vector: FloatArray): QuantizedVector {
        if (vector.isEmpty()) {
            return QuantizedVector(ByteArray(0), 1f, 0f)
        }
        var maxAbs = 0f
        for (v in vector) {
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
        }
        val scale = if (maxAbs > 1e-8f) maxAbs / 127f else 1f
        val quantized = ByteArray(vector.size)
        var sumSq = 0.0
        for (i in vector.indices) {
            val q = (vector[i] / scale).roundToInt().coerceIn(-127, 127)
            quantized[i] = q.toByte()
            sumSq += q.toDouble() * q.toDouble()
        }
        val norm = sqrt(sumSq).toFloat()
        return QuantizedVector(quantized, scale, norm)
    }

    fun cosineSimilarity(a: QuantizedVector, b: QuantizedVector): Float {
        if (a.values.isEmpty() || a.values.size != b.values.size) return 0f
        if (a.norm <= 1e-6f || b.norm <= 1e-6f) return 0f
        var dot = 0L
        val av = a.values
        val bv = b.values
        for (i in av.indices) {
            dot += av[i].toLong() * bv[i].toLong()
        }
        val denom = a.norm * b.norm
        val raw = if (denom > 0f) (dot.toFloat() / denom) else 0f
        return max(0f, raw.coerceAtMost(1f))
    }
}
