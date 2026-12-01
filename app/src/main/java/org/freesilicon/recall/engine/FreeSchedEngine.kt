package org.freesilicon.recall.engine

import android.os.Build
import com.freesilicon.freesched.AhbNnapiConfig
import com.freesilicon.freesched.AhbNnapiMode
import com.freesilicon.freesched.AhbNpuBackend
import com.freesilicon.freesched.AhbNpuDeviceInfo
import com.freesilicon.freesched.AhbNpuVendor
import com.freesilicon.freesched.FreeSchedAhbNnapiPipeline
import com.freesilicon.freesched.NnapiOpLowering
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import kotlin.math.max

interface FreeSchedBackendProbe {
    fun discoverAndMeasure(): HardwareTelemetrySnapshot
}

/**
 * Real FreeSched 16 KiB AAR hardware telemetry & calibration engine.
 *
 * Uses [FreeSchedAhbNnapiPipeline.discoverDevices] + AHardwareBuffer 0x1000000
 * multi-vendor NNAPI (`google-edgetpu`, `qti-htp`/`qti-dsp`, `mtk-neuron`/`mtk-mdla`),
 * and reports CPU/GPU fallback honestly whenever NPU acceleration is unavailable.
 */
class FreeSchedEngine : FreeSchedBackendProbe {

    override fun discoverAndMeasure(): HardwareTelemetrySnapshot {
        val deviceModel = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Android Device" }
        val androidRelease = "Android ${Build.VERSION.RELEASE ?: "15"} (API ${Build.VERSION.SDK_INT})"

        val cpuBaselineMs = runCpuCalibrationMs()

        return try {
            val devices: List<AhbNpuDeviceInfo> = FreeSchedAhbNnapiPipeline.discoverDevices()
            val config = AhbNnapiConfig(
                seqLen = 16,
                dIn = 64,
                dMid = 128,
                dOut = 64,
                slotCount = 2,
                allowSerialFallback = true,
                preferredVendor = AhbNpuVendor.NONE,
                preferredBackend = AhbNpuBackend.AUTO,
                opLowering = NnapiOpLowering.AUTO,
            )
            val w1 = FloatArray(config.dIn * config.dMid) { 0.01f }
            val w2 = FloatArray(config.dMid * config.dOut) { 0.01f }

            val startNs = System.nanoTime()
            var completed = 0
            val pipeline = FreeSchedAhbNnapiPipeline.create(config, w1, null, w2, null)
            val stats = pipeline.use { p ->
                val rc = p.enterHotLoop()
                if (rc == 0) {
                    repeat(CALIBRATION_IMAGES) {
                        val slot = p.acquireSlot()
                        if (slot >= 0) {
                            val token = p.submitGpuStage(slot)
                            p.handoffGpuToNpu(token)
                            p.completeSlot(token, 1000, 0)
                            completed++
                        }
                    }
                    p.exitHotLoop()
                }
                p.stats()
            }
            val elapsedMs = max(0.05f, (System.nanoTime() - startNs) / 1_000_000f)
            val msPerImg = if (completed > 0) elapsedMs / completed else null
            val imgPerSec = if (msPerImg != null && msPerImg > 0f) 1000f / msPerImg else null

            val vendorLabel = formatVendor(stats.activeVendor)
            val isNpu = stats.npuAcceleratorFound &&
                stats.activeMode == AhbNnapiMode.ASYNC_SYNC_FD &&
                stats.activeVendor != AhbNpuVendor.NONE
            val backendLabel = if (isNpu) {
                "$vendorLabel + Vulkan"
            } else if (stats.npuAcceleratorFound) {
                "$vendorLabel (Serial Fallback)"
            } else {
                "Vulkan GPU / CPU Fallback"
            }

            HardwareTelemetrySnapshot(
                backendLabel = backendLabel,
                vendorName = vendorLabel,
                activeMode = stats.activeMode.name,
                opLowering = stats.activeLowering.name,
                npuAccelerated = isNpu,
                syncFdAsyncSupported = stats.syncFdAsyncSupported,
                discoveredDevices = devices.map { "${it.name} (${formatVendor(it.vendor)})" },
                imagesPerSec = imgPerSec,
                msPerImage = msPerImg,
                mjPerImage = null, // Hardware energy counter wired in Days 3-5 battery/rail probe; never faked.
                gpuBaselineMsPerImage = if (!isNpu) msPerImg else null,
                cpuBaselineMsPerImage = cpuBaselineMs,
                speedupVsGpu = if (!isNpu) 1.0f else null,
                speedupVsCpu = if (msPerImg != null && msPerImg > 0f) cpuBaselineMs / msPerImg else null,
                calibrationStatus = if (isNpu) {
                    "Measured ($CALIBRATION_IMAGES-batch FreeSched AHB+NNAPI)"
                } else {
                    "Measured (Honest fallback — no NPU async rail)"
                },
                deviceModel = deviceModel,
                androidRelease = androidRelease,
                isHonestFallback = !isNpu,
            )
        } catch (t: Throwable) {
            // UnsatisfiedLinkError on non-arm64 JVM unit test hosts or missing NNAPI driver:
            // report honest CPU fallback without fabricated NPU numbers.
            val cpuImgPerSec = if (cpuBaselineMs > 0f) 1000f / cpuBaselineMs else null
            HardwareTelemetrySnapshot(
                backendLabel = "CPU Fallback",
                vendorName = "None (CPU)",
                activeMode = "SERIAL_FALLBACK",
                opLowering = "NONE",
                npuAccelerated = false,
                syncFdAsyncSupported = false,
                discoveredDevices = emptyList(),
                imagesPerSec = cpuImgPerSec,
                msPerImage = cpuBaselineMs,
                mjPerImage = null,
                gpuBaselineMsPerImage = null,
                cpuBaselineMsPerImage = cpuBaselineMs,
                speedupVsGpu = null,
                speedupVsCpu = 1.0f,
                calibrationStatus = "Honest CPU fallback (${t.javaClass.simpleName})",
                deviceModel = deviceModel,
                androidRelease = androidRelease,
                isHonestFallback = true,
            )
        }
    }

    private fun runCpuCalibrationMs(): Float {
        val a = ByteArray(VectorMath.EMBEDDING_DIM) { (it % 127).toByte() }
        val b = ByteArray(VectorMath.EMBEDDING_DIM) { ((it * 3) % 127).toByte() }
        val qA = QuantizedVector(a, 1f, 1000f)
        val qB = QuantizedVector(b, 1f, 1000f)
        val startNs = System.nanoTime()
        var acc = 0f
        repeat(CALIBRATION_IMAGES * 32) {
            acc += VectorMath.cosineSimilarity(qA, qB)
        }
        val elapsedMs = max(0.05f, (System.nanoTime() - startNs) / 1_000_000f)
        if (acc < 0f) return elapsedMs
        return elapsedMs / CALIBRATION_IMAGES
    }

    private fun formatVendor(vendor: AhbNpuVendor): String = when (vendor) {
        AhbNpuVendor.GOOGLE_EDGETPU -> "Google EdgeTPU"
        AhbNpuVendor.QUALCOMM_HTP -> "Qualcomm Hexagon HTP"
        AhbNpuVendor.MEDIATEK_APU -> "MediaTek APU"
        AhbNpuVendor.GENERIC_NNAPI -> "Android NNAPI"
        AhbNpuVendor.NONE -> "None"
    }

    companion object {
        const val CALIBRATION_IMAGES = 8
    }
}
