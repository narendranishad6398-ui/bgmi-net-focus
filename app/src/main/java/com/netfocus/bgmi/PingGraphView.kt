package com.netfocus.bgmi

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Real-time sparkline graph for recent TCP RTT ping samples.
 */
class PingGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var samples: List<Int> = emptyList()
    private val linePath = Path()
    private val fillPath = Path()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x268FA3BF
        strokeWidth = dp(1f)
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(5f)), 0f)
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_cyan)
        strokeWidth = dp(2.2f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val lossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.accent_crimson)
        strokeWidth = dp(2f)
        style = Paint.Style.STROKE
    }

    private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted)
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
    }

    fun setSamples(newSamples: List<Int>) {
        samples = newSamples
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = dp(10f)
        val padBottom = dp(10f)
        val padSide = dp(6f)
        val usableW = (w - padSide * 2f).coerceAtLeast(1f)
        val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

        // Subtle horizontal reference grid
        canvas.drawLine(padSide, padTop, w - padSide, padTop, gridPaint)
        canvas.drawLine(padSide, padTop + usableH / 2f, w - padSide, padTop + usableH / 2f, gridPaint)
        canvas.drawLine(padSide, h - padBottom, w - padSide, h - padBottom, gridPaint)

        if (samples.isEmpty()) {
            canvas.drawText("Tap TEST or Boost to measure live ping", w / 2f, h / 2f + dp(4f), emptyTextPaint)
            return
        }

        val validValues = samples.filter { it >= 0 }
        val maxVal = ((validValues.maxOrNull() ?: 100).coerceAtLeast(60) * 1.25f).coerceAtMost(600f)
        val latest = validValues.lastOrNull() ?: 999
        val accentColor = when {
            latest <= 45 -> ContextCompat.getColor(context, R.color.accent_emerald)
            latest <= 90 -> ContextCompat.getColor(context, R.color.accent_amber)
            else -> ContextCompat.getColor(context, R.color.accent_crimson)
        }

        linePaint.color = accentColor
        dotPaint.color = accentColor
        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, h - padBottom,
            (accentColor and 0x00FFFFFF) or 0x44000000,
            0x00000000,
            Shader.TileMode.CLAMP
        )

        val slots = (samples.size - 1).coerceAtLeast(1)
        val stepX = usableW / slots.toFloat()

        linePath.reset()
        fillPath.reset()

        var segmentOpen = false
        var lastValidX = padSide
        var lastValidY = h - padBottom

        for (i in samples.indices) {
            val valMs = samples[i]
            val x = if (samples.size == 1) w / 2f else padSide + i * stepX
            if (valMs < 0) {
                // Draw packet loss tick
                canvas.drawLine(x, h - padBottom - dp(12f), x, h - padBottom, lossPaint)
                segmentOpen = false
                continue
            }

            val norm = (valMs / maxVal).coerceIn(0f, 1f)
            val y = (h - padBottom) - norm * usableH
            if (!segmentOpen) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h - padBottom)
                fillPath.lineTo(x, y)
                segmentOpen = true
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            lastValidX = x
            lastValidY = y
        }

        if (validValues.size >= 2) {
            fillPath.lineTo(lastValidX, h - padBottom)
            fillPath.close()
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
        }

        if (validValues.isNotEmpty()) {
            canvas.drawCircle(lastValidX, lastValidY, dp(3.8f), dotPaint)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
