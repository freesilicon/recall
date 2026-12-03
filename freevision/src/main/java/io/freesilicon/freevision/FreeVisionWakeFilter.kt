// SPDX-License-Identifier: Apache-2.0
package io.freesilicon.freevision

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min

/**
 * Wake classification emitted by the native P-frame gate or silent CPU luma fallback.
 */
enum class WakeClass(val code: Int) {
    STATIC(0),
    SUBTLE(1),
    SCROLL(2),
    MOTION(3),
    KEYFRAME(4);

    companion object {
        fun fromCode(code: Int): WakeClass =
            entries.firstOrNull { it.code == code } ?: STATIC
    }
}

/**
 * Active evaluation backend for a frame decision.
 */
enum class WakeBackend(val code: Int) {
    HW_HEVC_CQ(0),
    HW_AV1_CQ(1),
    HW_QP_NORMALIZED_VBR(2),
    CPU_FALLBACK(3);

    companion object {
        fun fromCode(code: Int): WakeBackend =
            entries.firstOrNull { it.code == code } ?: CPU_FALLBACK
    }
}

/**
 * Immutable wake filter decision for a single captured frame.
 */
data class PFrameWakeDecision(
    val wakeClass: WakeClass,
    val shouldWake: Boolean,
    val backend: WakeBackend,
    val fallbackActive: Boolean,
    val effectiveBytes: Double,
    val qpDelta: Double,
    val usedRefQp: Double,
    val qpDriftDetected: Boolean,
    val rebaselined: Boolean,
    val cpuChangedTiles: Int,
    val cpuMaxTileSad: Double,
    val statusCode: Int
)

/**
 * Overlay layer descriptor for hardware DPU plane planning.
 */
data class DpuLayerSpec(
    val layerId: Int,
    val halFormat: Int,
    val width: Int,
    val height: Int,
    val stridePx: Int = 0,
    val strideBytes: Int = 0,
    val scaleX: Float = 1.0f,
    val scaleY: Float = 1.0f,
    val transform: Int = 0,
    val isDecoration: Boolean = false,
    val sramDmaUnits: Int = 0,
    val sramScalerUnits: Int = 0
)

/**
 * Summary of a 14-plane DPU overlay assignment plan.
 */
data class DpuOverlayPlan(
    val totalLayers: Int,
    val hwOverlayCount: Int,
    val hwRcdCount: Int,
    val gpuFallbackCount: Int,
    val usedKrgb: Int,
    val usedKrgbYuv: Int,
    val usedKrcd: Int,
    val activeKrgbYuvBudget: Int,
    val zeroGpuComposition: Boolean,
    val fallbackActive: Boolean,
    val statusCode: Int
)

/**
 * Lightweight JNI wrapper over `libfreevision.so` with silent CPU luma-diff and
 * GPU-composition fallback when hardware MediaCodec/DPU paths are unavailable.
 */
class FreeVisionWakeFilter(
    val width: Int,
    val height: Int,
    val bitrateMode: Int = BITRATE_MODE_CQ,
    val allowQpNormalizedVbr: Boolean = false,
    val encodingStatsLevel: Int = 1,
    val wakeOnScroll: Boolean = false
) : AutoCloseable {

    private var nativeHandle: Long = 0L
    private var fallbackOnly: Boolean = !nativeLoaded

    init {
        if (nativeLoaded && width > 0 && height > 0) {
            nativeHandle = nativeCreateGate(
                width = width,
                height = height,
                bitrateMode = bitrateMode,
                allowQpVbr = allowQpNormalizedVbr,
                statsLevel = encodingStatsLevel,
                wakeOnScroll = wakeOnScroll
            )
            if (nativeHandle == 0L) {
                fallbackOnly = true
            }
        } else {
            fallbackOnly = true
        }
    }

    val isHardwarePathActive: Boolean
        get() = !fallbackOnly && nativeHandle != 0L && nativeIsHardwarePathActive(nativeHandle)

    /**
     * Evaluates a frame using hardware encoder statistics when available, silently
     * falling back to deterministic CPU luma SAD tile-diff detection on failure.
     */
    fun evaluateWithFallback(
        hwCodecAvailable: Boolean,
        hwStatus: Int = STATUS_OK,
        frameBytes: Long = 0L,
        pictureType: Int = PICTURE_TYPE_P,
        qpAverage: Double = 11.0,
        hasQpStat: Boolean = false,
        prevLuma: ByteArray? = null,
        currLuma: ByteArray? = null,
        lumaWidth: Int = width,
        lumaHeight: Int = height,
        lumaStride: Int = lumaWidth
    ): PFrameWakeDecision {
        if (!fallbackOnly && nativeHandle != 0L) {
            val outDoubles = DoubleArray(4)
            val outInts = IntArray(8)
            val rc = nativeEvalWithFallback(
                handle = nativeHandle,
                hwCodecAvailable = hwCodecAvailable,
                hwStatus = hwStatus,
                frameBytes = frameBytes,
                pictureType = pictureType,
                qpAvg = qpAverage,
                hasQpStat = hasQpStat,
                prevLuma = prevLuma,
                currLuma = currLuma,
                lumaWidth = lumaWidth,
                lumaHeight = lumaHeight,
                lumaStride = lumaStride,
                outDoubles = outDoubles,
                outInts = outInts
            )
            return decodeDecision(outDoubles, outInts, rc)
        }
        return evaluateCpuLumaSadJvmFallback(prevLuma, currLuma, lumaWidth, lumaHeight, lumaStride)
    }

    /**
     * Evaluates direct luma ByteBuffers using the native CPU SAD fallback path.
     */
    fun evaluateLumaFallback(
        prevLuma: ByteBuffer?,
        currLuma: ByteBuffer?,
        lumaWidth: Int = width,
        lumaHeight: Int = height,
        lumaStride: Int = lumaWidth
    ): PFrameWakeDecision {
        if (!fallbackOnly && nativeHandle != 0L) {
            val outDoubles = DoubleArray(4)
            val outInts = IntArray(8)
            val rc = nativeEvalLumaDirect(
                handle = nativeHandle,
                prevLuma = prevLuma,
                currLuma = currLuma,
                lumaWidth = lumaWidth,
                lumaHeight = lumaHeight,
                lumaStride = lumaStride,
                outDoubles = outDoubles,
                outInts = outInts
            )
            return decodeDecision(outDoubles, outInts, rc)
        }
        val prevBytes = prevLuma?.toByteArray()
        val currBytes = currLuma?.toByteArray()
        return evaluateCpuLumaSadJvmFallback(prevBytes, currBytes, lumaWidth, lumaHeight, lumaStride)
    }

    /**
     * Plans hardware DPU overlay planes, silently marking GPU composition fallback
     * when hardware slots/SRAM are exhausted or [forceGpuFallback] is requested.
     */
    fun planDpuOverlays(
        layers: List<DpuLayerSpec>,
        writebackReservedPlanes: Int = 1,
        forceGpuFallback: Boolean = false
    ): DpuOverlayPlan {
        if (fallbackOnly) {
            return DpuOverlayPlan(
                totalLayers = layers.size,
                hwOverlayCount = 0,
                hwRcdCount = 0,
                gpuFallbackCount = layers.size,
                usedKrgb = 0,
                usedKrgbYuv = 0,
                usedKrcd = 0,
                activeKrgbYuvBudget = 0,
                zeroGpuComposition = layers.isEmpty(),
                fallbackActive = layers.isNotEmpty(),
                statusCode = STATUS_OK
            )
        }

        val count = layers.size
        val layersFlat = IntArray(count * 10)
        val scalesFlat = FloatArray(count * 2)
        for (i in 0 until count) {
            val l = layers[i]
            val bi = i * 10
            val bf = i * 2
            layersFlat[bi + 0] = l.layerId
            layersFlat[bi + 1] = l.halFormat
            layersFlat[bi + 2] = l.width
            layersFlat[bi + 3] = l.height
            layersFlat[bi + 4] = l.stridePx
            layersFlat[bi + 5] = l.strideBytes
            layersFlat[bi + 6] = l.transform
            layersFlat[bi + 7] = if (l.isDecoration) 1 else 0
            layersFlat[bi + 8] = l.sramDmaUnits
            layersFlat[bi + 9] = l.sramScalerUnits
            scalesFlat[bf + 0] = l.scaleX
            scalesFlat[bf + 1] = l.scaleY
        }
        val outStats = IntArray(10)
        val rc = nativePlanDpuOverlays(
            layersFlat = layersFlat,
            scalesFlat = scalesFlat,
            layerCount = count,
            writebackReserved = writebackReservedPlanes,
            forceGpuFallback = forceGpuFallback,
            outStats = outStats
        )
        return DpuOverlayPlan(
            totalLayers = outStats[0],
            hwOverlayCount = outStats[1],
            hwRcdCount = outStats[2],
            gpuFallbackCount = outStats[3],
            usedKrgb = outStats[4],
            usedKrgbYuv = outStats[5],
            usedKrcd = outStats[6],
            activeKrgbYuvBudget = outStats[7],
            zeroGpuComposition = outStats[8] != 0,
            fallbackActive = outStats[9] != 0,
            statusCode = rc
        )
    }

    fun validateNv12InputSize(
        frameWidth: Int,
        frameHeight: Int,
        stride: Int,
        sliceHeight: Int,
        capacityBytes: Long,
        queuedBytes: Long,
        zeroCopyAhb: Boolean
    ): Int {
        if (fallbackOnly) {
            if (zeroCopyAhb) return STATUS_OK
            val tightBytes = frameWidth.toLong() * frameHeight.toLong() * 3L / 2L
            return when {
                queuedBytes > capacityBytes -> -5
                queuedBytes < tightBytes -> -6
                else -> STATUS_OK
            }
        }
        return nativeValidateNv12InputSize(
            frameWidth, frameHeight, stride, sliceHeight, capacityBytes, queuedBytes, zeroCopyAhb
        )
    }

    override fun close() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeHandle = 0L
            if (nativeLoaded) {
                nativeDestroyGate(handle)
            }
        }
    }

    private fun decodeDecision(outDoubles: DoubleArray, outInts: IntArray, rc: Int): PFrameWakeDecision {
        return PFrameWakeDecision(
            wakeClass = WakeClass.fromCode(outInts[0]),
            shouldWake = outInts[1] != 0,
            backend = WakeBackend.fromCode(outInts[2]),
            fallbackActive = outInts[3] != 0,
            effectiveBytes = outDoubles[0],
            qpDelta = outDoubles[1],
            usedRefQp = outDoubles[2],
            qpDriftDetected = outInts[4] != 0,
            rebaselined = outInts[5] != 0,
            cpuChangedTiles = outInts[6],
            cpuMaxTileSad = outDoubles[3],
            statusCode = if (rc != STATUS_OK) rc else outInts[7]
        )
    }

    private fun evaluateCpuLumaSadJvmFallback(
        prevLuma: ByteArray?,
        currLuma: ByteArray?,
        lumaWidth: Int,
        lumaHeight: Int,
        lumaStride: Int
    ): PFrameWakeDecision {
        if (currLuma == null || lumaWidth <= 0 || lumaHeight <= 0) {
            return PFrameWakeDecision(
                wakeClass = WakeClass.STATIC,
                shouldWake = false,
                backend = WakeBackend.CPU_FALLBACK,
                fallbackActive = true,
                effectiveBytes = 0.0,
                qpDelta = 0.0,
                usedRefQp = 11.0,
                qpDriftDetected = false,
                rebaselined = false,
                cpuChangedTiles = 0,
                cpuMaxTileSad = 0.0,
                statusCode = STATUS_OK
            )
        }
        if (prevLuma == null) {
            return PFrameWakeDecision(
                wakeClass = WakeClass.KEYFRAME,
                shouldWake = false,
                backend = WakeBackend.CPU_FALLBACK,
                fallbackActive = true,
                effectiveBytes = 0.0,
                qpDelta = 0.0,
                usedRefQp = 11.0,
                qpDriftDetected = false,
                rebaselined = false,
                cpuChangedTiles = 0,
                cpuMaxTileSad = 0.0,
                statusCode = STATUS_OK
            )
        }

        val stride = if (lumaStride <= 0) lumaWidth else lumaStride
        val requiredBytes = (lumaHeight.toLong() - 1L) * stride.toLong() + lumaWidth.toLong()
        if (stride < lumaWidth ||
            prevLuma.size.toLong() < requiredBytes ||
            currLuma.size.toLong() < requiredBytes
        ) {
            return PFrameWakeDecision(
                wakeClass = WakeClass.STATIC,
                shouldWake = false,
                backend = WakeBackend.CPU_FALLBACK,
                fallbackActive = true,
                effectiveBytes = 0.0,
                qpDelta = 0.0,
                usedRefQp = 11.0,
                qpDriftDetected = false,
                rebaselined = false,
                cpuChangedTiles = 0,
                cpuMaxTileSad = 0.0,
                statusCode = STATUS_OK
            )
        }

        val tileSize = 16
        var changedTiles = 0
        var totalTiles = 0
        var totalSad = 0L
        var maxTileSad = 0.0

        var ty = 0
        while (ty < lumaHeight) {
            val th = min(tileSize, lumaHeight - ty)
            var tx = 0
            while (tx < lumaWidth) {
                val tw = min(tileSize, lumaWidth - tx)
                var tileSad = 0L
                for (y in 0 until th) {
                    val rowOff = (ty + y) * stride + tx
                    for (x in 0 until tw) {
                        val c = currLuma[rowOff + x].toInt() and 0xFF
                        val p = prevLuma[rowOff + x].toInt() and 0xFF
                        tileSad += abs(c - p)
                    }
                }
                val tileMean = tileSad.toDouble() / (tw * th).toDouble()
                if (tileMean > maxTileSad) maxTileSad = tileMean
                if (tileMean > 1.5) changedTiles++
                totalSad += tileSad
                totalTiles++
                tx += tileSize
            }
            ty += tileSize
        }

        val changedRatio = if (totalTiles > 0) changedTiles.toDouble() / totalTiles.toDouble() else 0.0
        val meanSad = totalSad.toDouble() / (lumaWidth.toDouble() * lumaHeight.toDouble())
        val wakeClass = when {
            changedTiles == 0 -> WakeClass.STATIC
            changedRatio <= 0.04 -> WakeClass.SUBTLE
            changedRatio <= 0.35 -> WakeClass.SCROLL
            else -> WakeClass.MOTION
        }
        val shouldWake = when (wakeClass) {
            WakeClass.MOTION -> true
            WakeClass.SCROLL -> wakeOnScroll
            else -> false
        }

        return PFrameWakeDecision(
            wakeClass = wakeClass,
            shouldWake = shouldWake,
            backend = WakeBackend.CPU_FALLBACK,
            fallbackActive = true,
            effectiveBytes = meanSad,
            qpDelta = 0.0,
            usedRefQp = 11.0,
            qpDriftDetected = false,
            rebaselined = false,
            cpuChangedTiles = changedTiles,
            cpuMaxTileSad = maxTileSad,
            statusCode = STATUS_OK
        )
    }

    private fun ByteBuffer.toByteArray(): ByteArray {
        val dup = duplicate()
        dup.clear()
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return arr
    }

    private external fun nativeCreateGate(
        width: Int,
        height: Int,
        bitrateMode: Int,
        allowQpVbr: Boolean,
        statsLevel: Int,
        wakeOnScroll: Boolean
    ): Long

    private external fun nativeDestroyGate(handle: Long)

    private external fun nativeEvalWithFallback(
        handle: Long,
        hwCodecAvailable: Boolean,
        hwStatus: Int,
        frameBytes: Long,
        pictureType: Int,
        qpAvg: Double,
        hasQpStat: Boolean,
        prevLuma: ByteArray?,
        currLuma: ByteArray?,
        lumaWidth: Int,
        lumaHeight: Int,
        lumaStride: Int,
        outDoubles: DoubleArray,
        outInts: IntArray
    ): Int

    private external fun nativeEvalLumaDirect(
        handle: Long,
        prevLuma: ByteBuffer?,
        currLuma: ByteBuffer?,
        lumaWidth: Int,
        lumaHeight: Int,
        lumaStride: Int,
        outDoubles: DoubleArray,
        outInts: IntArray
    ): Int

    private external fun nativePlanDpuOverlays(
        layersFlat: IntArray,
        scalesFlat: FloatArray,
        layerCount: Int,
        writebackReserved: Int,
        forceGpuFallback: Boolean,
        outStats: IntArray
    ): Int

    private external fun nativeValidateNv12InputSize(
        width: Int,
        height: Int,
        stride: Int,
        sliceHeight: Int,
        capacity: Long,
        queuedBytes: Long,
        zeroCopyAhb: Boolean
    ): Int

    private external fun nativeIsHardwarePathActive(handle: Long): Boolean

    companion object {
        const val STATUS_OK = 0
        const val BITRATE_MODE_CQ = 0
        const val BITRATE_MODE_VBR = 1
        const val BITRATE_MODE_CBR = 2
        const val PICTURE_TYPE_I = 1
        const val PICTURE_TYPE_P = 2

        private val nativeLoaded: Boolean = try {
            System.loadLibrary("freevision")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
}
