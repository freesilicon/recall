package org.freesilicon.recall.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Collections
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pretrained MobileCLIP-S0 FP32 Vision + INT8 Text encoder backed by ONNX Runtime (`16 KiB`
 * aligned, `0` permissions) packaged inside `:models_pack`.
 *
 * Uses FP32 for the reparameterized MobileCLIP-S0 vision backbone (dynamic INT8 severely degrades
 * zero-shot image embeddings and ARM64 CPU EP FP16 can underflow/zero outputs) and INT8 for the
 * text tower, enabling accurate zero-shot visual concept search (e.g. "phone", "dog", "car",
 * "blue van") alongside PP-OCRv4 text search.
 * Falls back cleanly to `Int8DualTowerEncoder` on hosts where Android ORT JNI is unavailable.
 */
class MobileClipOnnxEncoder(
    context: Context,
    private val fallback: VisionTextEncoder,
) : VisionTextEncoder, AutoCloseable {

    private val appContext = context.applicationContext
    private val initLock = Any()

    @Volatile
    private var initialized = false

    @Volatile
    var isMobileClipActive: Boolean = false
        private set

    private var env: OrtEnvironment? = null
    private var visionSession: OrtSession? = null
    private var textSession: OrtSession? = null
    private var tokenizer: ClipBpeTokenizer? = null

    private fun ensureInitialized(): Boolean {
        if (initialized) return isMobileClipActive
        synchronized(initLock) {
            if (initialized) return isMobileClipActive
            try {
                val tok = ClipBpeTokenizer.load(appContext) ?: return false
                val visionFile = materializeModelFile(VISION_MODEL_ASSET, "mobileclip_s0_vision_fp32.onnx")
                    ?: return false
                val textFile = materializeModelFile(TEXT_MODEL_ASSET, "mobileclip_s0_text_int8.onnx")
                    ?: return false
                // Remove legacy INT8/FP16 vision cache files from earlier installs if present.
                File(visionFile.parentFile, "mobileclip_s0_vision_int8.onnx").delete()
                File(visionFile.parentFile, "mobileclip_s0_vision_fp16.onnx").delete()

                val ortEnv = OrtEnvironment.getEnvironment()
                val vSess = createSession(ortEnv, visionFile.absolutePath)
                val tSess = createSession(ortEnv, textFile.absolutePath)

                env = ortEnv
                visionSession = vSess
                textSession = tSess
                tokenizer = tok
                isMobileClipActive = true
                Log.i(TAG, "MobileCLIP-S0 ONNX initialized cleanly (vision + text)")
            } catch (t: Throwable) {
                Log.w(TAG, "MobileCLIP-S0 init failed, using fallback: ${t.javaClass.simpleName}: ${t.message}")
                closeSessionsQuietly()
                isMobileClipActive = false
            } finally {
                initialized = true
            }
            return isMobileClipActive
        }
    }

    private fun createSession(ortEnv: OrtEnvironment, modelPath: String): OrtSession {
        // Use ORT's native ARM64 NEON/XNNPACK CPU execution provider directly rather than
        // NNAPI EP, which fragments MobileCLIP QLinear graphs into 100+ nnapi-reference partitions.
        return OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(4)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            ortEnv.createSession(modelPath, opts)
        }
    }

    override fun encodeText(text: String): QuantizedVector {
        if (text.isBlank()) return VectorMath.quantize(FloatArray(VectorMath.EMBEDDING_DIM))
        if (!ensureInitialized()) return fallback.encodeText(text)
        return try {
            val prompts = buildVisualPrompts(text)
            val accum = FloatArray(VectorMath.EMBEDDING_DIM)
            var count = 0
            for (prompt in prompts) {
                val vec = runTextTower(prompt) ?: continue
                l2Normalize(vec)
                for (i in accum.indices) accum[i] += vec[i]
                count++
            }
            if (count == 0) return fallback.encodeText(text)
            l2Normalize(accum)
            VectorMath.quantize(accum)
        } catch (t: Throwable) {
            Log.w(TAG, "encodeText failed: ${t.javaClass.simpleName}: ${t.message}")
            fallback.encodeText(text)
        }
    }

    override fun encodeImageAndText(
        bitmap: Bitmap?,
        ocrText: String,
        displayName: String,
    ): QuantizedVector {
        if (!ensureInitialized()) return fallback.encodeImageAndText(bitmap, ocrText, displayName)
        return try {
            // Keep the vision embedding strictly in the CLIP image cone (no OCR text-cone blend)
            // so pure photos and text-heavy screenshots are ranked apples-to-apples by visual
            // cosine similarity, while OCR text is searched via SQLite FTS5 BM25.
            val embed = when {
                bitmap != null && bitmap.width > 0 && bitmap.height > 0 -> runVisionTower(bitmap)
                ocrText.isNotBlank() -> runTextTower(ocrText)
                displayName.isNotBlank() -> runTextTower(displayName)
                else -> null
            } ?: return fallback.encodeImageAndText(bitmap, ocrText, displayName)

            l2Normalize(embed)
            VectorMath.quantize(embed)
        } catch (t: Throwable) {
            Log.w(TAG, "encodeImageAndText failed: ${t.javaClass.simpleName}: ${t.message}")
            fallback.encodeImageAndText(bitmap, ocrText, displayName)
        }
    }

    private fun runTextTower(text: String): FloatArray? {
        val ortEnv = env ?: return null
        val sess = textSession ?: return null
        val tok = tokenizer ?: return null
        val ids = tok.encode(text, ClipBpeTokenizer.CONTEXT_LENGTH)
        val inputName = sess.inputNames.firstOrNull() ?: "input_ids"
        val shape = longArrayOf(1L, ids.size.toLong())
        OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(ids), shape).use { tensor ->
            sess.run(Collections.singletonMap(inputName, tensor)).use { result ->
                return extractEmbedding(result[0].value)
            }
        }
    }

    private fun runVisionTower(bitmap: Bitmap): FloatArray? {
        val ortEnv = env ?: return null
        val sess = visionSession ?: return null
        val nchw = preprocessImage(bitmap)
        val inputName = sess.inputNames.firstOrNull() ?: "pixel_values"
        val shape = longArrayOf(1L, 3L, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(nchw), shape).use { tensor ->
            sess.run(Collections.singletonMap(inputName, tensor)).use { result ->
                return extractEmbedding(result[0].value)
            }
        }
    }

    private fun extractEmbedding(raw: Any?): FloatArray? {
        val vec = when (raw) {
            is Array<*> -> (raw.firstOrNull() as? FloatArray)
            is FloatArray -> raw
            else -> null
        } ?: return null
        if (vec.size != VectorMath.EMBEDDING_DIM) return null
        var sumSq = 0.0
        for (v in vec) {
            if (!v.isFinite()) return null
            sumSq += v.toDouble() * v.toDouble()
        }
        if (sumSq <= 1e-12) return null
        return vec.copyOf()
    }

    /**
     * Exact MobileCLIP-S0 preprocessor (`preprocessor_config.json`):
     * shortest-edge resize to 256 -> center crop 256x256 -> RGB rescale to `[0.0, 1.0]` NCHW.
     */
    internal fun preprocessImage(src: Bitmap): FloatArray {
        val sw = src.width.coerceAtLeast(1)
        val sh = src.height.coerceAtLeast(1)
        val scale = IMAGE_SIZE.toFloat() / minOf(sw, sh).toFloat()
        val resizedW = (sw * scale).roundToInt().coerceAtLeast(IMAGE_SIZE)
        val resizedH = (sh * scale).roundToInt().coerceAtLeast(IMAGE_SIZE)

        val resized = if (resizedW == sw && resizedH == sh) {
            src
        } else {
            Bitmap.createScaledBitmap(src, resizedW, resizedH, true)
        }
        val cropX = ((resized.width - IMAGE_SIZE) / 2).coerceAtLeast(0)
        val cropY = ((resized.height - IMAGE_SIZE) / 2).coerceAtLeast(0)

        val pixels = IntArray(IMAGE_SIZE * IMAGE_SIZE)
        resized.getPixels(pixels, 0, IMAGE_SIZE, cropX, cropY, IMAGE_SIZE, IMAGE_SIZE)
        if (resized !== src) resized.recycle()

        val planeSize = IMAGE_SIZE * IMAGE_SIZE
        val out = FloatArray(3 * planeSize)
        val inv255 = 1f / 255f
        for (i in 0 until planeSize) {
            val p = pixels[i]
            out[i] = ((p ushr 16) and 0xFF) * inv255
            out[planeSize + i] = ((p ushr 8) and 0xFF) * inv255
            out[2 * planeSize + i] = (p and 0xFF) * inv255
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
            MobileClipOnnxEncoder::class.java.classLoader?.getResourceAsStream(assetPath)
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

    private fun l2Normalize(vec: FloatArray) {
        var sum = 0.0
        for (v in vec) sum += v.toDouble() * v.toDouble()
        val norm = sqrt(sum).toFloat()
        if (norm > 1e-8f) {
            for (i in vec.indices) vec[i] /= norm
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
        try { visionSession?.close() } catch (_: Throwable) {}
        try { textSession?.close() } catch (_: Throwable) {}
        visionSession = null
        textSession = null
    }

    override fun close() {
        synchronized(initLock) {
            closeSessionsQuietly()
            isMobileClipActive = false
        }
    }

    companion object {
        private const val TAG = "RecallMobileClip"
        const val VISION_MODEL_ASSET = "recall_models/mobileclip_s0_vision_fp32.onnx"
        const val TEXT_MODEL_ASSET = "recall_models/mobileclip_s0_text_int8.onnx"
        const val IMAGE_SIZE = 256
        private const val MODE_0600 = 384
        private const val MODE_0700 = 448

        private val ALREADY_FRAMED_PREFIXES = listOf(
            "a photo", "photo of", "picture of", "a picture",
            "image of", "an image", "screenshot of", "a screenshot",
        )
        private val LEADING_DETERMINERS = setOf("a", "an", "the", "my", "our", "this", "that")

        /**
         * Builds a 1- or 2-prompt CLIP ensemble: for short descriptive non-code queries
         * (e.g. "phone", "dog", "car", "blue van"), averages the raw query with a CLIP
         * zero-shot photo template to strengthen visual concept separation.
         */
        internal fun buildVisualPrompts(query: String): List<String> {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed.any { it.isDigit() } || trimmed.startsWith("$") || trimmed.startsWith("#")) {
                return listOf(trimmed)
            }
            val lower = trimmed.lowercase()
            if (ALREADY_FRAMED_PREFIXES.any { lower.startsWith(it) }) {
                return listOf(trimmed)
            }
            val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 4) {
                return listOf(trimmed)
            }
            val framed = if (words.first().lowercase() in LEADING_DETERMINERS) {
                "a photo of $trimmed"
            } else {
                "a photo of a $trimmed"
            }
            return listOf(trimmed, framed)
        }
    }
}
