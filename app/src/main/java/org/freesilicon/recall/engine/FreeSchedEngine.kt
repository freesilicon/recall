package org.freesilicon.recall.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import com.freesilicon.freesched.AhbNnapiConfig
import com.freesilicon.freesched.AhbNnapiMode
import com.freesilicon.freesched.AhbNpuBackend
import com.freesilicon.freesched.AhbNpuDeviceInfo
import com.freesilicon.freesched.AhbNpuVendor
import com.freesilicon.freesched.FreeSchedAhbNnapiPipeline
import com.freesilicon.freesched.NnapiOpLowering
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import kotlin.math.abs
import kotlin.math.max

interface FreeSchedBackendProbe {
    fun discoverAndMeasure(): HardwareTelemetrySnapshot
}

/**
 * Real FreeSched 16 KiB AAR hardware telemetry & apples-to-apples calibration engine.
 *
 * Runs the exact same 8-image 2-layer FFN workload (`seqLen=16, dIn=64, dMid=128, dOut=64`)
 * using dequantized weights from `dual_tower_int8.rcl1` on both CPU and FreeSched AHB+NNAPI.
 * Separates NNAPI device discovery from pipeline execution so discovered accelerators
 * (EdgeTPU, Hexagon HTP, MediaTek APU) are always reported honestly, and never reports a
 * speedup ratio unless all 8 images complete on an NPU-accelerated async pipeline.
 */
class FreeSchedEngine(
    private val dualTowerWeights: DualTowerWeights? = null,
    private val context: Context? = null,
) : FreeSchedBackendProbe {

    override fun discoverAndMeasure(): HardwareTelemetrySnapshot {
        val deviceModel = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "Android Device" }
        val androidRelease = "Android ${Build.VERSION.RELEASE ?: "15"} (API ${Build.VERSION.SDK_INT})"

        val hasBundledWeights = dualTowerWeights != null &&
            dualTowerWeights.dIn == CALIB_D_IN &&
            dualTowerWeights.dMid == CALIB_D_MID &&
            dualTowerWeights.dOut >= CALIB_D_OUT

        val w1 = if (hasBundledWeights) {
            dualTowerWeights!!.dequantizeW1()
        } else {
            FloatArray(CALIB_D_IN * CALIB_D_MID) { ((it % 17) - 8) * 0.01f }
        }
        val w2 = if (hasBundledWeights) {
            dualTowerWeights!!.dequantizeW2Slice(CALIB_D_OUT)
        } else {
            FloatArray(CALIB_D_MID * CALIB_D_OUT) { ((it % 13) - 6) * 0.01f }
        }

        // Exact same 8-image FFN workload on CPU baseline.
        val cpuBaselineMs = runCpuFfnCalibrationMs(w1, w2)
        val packTag = if (hasBundledWeights) "INT8 pack" else "default weights"

        // Step 1: Discover NNAPI devices independently so discovery survives pipeline fallback.
        val discovered: List<AhbNpuDeviceInfo> = try {
            FreeSchedAhbNnapiPipeline.discoverDevices()
        } catch (_: Throwable) {
            emptyList()
        }
        val discoveredLabels = discovered.map { "${it.name} (${formatVendor(it.vendor)})" }
        val primaryDevice = discovered.firstOrNull { it.vendor != AhbNpuVendor.NONE }

        // Step 2: Run the exact same 8-image FFN workload through FreeSched AHB+NNAPI.
        return try {
            val config = AhbNnapiConfig(
                seqLen = CALIB_SEQ_LEN,
                dIn = CALIB_D_IN,
                dMid = CALIB_D_MID,
                dOut = CALIB_D_OUT,
                slotCount = 2,
                allowSerialFallback = true,
                preferredVendor = primaryDevice?.vendor ?: AhbNpuVendor.NONE,
                preferredBackend = AhbNpuBackend.AUTO,
                opLowering = primaryDevice?.preferredLowering ?: NnapiOpLowering.CONV1X1,
            )

            var completed = 0
            var elapsedMs = 0.05f
            val pipeline = FreeSchedAhbNnapiPipeline.create(config, w1, null, w2, null)
            val powerMwBefore = readBatteryPowerMw()
            val stats = pipeline.use { p ->
                val rc = p.enterHotLoop()
                if (rc == 0) {
                    val startNs = System.nanoTime()
                    repeat(CALIBRATION_IMAGES) {
                        val slot = p.acquireSlot()
                        if (slot >= 0) {
                            val token = p.submitGpuStage(slot)
                            p.handoffGpuToNpu(token)
                            var doneRc = p.completeSlot(token, 1000, 0)
                            if (doneRc != 0) {
                                // Drain timed-out slot so no in-flight token leaks pipeline.close().
                                doneRc = p.completeSlot(token, 5000, 0)
                            }
                            if (doneRc == 0) completed++
                        }
                    }
                    elapsedMs = max(0.05f, (System.nanoTime() - startNs) / 1_000_000f)
                    p.exitHotLoop()
                }
                p.stats()
            }
            val powerMwAfter = readBatteryPowerMw()
            val avgPowerMw = when {
                powerMwBefore != null && powerMwAfter != null -> (powerMwBefore + powerMwAfter) * 0.5f
                powerMwAfter != null -> powerMwAfter
                else -> powerMwBefore
            }
            val msPerImg = if (completed > 0) elapsedMs / completed else cpuBaselineMs
            val imgPerSec = if (msPerImg > 0f) 1000f / msPerImg else null
            val mjPerImg = if (avgPowerMw != null && msPerImg > 0f) {
                (avgPowerMw * msPerImg / 1000f).coerceAtLeast(0.01f)
            } else {
                null
            }

            val vendorLabel = formatVendor(stats.activeVendor)
            val isNpu = completed == CALIBRATION_IMAGES &&
                stats.npuAcceleratorFound &&
                stats.activeMode == AhbNnapiMode.ASYNC_SYNC_FD &&
                stats.activeVendor != AhbNpuVendor.NONE
            val speedupVsCpu = if (isNpu && msPerImg > 0f) {
                (cpuBaselineMs / msPerImg).coerceAtLeast(0.01f)
            } else {
                null
            }
            val backendLabel = when {
                isNpu -> "$vendorLabel + Vulkan"
                stats.npuAcceleratorFound -> "$vendorLabel (Serial)"
                primaryDevice != null -> "${formatVendor(primaryDevice.vendor)} (Ready · CPU fallback)"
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
                mjPerImage = mjPerImg,
                gpuBaselineMsPerImage = null,
                cpuBaselineMsPerImage = cpuBaselineMs,
                speedupVsGpu = null,
                speedupVsCpu = speedupVsCpu,
                calibrationStatus = if (isNpu) {
                    "Measured ($completed-image apples-to-apples FreeSched AHB+NNAPI · $packTag)"
                } else {
                    "Measured ($CALIBRATION_IMAGES-image $packTag · honest serial/CPU fallback)"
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
                calibrationStatus = "Honest CPU fallback ($packTag · $reason)",
                deviceModel = deviceModel,
                androidRelease = androidRelease,
                isHonestFallback = true,
            )
        }
    }

    /**
     * Apples-to-apples CPU 2-layer FFN reference matching `AhbNnapiConfig`:
     * `CALIBRATION_IMAGES` batches x `CALIB_SEQ_LEN` tokens x (`64 -> 128 -> 64`).
     */
    internal fun runCpuFfnCalibrationMs(w1: FloatArray, w2: FloatArray): Float {
        val x = FloatArray(CALIB_D_IN) { ((it % 11) - 5) * 0.05f }
        val hidden = FloatArray(CALIB_D_MID)
        var sink = 0f

        val startNs = System.nanoTime()
        repeat(CALIBRATION_IMAGES) { img ->
            val imgBias = (img + 1) * 0.01f
            repeat(CALIB_SEQ_LEN) { tok ->
                val tokBias = tok * 0.005f
                for (j in 0 until CALIB_D_MID) {
                    var acc = 0f
                    val rowOff = j * CALIB_D_IN
                    for (i in 0 until CALIB_D_IN) {
                        acc += (x[i] + imgBias + tokBias) * w1[rowOff + i]
                    }
                    hidden[j] = max(0f, acc)
                }
                for (k in 0 until CALIB_D_OUT) {
                    var acc = 0f
                    val rowOff = k * CALIB_D_MID
                    for (j in 0 until CALIB_D_MID) {
                        acc += hidden[j] * w2[rowOff + j]
                    }
                    sink += acc
                }
            }
        }
        val elapsedMs = max(0.05f, (System.nanoTime() - startNs) / 1_000_000f)
        if (sink.isNaN()) return elapsedMs
        return elapsedMs / CALIBRATION_IMAGES
    }

    /**
     * Reads instantaneous device power draw in milliwatts using public, zero-permission
     * Android BatteryManager + sticky ACTION_BATTERY_CHANGED voltage. Returns null when
     * unavailable (e.g. JVM host or zero current reading).
     */
    private fun readBatteryPowerMw(): Float? {
        val ctx = context?.applicationContext ?: return null
        return try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
            val currentUa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (currentUa == Int.MIN_VALUE || currentUa == 0) return null
            val battIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val voltageMv = battIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            if (voltageMv <= 0) return null
            val mw = (abs(currentUa.toDouble()) * voltageMv.toDouble()) / 1_000_000.0
            if (mw > 10.0) mw.toFloat() else null
        } catch (_: Throwable) {
            null
        }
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
        const val CALIB_SEQ_LEN = 16
        const val CALIB_D_IN = 64
        const val CALIB_D_MID = 128
        const val CALIB_D_OUT = 64
    }
}
