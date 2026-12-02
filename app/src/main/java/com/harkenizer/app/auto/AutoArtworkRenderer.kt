package com.harkenizer.app.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.EnumMap

/**
 * Generates and caches high-contrast 512x512 album/status artwork for Android Auto.
 *
 * Android Auto extracts palette colors from [METADATA_KEY_ALBUM_ART] to tint the dashboard
 * player background, transforming the blank card into a rich state-aware car companion UI.
 */
object AutoArtworkRenderer {

    enum class AutoVisualState {
        IDLE,
        RECORDING,
        LIVE_LISTENING,
        LIVE_SPEAKING,
        PLAYBACK,
        ERROR
    }

    private const val SIZE = 512
    private val cache = EnumMap<AutoVisualState, Bitmap>(AutoVisualState::class.java)

    @Synchronized
    fun render(state: AutoVisualState): Bitmap {
        return cache.getOrPut(state) { createBitmap(state) }
    }

    private fun createBitmap(state: AutoVisualState): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = SIZE / 2f
        val cy = SIZE / 2f

        val (cStart, cMid, cEnd, glowColor) = when (state) {
            AutoVisualState.IDLE -> listOf(
                Color.parseColor("#0B1226"),
                Color.parseColor("#123C69"),
                Color.parseColor("#0EA5E9"),
                Color.parseColor("#38BDF8")
            )
            AutoVisualState.RECORDING -> listOf(
                Color.parseColor("#2D0A1A"),
                Color.parseColor("#991B1B"),
                Color.parseColor("#EF4444"),
                Color.parseColor("#FCA5A5")
            )
            AutoVisualState.LIVE_LISTENING -> listOf(
                Color.parseColor("#131138"),
                Color.parseColor("#3730A3"),
                Color.parseColor("#0284C7"),
                Color.parseColor("#60A5FA")
            )
            AutoVisualState.LIVE_SPEAKING -> listOf(
                Color.parseColor("#1E1B4B"),
                Color.parseColor("#7C3AED"),
                Color.parseColor("#06B6D4"),
                Color.parseColor("#67E8F9")
            )
            AutoVisualState.PLAYBACK -> listOf(
                Color.parseColor("#062B2B"),
                Color.parseColor("#0F766E"),
                Color.parseColor("#14B8A6"),
                Color.parseColor("#5EEAD4")
            )
            AutoVisualState.ERROR -> listOf(
                Color.parseColor("#2E0E0E"),
                Color.parseColor("#7F1D1D"),
                Color.parseColor("#B45309"),
                Color.parseColor("#FCD34D")
            )
        }

        // Rich gradient backdrop
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                SIZE.toFloat(),
                SIZE.toFloat(),
                intArrayOf(cStart, cMid, cEnd),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), bgPaint)

        // Subtle radial ambient glow behind emblem
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy - 18f,
                210f,
                intArrayOf(withAlpha(glowColor, 115), withAlpha(glowColor, 0)),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy - 18f, 210f, glowPaint)

        when (state) {
            AutoVisualState.IDLE -> drawHarkenizerEmblem(canvas, cx, cy - 14f, glowColor)
            AutoVisualState.RECORDING -> drawRecordingEmblem(canvas, cx, cy - 12f, glowColor)
            AutoVisualState.LIVE_LISTENING -> drawGeminiEmblem(canvas, cx, cy - 14f, glowColor, speaking = false)
            AutoVisualState.LIVE_SPEAKING -> drawGeminiEmblem(canvas, cx, cy - 14f, glowColor, speaking = true)
            AutoVisualState.PLAYBACK -> drawWaveformBars(canvas, cx, cy, glowColor, count = 9, tall = true)
            AutoVisualState.ERROR -> drawErrorEmblem(canvas, cx, cy - 12f, glowColor)
        }

        // Bottom badge strip
        val pillLabel = when (state) {
            AutoVisualState.IDLE -> "HARKENIZER"
            AutoVisualState.RECORDING -> "REC \u2022 VEHICLE MIC"
            AutoVisualState.LIVE_LISTENING -> "GEMINI \u2022 LISTENING"
            AutoVisualState.LIVE_SPEAKING -> "GEMINI \u2022 SPEAKING"
            AutoVisualState.PLAYBACK -> "PLAYING NOTE"
            AutoVisualState.ERROR -> "CHECK PHONE"
        }
        drawBottomBadge(canvas, cx, SIZE - 56f, pillLabel, glowColor)

        return bitmap
    }

    private fun drawHarkenizerEmblem(canvas: Canvas, cx: Float, cy: Float, accent: Int) {
        val outerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND
            color = withAlpha(Color.WHITE, 235)
            pathEffect = DashPathEffect(floatArrayOf(34f, 22f), 0f)
        }
        canvas.drawCircle(cx, cy, 134f, outerRing)

        val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            color = withAlpha(accent, 190)
            pathEffect = DashPathEffect(floatArrayOf(18f, 16f), 8f)
        }
        canvas.drawCircle(cx, cy, 102f, innerRing)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val r = 10f
        canvas.drawRoundRect(RectF(cx - 50f, cy - 56f, cx - 26f, cy + 56f), r, r, barPaint)
        canvas.drawRoundRect(RectF(cx + 26f, cy - 56f, cx + 50f, cy + 56f), r, r, barPaint)
        canvas.drawRoundRect(RectF(cx - 50f, cy - 12f, cx + 50f, cy + 12f), r, r, barPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(cx - 10f, cy - 42f, cx + 10f, cy - 22f), 5f, 5f, dotPaint)
        canvas.drawRoundRect(RectF(cx - 10f, cy + 22f, cx + 10f, cy + 42f), 5f, 5f, dotPaint)
    }

    private fun drawRecordingEmblem(canvas: Canvas, cx: Float, cy: Float, accent: Int) {
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            color = withAlpha(accent, 175)
        }
        canvas.drawCircle(cx, cy - 18f, 118f, halo)

        val recDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy - 18f, 44f, recDot)

        val coreDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EF4444")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy - 18f, 24f, coreDot)

        drawWaveformBars(canvas, cx, cy + 88f, Color.WHITE, count = 7, tall = false)
    }

    private fun drawGeminiEmblem(canvas: Canvas, cx: Float, cy: Float, accent: Int, speaking: Boolean) {
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (speaking) 10f else 6f
            color = withAlpha(accent, if (speaking) 210 else 150)
            pathEffect = if (speaking) null else DashPathEffect(floatArrayOf(22f, 16f), 0f)
        }
        canvas.drawCircle(cx, cy - 10f, 128f, ring)

        drawSparkle(canvas, cx, cy - 14f, 76f, Color.WHITE)
        drawSparkle(canvas, cx + 68f, cy - 78f, 26f, accent)

        if (speaking) {
            drawWaveformBars(canvas, cx, cy + 86f, accent, count = 9, tall = false)
        }
    }

    private fun drawSparkle(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        val inner = radius * 0.24f
        val path = Path().apply {
            moveTo(cx, cy - radius)
            quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + radius, cy)
            quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + radius)
            quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - radius, cy)
            quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - radius)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, paint)
    }

    private fun drawWaveformBars(canvas: Canvas, cx: Float, cy: Float, color: Int, count: Int, tall: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = withAlpha(color, 235)
            style = Paint.Style.FILL
        }
        val spacing = if (tall) 34f else 28f
        val width = if (tall) 16f else 13f
        val maxH = if (tall) 136f else 48f
        val startX = cx - ((count - 1) * spacing) / 2f
        val mid = (count - 1) / 2f
        for (i in 0 until count) {
            val dist = kotlin.math.abs(i - mid) / mid.coerceAtLeast(1f)
            val height = (maxH * (1f - dist * 0.65f)).coerceAtLeast(18f)
            val left = startX + i * spacing - width / 2f
            val rect = RectF(left, cy - height / 2f, left + width, cy + height / 2f)
            canvas.drawRoundRect(rect, width / 2f, width / 2f, paint)
        }
    }

    private fun drawErrorEmblem(canvas: Canvas, cx: Float, cy: Float, accent: Int) {
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 12f
            color = accent
        }
        canvas.drawCircle(cx, cy, 108f, ring)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(cx - 12f, cy - 62f, cx + 12f, cy + 16f), 12f, 12f, paint)
        canvas.drawCircle(cx, cy + 44f, 13f, paint)
    }

    private fun drawBottomBadge(canvas: Canvas, cx: Float, cy: Float, label: String, accent: Int) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f
            letterSpacing = 0.08f
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        val pillWidth = (textPaint.measureText(label) + 54f).coerceAtLeast(220f)
        val pillRect = RectF(cx - pillWidth / 2f, cy - 24f, cx + pillWidth / 2f, cy + 24f)

        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.BLACK, 110)
            style = Paint.Style.FILL
        }
        val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 145)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(pillRect, 24f, 24f, pillBg)
        canvas.drawRoundRect(pillRect, 24f, 24f, pillBorder)

        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, cx, baseline, textPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
