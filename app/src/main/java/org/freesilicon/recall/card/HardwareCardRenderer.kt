package org.freesilicon.recall.card

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class HardwareCardPalette(
    val background: Int,
    val cardSurface: Int,
    val tileSurface: Int,
    val inkPrimary: Int,
    val inkSecondary: Int,
    val accent: Int,
    val statusContainer: Int,
    val statusInk: Int,
) {
    companion object {
        fun defaults(darkMode: Boolean, npuAccelerated: Boolean): HardwareCardPalette = HardwareCardPalette(
            background = if (darkMode) Color.parseColor("#111318") else Color.parseColor("#F8F9FA"),
            cardSurface = if (darkMode) Color.parseColor("#1B1F27") else Color.parseColor("#EEF1F5"),
            tileSurface = if (darkMode) Color.parseColor("#252A34") else Color.parseColor("#FFFFFF"),
            inkPrimary = if (darkMode) Color.parseColor("#E6EAF0") else Color.parseColor("#161B22"),
            inkSecondary = if (darkMode) Color.parseColor("#9AA4B2") else Color.parseColor("#525C68"),
            accent = if (darkMode) Color.parseColor("#8AB4F8") else Color.parseColor("#1F5FA8"),
            statusContainer = if (npuAccelerated) {
                if (darkMode) Color.parseColor("#1E3A2B") else Color.parseColor("#DCFCE7")
            } else {
                if (darkMode) Color.parseColor("#3B2E17") else Color.parseColor("#FEF3C7")
            },
            statusInk = if (npuAccelerated) {
                if (darkMode) Color.parseColor("#86EFAC") else Color.parseColor("#166534")
            } else {
                if (darkMode) Color.parseColor("#FCD34D") else Color.parseColor("#92400E")
            },
        )
    }
}

/**
 * Renders a calm, borderless Material 3 tonal shareable PNG hardware card matching
 * the locked Stitch R2-A Editorial Canvas — containing ONLY hardware telemetry and
 * FreeSilicon metadata, zero user screenshots or personal data.
 */
object HardwareCardRenderer {
    const val CARD_WIDTH = 1080
    const val CARD_HEIGHT = 1350

    fun renderToBitmap(
        snapshot: HardwareTelemetrySnapshot,
        darkMode: Boolean = false,
        palette: HardwareCardPalette = HardwareCardPalette.defaults(darkMode, snapshot.npuAccelerated),
    ): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bg = palette.background
        val cardSurface = palette.cardSurface
        val tileSurface = palette.tileSurface
        val inkPrimary = palette.inkPrimary
        val inkSecondary = palette.inkSecondary
        val accent = palette.accent
        val statusBg = palette.statusContainer
        val statusInk = palette.statusInk

        canvas.drawColor(bg)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardSurface }
        val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tileSurface }
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = statusBg }

        val mainCard = RectF(64f, 64f, CARD_WIDTH - 64f, CARD_HEIGHT - 64f)
        canvas.drawRoundRect(mainCard, 56f, 56f, cardPaint)

        val monoLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkSecondary
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val statusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusInk
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkSecondary
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = 56f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val accentValuePaint = Paint(valuePaint).apply { color = accent }

        // Top tag pills (borderless, measured to fit text cleanly)
        val tagText = "Recall · freesched"
        val tagWidth = monoLabel.measureText(tagText) + 64f
        val tagRect = RectF(116f, 120f, 116f + tagWidth, 184f)
        canvas.drawRoundRect(tagRect, 32f, 32f, tilePaint)
        canvas.drawText(tagText, 148f, 161f, monoLabel)

        val statusLabel = if (snapshot.npuAccelerated) "npu calibrated" else "honest fallback"
        val statusWidth = statusTextPaint.measureText(statusLabel) + 64f
        val statusRect = RectF(CARD_WIDTH - 116f - statusWidth, 120f, CARD_WIDTH - 116f, 184f)
        canvas.drawRoundRect(statusRect, 32f, 32f, pillPaint)
        canvas.drawText(statusLabel, statusRect.left + 32f, 161f, statusTextPaint)

        // Backend headline & device subtitle
        canvas.drawText(snapshot.backendLabel.take(28), 116f, 276f, titlePaint)
        canvas.drawText(
            "${snapshot.deviceModel} · ${snapshot.androidRelease}",
            116f,
            326f,
            subtitlePaint,
        )
        canvas.drawText("16 KiB page size · ${snapshot.activeMode.lowercase(Locale.ROOT)}", 116f, 368f, monoLabel)

        // 2x2 borderless tonal metric tiles
        val imgPerSecStr = snapshot.imagesPerSec?.let { String.format(Locale.US, "%.1f img/s", it) } ?: "—"
        val msPerImgStr = snapshot.msPerImage?.let { String.format(Locale.US, "%.2f ms", it) } ?: "—"
        val mjPerImgStr = snapshot.mjPerImage?.let { String.format(Locale.US, "%.2f mJ", it) } ?: "—"
        val speedupStr = snapshot.speedupVsCpu?.let { String.format(Locale.US, "%.2fx", it) } ?: "—"

        drawTile(canvas, 116f, 428f, 408f, 236f, "throughput", imgPerSecStr, tilePaint, monoLabel, valuePaint)
        drawTile(canvas, 556f, 428f, 408f, 236f, "latency / img", msPerImgStr, tilePaint, monoLabel, valuePaint)
        drawTile(canvas, 116f, 696f, 408f, 236f, "energy / img", mjPerImgStr, tilePaint, monoLabel, valuePaint)
        drawTile(canvas, 556f, 696f, 408f, 236f, "vs cpu baseline", speedupStr, tilePaint, monoLabel, accentValuePaint)

        // Footer receipt pill
        val footerRect = RectF(116f, 996f, 964f, 1126f)
        canvas.drawRoundRect(footerRect, 32f, 32f, tilePaint)
        canvas.drawText("Air-gapped · 0 permissions · 0 network calls", 156f, 1052f, monoLabel)
        canvas.drawText("github.com/freesilicon/recall  ·  freesched", 156f, 1094f, monoLabel)

        // Bottom subtle ABI note
        canvas.drawText(
            "${snapshot.ahbUsageFlag} · ${snapshot.pageSizeLabel}",
            116f,
            1224f,
            monoLabel,
        )

        return bmp
    }

    fun writeCardPng(
        context: Context,
        snapshot: HardwareTelemetrySnapshot,
        darkMode: Boolean = false,
        palette: HardwareCardPalette = HardwareCardPalette.defaults(darkMode, snapshot.npuAccelerated),
    ): File {
        val dir = File(context.cacheDir, "hardware_cards").apply { mkdirs() }
        val file = File(dir, "recall-hardware-card.png")
        val bmp = renderToBitmap(snapshot, darkMode = darkMode, palette = palette)
        try {
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
        return file
    }

    private fun drawTile(
        canvas: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        label: String,
        value: String,
        bgPaint: Paint,
        labelPaint: Paint,
        valuePaint: Paint,
    ) {
        val rect = RectF(x, y, x + w, y + h)
        canvas.drawRoundRect(rect, 36f, 36f, bgPaint)
        canvas.drawText(label, x + 36f, y + 68f, labelPaint)
        val fitted = Paint(valuePaint).apply {
            textSize = if (value.length > 9) 42f else 52f
        }
        canvas.drawText(value, x + 36f, y + 162f, fitted)
    }
}
