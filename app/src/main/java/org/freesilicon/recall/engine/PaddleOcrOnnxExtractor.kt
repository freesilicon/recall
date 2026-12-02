package org.freesilicon.recall.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.system.Os
import android.util.Log
import org.freesilicon.recall.model.OcrBox
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.util.Collections
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zero-permission, on-device PP-OCRv4 English detector + recognizer backed by
 * `onnxruntime-android:1.25.0` (`ppocr_en_det.onnx` 2.3 MB + `ppocr_en_rec.onnx` 7.5 MB
 * + `ppocr_en_dict.txt`) packaged inside `:models_pack`.
 *
 * Extracts crisp text strings + normalized `[0, 1]` bounding boxes on real-world
 * anti-aliased screenshots (light or dark themes). Falls back cleanly to `BitmapOcrExtractor`
 * on JVM hosts where Android ORT JNI is unavailable.
 */
class PaddleOcrOnnxExtractor(
    context: Context,
    private val fallback: OcrExtractor,
) : OcrExtractor, AutoCloseable {

    private val appContext = context.applicationContext
    private val initLock = Any()

    @Volatile
    private var initialized = false

    @Volatile
    var isPaddleOcrActive: Boolean = false
        private set

    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var dictChars: List<String> = emptyList()

    private fun ensureInitialized(): Boolean {
        if (initialized) return isPaddleOcrActive
        synchronized(initLock) {
            if (initialized) return isPaddleOcrActive
            try {
                val dictBytes = ClipBpeTokenizer.readAssetOrResource(appContext, DICT_ASSET)
                    ?: return false
                val chars = parseDict(dictBytes.decodeToString())
                if (chars.size < 32) return false

                val detFile = materializeModelFile(DET_MODEL_ASSET, "ppocr_en_det.onnx") ?: return false
                val recFile = materializeModelFile(REC_MODEL_ASSET, "ppocr_en_rec.onnx") ?: return false

                val ortEnv = OrtEnvironment.getEnvironment()
                val dSess = createSession(ortEnv, detFile.absolutePath)
                val rSess = createSession(ortEnv, recFile.absolutePath)

                env = ortEnv
                detSession = dSess
                recSession = rSess
                dictChars = chars
                isPaddleOcrActive = true
                Log.i(TAG, "PP-OCR ONNX initialized cleanly (det + rec, dict=${chars.size})")
            } catch (t: Throwable) {
                Log.w(TAG, "PP-OCR init failed, using fallback: ${t.javaClass.simpleName}: ${t.message}")
                closeSessionsQuietly()
                isPaddleOcrActive = false
            } finally {
                initialized = true
            }
            return isPaddleOcrActive
        }
    }

    private fun createSession(ortEnv: OrtEnvironment, modelPath: String): OrtSession {
        return OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(4)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            ortEnv.createSession(modelPath, opts)
        }
    }

    override fun extract(bitmap: Bitmap?, displayName: String): OcrExtractionResult {
        if (bitmap == null || bitmap.width < 8 || bitmap.height < 8) {
            return OcrExtractionResult("", emptyList())
        }
        if (!ensureInitialized()) return fallback.extract(bitmap, displayName)

        return try {
            val rawBoxes = detectTextBoxes(bitmap)
            if (rawBoxes.isEmpty()) {
                return OcrExtractionResult("", emptyList())
            }

            // Sort top-to-bottom (row bands), then left-to-right.
            val sorted = rawBoxes
                .sortedWith(compareBy<RawBox>({ (it.top * 20f).roundToInt() }, { it.left }))
                .take(MAX_BOXES)

            val ocrBoxes = ArrayList<OcrBox>(sorted.size)
            val lines = ArrayList<String>(sorted.size)
            for (rb in sorted) {
                val recognized = recognizeBox(bitmap, rb)
                if (recognized.isNotBlank()) {
                    ocrBoxes.add(
                        OcrBox(
                            text = recognized,
                            left = rb.left,
                            top = rb.top,
                            right = rb.right,
                            bottom = rb.bottom,
                        ),
                    )
                    lines.add(recognized)
                }
            }
            OcrExtractionResult(
                fullText = lines.joinToString("\n"),
                boxes = ocrBoxes,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "PP-OCR extract failed: ${t.javaClass.simpleName}: ${t.message}")
            fallback.extract(bitmap, displayName)
        }
    }

    private fun detectTextBoxes(bitmap: Bitmap): List<RawBox> {
        val ortEnv = env ?: return emptyList()
        val sess = detSession ?: return emptyList()

        // Resize longest side <= DET_MAX_SIDE, rounded to multiples of 32 (DBNet requirement).
        val srcW = bitmap.width
        val srcH = bitmap.height
        val ratio = if (max(srcW, srcH) > DET_MAX_SIDE) {
            DET_MAX_SIDE.toFloat() / max(srcW, srcH).toFloat()
        } else {
            1f
        }
        val detW = (ceil((srcW * ratio) / 32.0).toInt() * 32).coerceAtLeast(32)
        val detH = (ceil((srcH * ratio) / 32.0).toInt() * 32).coerceAtLeast(32)

        val resized = if (detW == srcW && detH == srcH) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, detW, detH, true)
        }
        val pixels = IntArray(detW * detH)
        resized.getPixels(pixels, 0, detW, 0, 0, detW, detH)
        if (resized !== bitmap) resized.recycle()

        val plane = detW * detH
        val nchw = FloatArray(3 * plane)
        val inv255 = 1f / 255f
        for (i in 0 until plane) {
            val p = pixels[i]
            val r = ((p ushr 16) and 0xFF) * inv255
            val g = ((p ushr 8) and 0xFF) * inv255
            val b = (p and 0xFF) * inv255
            // PaddleOCR DBNet ImageNet normalization (BGR order)
            nchw[i] = (b - 0.406f) / 0.225f
            nchw[plane + i] = (g - 0.456f) / 0.224f
            nchw[2 * plane + i] = (r - 0.485f) / 0.229f
        }

        val inputName = sess.inputNames.firstOrNull() ?: "x"
        val shape = longArrayOf(1L, 3L, detH.toLong(), detW.toLong())
        val probMap: FloatArray = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(nchw), shape).use { tensor ->
            sess.run(Collections.singletonMap(inputName, tensor)).use { res ->
                flattenProbMap(res[0].value, detH, detW) ?: return emptyList()
            }
        }

        return extractBoxesFromProbMap(probMap, detW, detH)
    }

    private fun recognizeBox(bitmap: Bitmap, box: RawBox): String {
        val ortEnv = env ?: return ""
        val sess = recSession ?: return ""

        val x0 = (box.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val y0 = (box.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val x1 = (box.right * bitmap.width).roundToInt().coerceIn(x0 + 1, bitmap.width)
        val y1 = (box.bottom * bitmap.height).roundToInt().coerceIn(y0 + 1, bitmap.height)
        val cropW = (x1 - x0).coerceAtLeast(2)
        val cropH = (y1 - y0).coerceAtLeast(2)

        val targetH = REC_HEIGHT
        val targetW = ((cropW.toFloat() / cropH.toFloat()) * targetH)
            .roundToInt()
            .coerceIn(16, REC_MAX_WIDTH)

        val crop = Bitmap.createBitmap(bitmap, x0, y0, cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(crop, targetW, targetH, true)
        if (crop !== bitmap) crop.recycle()

        val pixels = IntArray(targetW * targetH)
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        scaled.recycle()

        val plane = targetW * targetH
        val nchw = FloatArray(3 * plane)
        val inv1275 = 1f / 127.5f
        for (i in 0 until plane) {
            val p = pixels[i]
            val r = ((p ushr 16) and 0xFF) * inv1275 - 1f
            val g = ((p ushr 8) and 0xFF) * inv1275 - 1f
            val b = (p and 0xFF) * inv1275 - 1f
            nchw[i] = b
            nchw[plane + i] = g
            nchw[2 * plane + i] = r
        }

        val inputName = sess.inputNames.firstOrNull() ?: "x"
        val shape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong())
        return OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(nchw), shape).use { tensor ->
            sess.run(Collections.singletonMap(inputName, tensor)).use { res ->
                val raw = res[0].value
                @Suppress("UNCHECKED_CAST")
                val batch = raw as? Array<Array<FloatArray>> ?: return ""
                val logits = batch.firstOrNull() ?: return ""
                decodeCtc(logits, dictChars)
            }
        }
    }

    private fun flattenProbMap(raw: Any?, h: Int, w: Int): FloatArray? {
        @Suppress("UNCHECKED_CAST")
        val arr4 = raw as? Array<Array<Array<FloatArray>>> ?: return null
        val rows = arr4.firstOrNull()?.firstOrNull() ?: return null
        if (rows.size < h) return null
        val out = FloatArray(h * w)
        for (y in 0 until h) {
            val r = rows[y]
            val copyW = min(w, r.size)
            System.arraycopy(r, 0, out, y * w, copyW)
        }
        return out
    }

    private fun materializeModelFile(assetPath: String, fileName: String): File? {
        val cacheDir = File(appContext.noBackupFilesDir, "recall_onnx_cache").apply {
            mkdirs()
            chmodOwnerOnly(this, MODE_0700)
        }
        val outFile = File(cacheDir, fileName)
        if (outFile.exists() && outFile.length() > 1024L) {
            return outFile
        }
        val stream = try {
            appContext.assets.open(assetPath)
        } catch (_: Throwable) {
            PaddleOcrOnnxExtractor::class.java.classLoader?.getResourceAsStream(assetPath)
        } ?: return null

        val tmp = File(cacheDir, "$fileName.tmp")
        return try {
            stream.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            chmodOwnerOnly(tmp, MODE_0600)
            if (!tmp.renameTo(outFile)) {
                tmp.copyTo(outFile, overwrite = true)
                tmp.delete()
            }
            chmodOwnerOnly(outFile, MODE_0600)
            outFile
        } catch (_: Throwable) {
            tmp.delete()
            null
        }
    }

    private fun chmodOwnerOnly(file: File, mode: Int) {
        try {
            Os.chmod(file.absolutePath, mode)
        } catch (_: Throwable) {
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    private fun closeSessionsQuietly() {
        try { detSession?.close() } catch (_: Throwable) {}
        try { recSession?.close() } catch (_: Throwable) {}
        detSession = null
        recSession = null
    }

    override fun close() {
        synchronized(initLock) {
            closeSessionsQuietly()
            isPaddleOcrActive = false
        }
    }

    internal data class RawBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    companion object {
        private const val TAG = "RecallPaddleOcr"
        const val DET_MODEL_ASSET = "recall_models/ppocr_en_det.onnx"
        const val REC_MODEL_ASSET = "recall_models/ppocr_en_rec.onnx"
        const val DICT_ASSET = "recall_models/ppocr_en_dict.txt"

        private const val DET_MAX_SIDE = 640
        private const val DET_THRESH = 0.30f
        private const val REC_HEIGHT = 48
        private const val REC_MAX_WIDTH = 640
        private const val MAX_BOXES = 64
        private const val MODE_0600 = 384
        private const val MODE_0700 = 448

        internal fun parseDict(raw: String): List<String> =
            raw.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.toList()

        /**
         * Connected-component bounding box extraction from DBNet probability map with
         * unclip expansion so full ascenders/descenders are included in recognition crops.
         */
        internal fun extractBoxesFromProbMap(
            probMap: FloatArray,
            w: Int,
            h: Int,
            threshold: Float = DET_THRESH,
        ): List<RawBox> {
            val visited = BooleanArray(w * h)
            val queueX = IntArray(w * h)
            val queueY = IntArray(w * h)
            val boxes = ArrayList<RawBox>()

            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    if (visited[idx] || probMap[idx] < threshold) continue

                    var head = 0
                    var tail = 0
                    queueX[tail] = x
                    queueY[tail] = y
                    tail++
                    visited[idx] = true

                    var minX = x
                    var maxX = x
                    var minY = y
                    var maxY = y
                    var count = 0
                    var probSum = 0f

                    while (head < tail) {
                        val cx = queueX[head]
                        val cy = queueY[head]
                        head++
                        count++
                        probSum += probMap[cy * w + cx]
                        if (cx < minX) minX = cx
                        if (cx > maxX) maxX = cx
                        if (cy < minY) minY = cy
                        if (cy > maxY) maxY = cy

                        val nxList = intArrayOf(cx - 1, cx + 1, cx, cx)
                        val nyList = intArrayOf(cy, cy, cy - 1, cy + 1)
                        for (k in 0..3) {
                            val nx = nxList[k]
                            val ny = nyList[k]
                            if (nx in 0 until w && ny in 0 until h) {
                                val nIdx = ny * w + nx
                                if (!visited[nIdx] && probMap[nIdx] >= threshold) {
                                    visited[nIdx] = true
                                    queueX[tail] = nx
                                    queueY[tail] = ny
                                    tail++
                                }
                            }
                        }
                    }

                    val bw = maxX - minX + 1
                    val bh = maxY - minY + 1
                    val meanProb = probSum / count.coerceAtLeast(1)
                    if (count >= 12 && bw >= 6 && bh >= 4 && meanProb >= 0.42f) {
                        // DBNet unclip expansion (~45% height padding vertically, ~50% horizontally)
                        val padY = (bh * 0.45f).roundToInt().coerceAtLeast(2)
                        val padX = (bh * 0.50f).roundToInt().coerceAtLeast(3)
                        val l = ((minX - padX).coerceAtLeast(0)).toFloat() / w.toFloat()
                        val t = ((minY - padY).coerceAtLeast(0)).toFloat() / h.toFloat()
                        val r = ((maxX + 1 + padX).coerceAtMost(w)).toFloat() / w.toFloat()
                        val b = ((maxY + 1 + padY).coerceAtMost(h)).toFloat() / h.toFloat()
                        boxes.add(RawBox(l, t, r, b))
                    }
                }
            }
            return boxes
        }

        /**
         * Standard PP-OCR CTC greedy decoder:
         * index 0 = blank, indices `1..dict.size` = dictionary characters, `dict.size + 1` = space.
         */
        internal fun decodeCtc(logits: Array<FloatArray>, dict: List<String>): String {
            val sb = StringBuilder()
            var prevIdx = 0
            for (step in logits) {
                var bestIdx = 0
                var bestVal = Float.NEGATIVE_INFINITY
                for (i in step.indices) {
                    if (step[i] > bestVal) {
                        bestVal = step[i]
                        bestIdx = i
                    }
                }
                if (bestIdx != 0 && bestIdx != prevIdx) {
                    val dictIdx = bestIdx - 1
                    if (dictIdx in dict.indices) {
                        sb.append(dict[dictIdx])
                    } else if (dictIdx == dict.size) {
                        sb.append(' ')
                    }
                }
                prevIdx = bestIdx
            }
            return sb.toString().trim()
        }
    }
}
