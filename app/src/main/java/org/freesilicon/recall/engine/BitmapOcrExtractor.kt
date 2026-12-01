package org.freesilicon.recall.engine

import android.graphics.Bitmap
import org.freesilicon.recall.model.OcrBox
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Zero-permission, clean-room on-device OCR extractor backed by `ocr_glyphs_int8.rcl1`.
 *
 * Pipeline:
 * 1. Grayscale conversion + border-aware Otsu binarization (supports both light & dark UI screenshots).
 * 2. Horizontal projection line segmentation.
 * 3. Vertical projection character segmentation + word gap grouping.
 * 4. 8x12 INT8 template cosine matching against bundled `OcrGlyphPack`.
 *
 * Returns extracted full text and normalized `[0, 1]` bounding boxes per word.
 * Never fabricates text or boxes on blank/uniform images.
 */
class BitmapOcrExtractor(
    private val glyphPack: OcrGlyphPack?,
) : OcrExtractor {

    override fun extract(bitmap: Bitmap?, displayName: String): OcrExtractionResult {
        val pack = glyphPack ?: return OcrExtractionResult("", emptyList())
        if (bitmap == null || bitmap.width < MIN_BITMAP_DIM || bitmap.height < MIN_BITMAP_DIM) {
            return OcrExtractionResult("", emptyList())
        }

        // Bound working resolution so large screenshots stay fast and memory-bounded.
        val scale = computeDownscale(bitmap.width, bitmap.height)
        val w = (bitmap.width / scale).coerceAtLeast(1)
        val h = (bitmap.height / scale).coerceAtLeast(1)
        if (w < MIN_BITMAP_DIM || h < MIN_BITMAP_DIM) {
            return OcrExtractionResult("", emptyList())
        }

        val pixels = IntArray(w * h)
        if (scale == 1) {
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        } else {
            val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            if (scaled !== bitmap) scaled.recycle()
        }

        val gray = IntArray(w * h)
        val hist = IntArray(256)
        var minLum = 255
        var maxLum = 0
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val lum = (77 * r + 150 * g + 29 * b) ushr 8
            gray[i] = lum
            hist[lum]++
            if (lum < minLum) minLum = lum
            if (lum > maxLum) maxLum = lum
        }

        // Blank or ultra-low-contrast image: do not fabricate OCR boxes.
        if (maxLum - minLum < MIN_CONTRAST) {
            return OcrExtractionResult("", emptyList())
        }

        val threshold = otsuThreshold(hist, w * h)
        val borderMean = estimateBorderLuminance(gray, w, h)
        // If border is bright (light theme), dark pixels are ink; if border is dark, bright pixels are ink.
        val inkIsDark = borderMean >= threshold

        val ink = BooleanArray(w * h)
        var inkCount = 0
        for (i in gray.indices) {
            val isInk = if (inkIsDark) gray[i] < threshold else gray[i] > threshold
            ink[i] = isInk
            if (isInk) inkCount++
        }

        val inkRatio = inkCount.toFloat() / (w * h).toFloat()
        if (inkRatio < 0.0004f || inkRatio > 0.65f) {
            return OcrExtractionResult("", emptyList())
        }

        val lineBands = segmentHorizontalLines(ink, w, h)
        if (lineBands.isEmpty()) {
            return OcrExtractionResult("", emptyList())
        }

        val boxes = ArrayList<OcrBox>()
        val lineTexts = ArrayList<String>()

        for (band in lineBands.take(MAX_LINES)) {
            val lineWords = extractLineWords(ink, w, h, band.first, band.second, pack)
            if (lineWords.isNotEmpty()) {
                val joined = lineWords.joinToString(" ") { it.text }
                if (joined.isNotBlank()) {
                    lineTexts.add(joined)
                    for (wordBox in lineWords) {
                        if (boxes.size < MAX_BOXES) boxes.add(wordBox)
                    }
                }
            }
        }

        return OcrExtractionResult(
            fullText = lineTexts.joinToString("\n"),
            boxes = boxes,
        )
    }

    private fun extractLineWords(
        ink: BooleanArray,
        w: Int,
        h: Int,
        y0: Int,
        y1: Int,
        pack: OcrGlyphPack,
    ): List<OcrBox> {
        val lineH = (y1 - y0 + 1)
        if (lineH < MIN_LINE_HEIGHT) return emptyList()

        // Vertical projection of ink columns within [y0..y1]
        val colCounts = IntArray(w)
        for (y in y0..y1) {
            val rowOff = y * w
            for (x in 0 until w) {
                if (ink[rowOff + x]) colCounts[x]++
            }
        }

        val rawCols = ArrayList<IntRange>()
        var x = 0
        while (x < w) {
            while (x < w && colCounts[x] == 0) x++
            if (x >= w) break
            val start = x
            while (x < w && colCounts[x] > 0) x++
            val end = x - 1
            val cw = end - start + 1
            if (cw >= MIN_GLYPH_WIDTH && cw <= lineH * 3) {
                rawCols.add(start..end)
            }
        }
        if (rawCols.isEmpty()) return emptyList()

        val widths = rawCols.map { it.last - it.first + 1 }.sorted()
        val medianW = widths[widths.size / 2].coerceAtLeast(3)
        val spaceThreshold = max((medianW * 0.90f).roundToInt(), (lineH * 0.60f).roundToInt()).coerceAtLeast(4)

        val words = ArrayList<OcrBox>()
        val curText = StringBuilder()
        var wordLeft = -1
        var wordRight = -1
        var wordTop = y1
        var wordBottom = y0
        var prevEnd = -1
        var scoreSum = 0f
        var charCount = 0

        fun flushWord() {
            if (curText.isNotEmpty() && wordLeft >= 0 && wordRight >= wordLeft) {
                val meanScore = if (charCount > 0) scoreSum / charCount else 0f
                if (curText.length >= 2 || meanScore >= HIGH_CONF_SINGLE_CHAR) {
                    words.add(
                        OcrBox(
                            text = curText.toString(),
                            left = (wordLeft.toFloat() / w.toFloat()).coerceIn(0f, 1f),
                            top = (wordTop.toFloat() / h.toFloat()).coerceIn(0f, 1f),
                            right = ((wordRight + 1).toFloat() / w.toFloat()).coerceIn(0f, 1f),
                            bottom = ((wordBottom + 1).toFloat() / h.toFloat()).coerceIn(0f, 1f),
                        ),
                    )
                }
            }
            curText.setLength(0)
            wordLeft = -1
            wordRight = -1
            wordTop = y1
            wordBottom = y0
            scoreSum = 0f
            charCount = 0
        }

        for (colRange in rawCols) {
            if (prevEnd >= 0 && (colRange.first - prevEnd - 1) >= spaceThreshold) {
                flushWord()
            }

            // Tight vertical bounds for this glyph inside [y0..y1]
            var gy0 = y1
            var gy1 = y0
            for (y in y0..y1) {
                val rowOff = y * w
                var hasInk = false
                for (cx in colRange.first..colRange.last) {
                    if (ink[rowOff + cx]) {
                        hasInk = true
                        break
                    }
                }
                if (hasInk) {
                    if (y < gy0) gy0 = y
                    if (y > gy1) gy1 = y
                }
            }
            if (gy1 - gy0 + 1 < MIN_GLYPH_HEIGHT) {
                prevEnd = colRange.last
                continue
            }

            val match = classifyGlyph(
                ink = ink,
                imgW = w,
                x0 = colRange.first,
                y0 = gy0,
                x1 = colRange.last,
                y1 = gy1,
                lineTop = y0,
                lineH = lineH,
                pack = pack,
            )
            if (match != null && match.second >= MIN_GLYPH_SCORE) {
                if (wordLeft < 0) wordLeft = colRange.first
                wordRight = colRange.last
                wordTop = min(wordTop, gy0)
                wordBottom = max(wordBottom, gy1)
                curText.append(match.first)
                scoreSum += match.second
                charCount++
            }
            prevEnd = colRange.last
        }
        flushWord()
        return words
    }

    private fun classifyGlyph(
        ink: BooleanArray,
        imgW: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        lineTop: Int,
        lineH: Int,
        pack: OcrGlyphPack,
    ): Pair<Char, Float>? {
        val gw = pack.gridW
        val gh = pack.gridH
        val srcW = (x1 - x0 + 1).coerceAtLeast(1)
        val srcH = (y1 - y0 + 1).coerceAtLeast(1)

        val feat = FloatArray(gw * gh)
        var sumSq = 0.0
        for (gy in 0 until gh) {
            val syStart = y0 + (gy * srcH) / gh
            val syEnd = max(syStart, y0 + ((gy + 1) * srcH - 1) / gh)
            for (gx in 0 until gw) {
                val sxStart = x0 + (gx * srcW) / gw
                val sxEnd = max(sxStart, x0 + ((gx + 1) * srcW - 1) / gw)
                var cellInk = 0
                var cellTotal = 0
                for (sy in syStart..syEnd) {
                    val rowOff = sy * imgW
                    for (sx in sxStart..sxEnd) {
                        if (ink[rowOff + sx]) cellInk++
                        cellTotal++
                    }
                }
                val ratio = if (cellTotal > 0) cellInk.toFloat() / cellTotal.toFloat() else 0f
                val v = if (ratio >= 0.35f) 1.0f else -0.35f
                feat[gy * gw + gx] = v
                sumSq += v.toDouble() * v.toDouble()
            }
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return null

        val quantized = VectorMath.quantize(feat)
        if (quantized.norm <= 1e-6f) return null

        var bestChar = '?'
        var bestScore = -1f
        val qv = quantized.values
        for (tpl in pack.templates) {
            if (tpl.norm <= 1e-6f || tpl.vector.size != qv.size) continue
            var dot = 0L
            val tv = tpl.vector
            for (i in qv.indices) {
                dot += qv[i].toLong() * tv[i].toLong()
            }
            val score = dot.toFloat() / (quantized.norm * tpl.norm)
            if (score > bestScore) {
                bestScore = score
                bestChar = tpl.char
            }
        }
        if (bestScore <= 0f) return null
        // Disambiguate baseline decimal point '.' from mid-line dash '-' using line geometry.
        val resolvedChar = if (bestChar == '-' || bestChar == '.') {
            if ((y0 - lineTop) >= lineH * 0.52f && srcW <= srcH * 1.6f) '.' else '-'
        } else {
            bestChar
        }
        return resolvedChar to bestScore
    }

    private fun segmentHorizontalLines(ink: BooleanArray, w: Int, h: Int): List<Pair<Int, Int>> {
        val rowCounts = IntArray(h)
        for (y in 0 until h) {
            val rowOff = y * w
            var c = 0
            for (x in 0 until w) {
                if (ink[rowOff + x]) c++
            }
            rowCounts[y] = c
        }

        val bands = ArrayList<Pair<Int, Int>>()
        var y = 0
        while (y < h) {
            while (y < h && rowCounts[y] < 2) y++
            if (y >= h) break
            val start = y
            while (y < h && rowCounts[y] >= 2) y++
            val end = y - 1
            val bandH = end - start + 1
            if (bandH in MIN_LINE_HEIGHT..(h / 2).coerceAtLeast(MIN_LINE_HEIGHT)) {
                bands.add(start to end)
            }
        }
        return bands
    }

    private fun estimateBorderLuminance(gray: IntArray, w: Int, h: Int): Float {
        var sum = 0L
        var count = 0
        for (x in 0 until w) {
            sum += gray[x]
            sum += gray[(h - 1) * w + x]
            count += 2
        }
        for (y in 1 until (h - 1)) {
            sum += gray[y * w]
            sum += gray[y * w + (w - 1)]
            count += 2
        }
        return if (count > 0) sum.toFloat() / count.toFloat() else 128f
    }

    private fun otsuThreshold(hist: IntArray, total: Int): Int {
        var sumAll = 0.0
        for (t in 0..255) sumAll += t * hist[t].toDouble()

        var sumB = 0.0
        var weightB = 0
        var maxVar = -1.0
        var firstBestT = 128
        var lastBestT = 128
        for (t in 0..255) {
            weightB += hist[t]
            if (weightB == 0) continue
            val weightF = total - weightB
            if (weightF == 0) break
            sumB += t * hist[t].toDouble()
            val meanB = sumB / weightB
            val meanF = (sumAll - sumB) / weightF
            val diff = meanB - meanF
            val between = weightB.toDouble() * weightF.toDouble() * diff * diff
            if (between > maxVar + 1e-6) {
                maxVar = between
                firstBestT = t
                lastBestT = t
            } else if (abs(between - maxVar) <= 1e-6 && maxVar > 0.0) {
                lastBestT = t
            }
        }
        return (firstBestT + lastBestT) / 2
    }

    private fun computeDownscale(width: Int, height: Int): Int {
        val maxSide = max(width, height)
        var s = 1
        while (maxSide / s > MAX_OCR_DIM) {
            s *= 2
        }
        return s
    }

    companion object {
        private const val MIN_BITMAP_DIM = 8
        private const val MAX_OCR_DIM = 960
        private const val MIN_CONTRAST = 24
        private const val MIN_LINE_HEIGHT = 5
        private const val MIN_GLYPH_WIDTH = 2
        private const val MIN_GLYPH_HEIGHT = 4
        private const val MIN_GLYPH_SCORE = 0.38f
        private const val HIGH_CONF_SINGLE_CHAR = 0.62f
        private const val MAX_LINES = 64
        private const val MAX_BOXES = 256
    }
}
