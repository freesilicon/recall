package org.freesilicon.recall.card

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import org.freesilicon.recall.model.HardwareTelemetrySnapshot
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Renders a crisp dark-mode shareable PNG hardware receipt card containing ONLY
 * hardware telemetry, backend status, and FreeSilicon metadata — zero user screenshots
 * or personal data.
 */
object HardwareCardRenderer {
    const val CARD_WIDTH = 1080
    const val CARD_HEIGHT = 1350

    fun renderToBitmap(snapshot: HardwareTelemetrySnapshot): Bitmap {
        val bmp = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, CARD_HEIGHT.toFloat(),
                intArrayOf(Color.parseColor("#0A0D12"), Color.parseColor("#0F172A")),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), bgPaint)

        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#121926")
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = Color.parseColor("#263449")
        }
        val mainCard = RectF(56f, 56f, CARD_WIDTH - 56f, CARD_HEIGHT - 56f)
        canvas.drawRoundRect(mainCard, 36f, 36f, cardBgPaint)
        canvas.drawRoundRect(mainCard, 36f, 36f, borderPaint)

        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (snapshot.npuAccelerated) Color.parseColor("#2DD4BF") else Color.parseColor("#38BDF8")
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 56f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            textSize = 60f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val bodyMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }

        // Header badge & title
        canvas.drawText("FREESILICON // RECALL HARDWARE CARD", 108f, 148f, accentPaint)
        canvas.drawText("Air-Gapped Recall", 108f, 224f, titlePaint)
        canvas.drawText("0 Permissions · 0 Internet · On-Device Only", 108f, 272f, subtitlePaint)

        // Divider
        val dividerPaint = Paint().apply {
            color = Color.parseColor("#1E293B")
            strokeWidth = 2f
        }
        canvas.drawLine(108f, 316f, CARD_WIDTH - 108f, 316f, dividerPaint)

        // Device & Backend block
        canvas.drawText("DEVICE", 108f, 376f, labelPaint)
        canvas.drawText(snapshot.deviceModel.take(34), 108f, 418f, bodyMonoPaint)
        canvas.drawText(snapshot.androidRelease, 108f, 456f, subtitlePaint)

        canvas.drawText("ACTIVE FREESCHED BACKEND", 108f, 526f, labelPaint)
        val backendBox = RectF(108f, 548f, CARD_WIDTH - 108f, 648f)
        canvas.drawRoundRect(
            backendBox,
            20f,
            20f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B111A") },
        )
        canvas.drawRoundRect(backendBox, 20f, 20f, borderPaint)
        canvas.drawText(snapshot.backendLabel, 140f, 610f, accentPaint.apply { textSize = 34f })

        // Metrics Grid (2x2)
        val imgPerSecStr = snapshot.imagesPerSec?.let { String.format(Locale.US, "%.1f img/s", it) } ?: "—"
        val msPerImgStr = snapshot.msPerImage?.let { String.format(Locale.US, "%.2f ms", it) } ?: "—"
        val mjPerImgStr = snapshot.mjPerImage?.let { String.format(Locale.US, "%.2f mJ", it) } ?: "—"
        val speedupStr = snapshot.speedupVsCpu?.let { String.format(Locale.US, "%.2fx vs CPU", it) } ?: "Baseline"

        drawMetricTile(canvas, 108f, 690f, 412f, 200f, "THROUGHPUT", imgPerSecStr, labelPaint, valuePaint, borderPaint)
        drawMetricTile(canvas, 560f, 690f, 412f, 200f, "LATENCY / IMG", msPerImgStr, labelPaint, valuePaint, borderPaint)
        drawMetricTile(canvas, 108f, 920f, 412f, 200f, "ENERGY / IMG", mjPerImgStr, labelPaint, valuePaint, borderPaint)
        drawMetricTile(canvas, 560f, 920f, 412f, 200f, "RELATIVE SPEED", speedupStr, labelPaint, valuePaint, borderPaint)

        // Technical receipt footer
        canvas.drawText("RAIL: ${snapshot.ahbUsageFlag}", 108f, 1180f, bodyMonoPaint)
        canvas.drawText("ABI : ${snapshot.pageSizeLabel} (${snapshot.activeMode})", 108f, 1222f, bodyMonoPaint)
        canvas.drawText("github.com/freesilicon/recall  ·  github.com/freesilicon/freesched", 108f, 1266f, subtitlePaint)

        return bmp
    }

    fun writeCardPng(context: Context, snapshot: HardwareTelemetrySnapshot): File {
        val dir = File(context.cacheDir, "hardware_cards").apply { mkdirs() }
        val file = File(dir, "recall-hardware-card.png")
        val bmp = renderToBitmap(snapshot)
        try {
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bmp.recycle()
        }
        return file
    }

    private fun drawMetricTile(
        canvas: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        label: String,
        value: String,
        labelPaint: Paint,
        valuePaint: Paint,
        borderPaint: Paint,
    ) {
        val rect = RectF(x, y, x + w, y + h)
        canvas.drawRoundRect(
            rect,
            24f,
            24f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B111A") },
        )
        canvas.drawRoundRect(rect, 24f, 24f, borderPaint)
        canvas.drawText(label, x + 28f, y + 52f, labelPaint)
        val fittedPaint = Paint(valuePaint).apply {
            textSize = if (value.length > 10) 40f else 52f
        }
        canvas.drawText(value, x + 28f, y + 136f, fittedPaint)
    }
}
