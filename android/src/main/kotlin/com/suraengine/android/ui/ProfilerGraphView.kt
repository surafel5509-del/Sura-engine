package com.suraengine.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/**
 * Real-time rolling 60-sample FPS & Frame-Time profiler graph rendered on native Android Canvas.
 */
class ProfilerGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val maxSamples = 60
    private val fpsSamples = FloatArray(maxSamples) { 60f }
    private var cursor = 0
    private var filled = 0

    private val bgPaint = Paint().apply { color = Color.parseColor("#181C24") }
    private val gridPaint = Paint().apply {
        color = Color.parseColor("#2B3242")
        strokeWidth = 1f
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3CCF65")
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#333CCF65")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#99A6BA")
        textSize = 20f
    }
    private val path = Path()
    private val fillPath = Path()

    fun pushSample(fps: Int) {
        fpsSamples[cursor] = fps.coerceIn(0, 120).toFloat()
        cursor = (cursor + 1) % maxSamples
        if (filled < maxSamples) filled++
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Reference horizontal guide lines at 30 FPS and 60 FPS
        val y60 = h * (1f - 60f / 90f)
        val y30 = h * (1f - 30f / 90f)
        canvas.drawLine(0f, y60, w, y60, gridPaint)
        canvas.drawLine(0f, y30, w, y30, gridPaint)

        val count = filled.coerceAtLeast(2)
        val stepX = w / (maxSamples - 1).coerceAtLeast(1)
        path.reset()
        fillPath.reset()

        var latestFps = 60f
        for (i in 0 until count) {
            val idx = if (filled < maxSamples) i else (cursor + i) % maxSamples
            val fps = fpsSamples[idx]
            latestFps = fps
            val px = i * stepX
            val py = (h - (fps / 90f) * h).coerceIn(4f, h - 4f)
            if (i == 0) {
                path.moveTo(px, py)
                fillPath.moveTo(px, h)
                fillPath.lineTo(px, py)
            } else {
                path.lineTo(px, py)
                fillPath.lineTo(px, py)
            }
            if (i == count - 1) {
                fillPath.lineTo(px, h)
                fillPath.close()
            }
        }

        val strokeCol = when {
            latestFps >= 50f -> Color.parseColor("#3CCF65")
            latestFps >= 30f -> Color.parseColor("#E8B238")
            else -> Color.parseColor("#EB4D4D")
        }
        linePaint.color = strokeCol
        fillPaint.color = (strokeCol and 0x00FFFFFF) or 0x33000000

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(path, linePaint)

        textPaint.textSize = (resources.displayMetrics.density * 9f).coerceIn(14f, 26f)
        canvas.drawText("60 FPS", 8f, y60 - 4f, textPaint)
        canvas.drawText("30 FPS", 8f, y30 - 4f, textPaint)
    }
}
