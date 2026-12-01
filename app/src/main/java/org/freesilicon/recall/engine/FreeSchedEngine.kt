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
 * Separates NNAPI device discovery from pipeline execution so discovered accelerators
 * (EdgeTPU, Hexagon HTP, MediaTek APU) are always reported honestly even when the
 * float32 smoke graph falls back to serial/CPU execution.
 */
class FreeSchedEngine : FreeSchedBackendProbe {

    override fun discoverAndMeasure(): HardwareTelemetrySnapshot {
        val deviceModel = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Android Device" }
        val androidRelease = "Android ${Build.VERSION.RELEASE ?: "15"} (API ${Build.VERSION.SDK_INT})"

        val cpuBaselineMs = runCpuCalibrationMs()

        // Step 1: Discover NNAPI devices independently so discovery survives pipeline fallback.
        val discovered: List<AhbNpuDeviceInfo> = try {
            FreeSchedAhbNnapiPipeline.discoverDevices()
        } catch (_: Throwable) {
            emptyList()
        }
        val discoveredLabels = discovered.map { "${it.name} (${formatVendor(it.vendor)})" }
        val primaryDevice = discovered.firstOrNull { it.vendor != AhbNpuVendor.NONE }

        // Step 2: Run bounded FreeSched AHB+NNAPI calibration.
        return try {
            val config = AhbNnapiConfig(
                seqLen = 16,
                dIn = 64,
                dMid = 128,
                dOut = 64,
                slotCount = 2,
                allowSerialFallback = true,
                preferredVendor = primaryDevice?.vendor ?: AhbNpuVendor.NONE,
                preferredBackend = AhbNpuBackend.AUTO,
                opLowering = primaryDevice?.preferredLowering ?: NnapiOpLowering.CONV1X1,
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
                            val doneRc = p.completeSlot(token, 1000, 0)
                            if (doneRc == 0) completed++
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
            val isNpu = completed > 0 &&
                stats.npuAcceleratorFound &&
                stats.activeMode == AhbNnapiMode.ASYNC_SYNC_FD &&
                stats.activeVendor != AhbNpuVendor.NONE
            val backendLabel = when {
                isNpu -> "$vendorLabel + Vulkan"
                stats.npuAcceleratorFound -> "$vendorLabel (Serial)"
                primaryDevice != null -> "${formatVendor(primaryDevice.vendor)} (Ready · CPU smoke)"
                else -> "Vulkan GPU / CPU Fallback"
            }

            HardwareTelemetrySnapshot(
                backendLabel = backendLabel,
                vendorName = vendorLabel,
                activeMode = stats.activeMode.name,
                opLowering = stats.activeLowering.name,
                npuAccelerated = isNpu,
                syncFdAsyncSupported = stats.syncFdAsyncSupported,
                discoveredDevices = discoveredLabels,
                imagesPerSec = imgPerSec,
                msPerImage = msPerImg,
                mjPerImage = null,
                gpuBaselineMsPerImage = null,
                cpuBaselineMsPerImage = cpuBaselineMs,
                speedupVsGpu = null,
                speedupVsCpu = null, // Apples-to-apples encoder speedup lands in Days 3-5; never compare disparate workloads.
                calibrationStatus = if (isNpu) {
                    "Measured ($completed-batch FreeSched AHB+NNAPI smoke)"
                } else {
                    "Measured (serial fallback — INT8 encoder lands Days 3–5)"
                },
                deviceModel = deviceModel,
                androidRelease = androidRelease,
                isHonestFallback = !isNpu,
            )
        } catch (t: Throwable) {
            val cpuImgPerSec = if (cpuBaselineMs > 0f) 1000f / cpuBaselineMs else null
            val vendorLabel = primaryDevice?.let { formatVendor(it.vendor) } ?: "None (CPU)"
            val backendLabel = if (primaryDevice != null) {
                "${formatVendor(primaryDevice.vendor)} detected · CPU fallback"
            } else {
                "CPU Fallback"
            }
            val reason = t.message?.take(64)?.ifBlank { null } ?: t.javaClass.simpleName
            HardwareTelemetrySnapshot(
                backendLabel = backendLabel,
                vendorName = vendorLabel,
                activeMode = "SERIAL_FALLBACK",
                opLowering = primaryDevice?.preferredLowering?.name ?: "NONE",
                npuAccelerated = false,
                syncFdAsyncSupported = primaryDevice?.supportsSyncFd ?: false,
                discoveredDevices = discoveredLabels,
                imagesPerSec = cpuImgPerSec,
                msPerImage = cpuBaselineMs,
                mjPerImage = null,
                gpuBaselineMsPerImage = null,
                cpuBaselineMsPerImage = cpuBaselineMs,
                speedupVsGpu = null,
                speedupVsCpu = null,
                calibrationStatus = "Honest CPU fallback ($reason)",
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
