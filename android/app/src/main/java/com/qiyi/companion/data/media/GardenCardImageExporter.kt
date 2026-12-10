package com.qiyi.companion.data.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.qiyi.companion.data.agent.DocumentExporter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure Android Canvas offscreen renderer that converts an AI reply into a crisp
 * 1080px-wide classical garden rice-paper long image (PNG) with a cinnabar seal stamp.
 */
object GardenCardImageExporter {

    private val FENCE_HEADER_REGEX = Regex("""```[a-zA-Z0-9_-]*""")

    fun formatTextForCard(raw: String, maxChars: Int = 3600): String {
        val stripped = DocumentExporter.stripActionTagsForDisplay(raw)
        val cleaned = stripped
            .replace(FENCE_HEADER_REGEX, "")
            .replace(Regex("""\*\*([^*]+)\*\*"""), "$1")
            .replace(Regex("""__([^_]+)__"""), "$1")
            .replace(Regex("""`([^`]+)`"""), "「$1」")
            .replace(Regex("""(?m)^#{1,6}\s+"""), "▌ ")
            .replace(Regex("""(?m)^\s*[-*]\s+"""), "• ")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        return if (cleaned.length > maxChars) {
            cleaned.take(maxChars) + "\n\n……（内容较长，已节选前 $maxChars 字）"
        } else {
            cleaned
        }
    }

    fun renderLongImageToCache(
        context: Context,
        speakerName: String,
        rawContent: String,
        isDarkTheme: Boolean = false
    ): File {
        val width = 1080
        val pad = 72
        val innerWidth = width - pad * 2

        val bgColor = if (isDarkTheme) 0xFF171A1E.toInt() else 0xFFFAF5EA.toInt()
        val cardColor = if (isDarkTheme) 0xFF20252B.toInt() else 0xFFFFFDF7.toInt()
        val inkColor = if (isDarkTheme) 0xFFE8E2D4.toInt() else 0xFF24312C.toInt()
        val textColor = if (isDarkTheme) 0xFFD0C9BA.toInt() else 0xFF333F3A.toInt()
        val mutedColor = if (isDarkTheme) 0xFF8C9490.toInt() else 0xFF7B857F.toInt()
        val borderColor = if (isDarkTheme) 0xFF38414A.toInt() else 0xFFD9CEB8.toInt()
        val accentColor = 0xFFB84336.toInt() // cinnabar seal

        val bodyText = formatTextForCard(rawContent).ifEmpty { "（空白内容）" }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = 36f
            typeface = Typeface.SERIF
        }
        val bodyLayout = StaticLayout.Builder
            .obtain(bodyText, 0, bodyText.length, bodyPaint, innerWidth - 64)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(14f, 1.15f)
            .setIncludePad(false)
            .build()

        val headerHeight = 160
        val footerHeight = 150
        val cardInnerPad = 48
        val rawHeight = pad * 2 + headerHeight + bodyLayout.height + cardInnerPad * 2 + footerHeight
        val totalHeight = rawHeight.coerceIn(720, 6400)

        val bmp = Bitmap.createBitmap(width, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)

        // Outer rice-paper card + double classical hairline border
        val outerRect = RectF(pad.toFloat(), pad.toFloat(), (width - pad).toFloat(), (totalHeight - pad).toFloat())
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
        canvas.drawRoundRect(outerRect, 28f, 28f, cardPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(outerRect, 28f, 28f, borderPaint)
        val innerFrame = RectF(outerRect.left + 12f, outerRect.top + 12f, outerRect.right - 12f, outerRect.bottom - 12f)
        borderPaint.strokeWidth = 1.2f
        canvas.drawRoundRect(innerFrame, 20f, 20f, borderPaint)

        // Header: Speaker + Date
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            textSize = 44f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedColor
            textSize = 26f
            typeface = Typeface.SERIF
        }
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        canvas.drawText(speakerName.ifBlank { "栖忆" }, outerRect.left + 44f, outerRect.top + 86f, titlePaint)
        canvas.drawText(dateStr, outerRect.left + 44f, outerRect.top + 128f, datePaint)

        // Divider line
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            strokeWidth = 1.5f
        }
        canvas.drawLine(
            outerRect.left + 44f,
            outerRect.top + headerHeight,
            outerRect.right - 44f,
            outerRect.top + headerHeight,
            divPaint
        )

        // Body text
        canvas.save()
        canvas.clipRect(
            outerRect.left + 32f,
            outerRect.top + headerHeight + 28f,
            outerRect.right - 32f,
            outerRect.bottom - footerHeight
        )
        canvas.translate(outerRect.left + 44f, outerRect.top + headerHeight + 36f)
        bodyLayout.draw(canvas)
        canvas.restore()

        // Footer: Classical brand + Cinnabar seal stamp
        val footerY = outerRect.bottom - 52f
        canvas.drawText("栖忆 · 本地优先 AI 伴侣", outerRect.left + 44f, footerY, datePaint)

        val sealSize = 68f
        val sealRect = RectF(
            outerRect.right - 44f - sealSize,
            outerRect.bottom - 36f - sealSize,
            outerRect.right - 44f,
            outerRect.bottom - 36f
        )
        val sealFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        canvas.drawRoundRect(sealRect, 10f, 10f, sealFill)
        val sealText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFAF0.toInt()
            textSize = 28f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("栖忆", sealRect.centerX(), sealRect.centerY() + 10f, sealText)

        val outDir = File(context.cacheDir, "share_cards").apply { mkdirs() }
        // Clean up stale cached cards (> 10 files)
        outDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
        val outFile = File(outDir, "qiyi_card_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 96, fos)
        }
        bmp.recycle()
        return outFile
    }

    fun buildShareImageIntent(context: Context, imageFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", imageFile)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
