package com.suraengine.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.suraengine.core.animation.AnimationClip

/**
 * Custom compact dark-charcoal keyframe timeline canvas optimized for touch scrubbing.
 */
class TimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var clip: AnimationClip = AnimationClip()
        set(value) {
            field = value
            invalidate()
        }

    var playheadSeconds: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    var onSeek: ((Float) -> Unit)? = null

    private val bgPaint = Paint().apply { color = Color.parseColor("#202329") }
    private val headerPaint = Paint().apply { color = Color.parseColor("#292D34") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#303640"); strokeWidth = 1f }
    private val borderPaint = Paint().apply { color = Color.parseColor("#414750"); strokeWidth = 1f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AAB5C2")
        textSize = 24f
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A7AB5")
        strokeWidth = 3f
    }
    private val keyframePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B5894A")
        style = Paint.Style.FILL
    }
    private val diamondPath = Path()

    private val labelGutterPx = 150f
    private val rulerHeightPx = 30f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= labelGutterPx || h <= rulerHeightPx) return

        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawRect(0f, 0f, w, rulerHeightPx, headerPaint)
        canvas.drawRect(0f, 0f, labelGutterPx, h, headerPaint)

        val duration = clip.durationSeconds.coerceAtLeast(0.1f)
        val timelineW = (w - labelGutterPx - 12f).coerceAtLeast(1f)

        // Draw time ticks every 0.25s
        val tickStep = 0.25f
        var t = 0f
        while (t <= duration + 0.001f) {
            val x = labelGutterPx + (t / duration) * timelineW
            canvas.drawLine(x, rulerHeightPx, x, h, gridPaint)
            if (((t * 100f).toInt() % 50) == 0) {
                canvas.drawText(String.format("%.1fs", t), x + 3f, rulerHeightPx - 8f, textPaint)
            }
            t += tickStep
        }

        // Draw animation tracks and keyframe diamonds
        val rowHeight = 28f
        clip.tracks.forEachIndexed { idx, track ->
            val top = rulerHeightPx + idx * rowHeight
            val centerY = top + rowHeight * 0.5f
            if (top > h) return@forEachIndexed
            canvas.drawLine(0f, top + rowHeight, w, top + rowHeight, borderPaint)
            canvas.drawText(track.property.name.replace("POSITION_", "Pos ").replace("ROTATION_", "Rot ").replace("SCALE_", "Scl "), 8f, centerY + 8f, textPaint)

            for (kf in track.keyframes) {
                val kx = labelGutterPx + (kf.timeSeconds / duration).coerceIn(0f, 1f) * timelineW
                val r = 7f
                diamondPath.reset()
                diamondPath.moveTo(kx, centerY - r)
                diamondPath.lineTo(kx + r, centerY)
                diamondPath.lineTo(kx, centerY + r)
                diamondPath.lineTo(kx - r, centerY)
                diamondPath.close()
                canvas.drawPath(diamondPath, keyframePaint)
            }
        }

        // Gutter border & Playhead line
        canvas.drawLine(labelGutterPx, 0f, labelGutterPx, h, borderPaint)
        canvas.drawLine(0f, rulerHeightPx, w, rulerHeightPx, borderPaint)

        val px = labelGutterPx + (playheadSeconds / duration).coerceIn(0f, 1f) * timelineW
        canvas.drawLine(px, 0f, px, h, playheadPaint)
        canvas.drawCircle(px, rulerHeightPx * 0.5f, 6f, playheadPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            val timelineW = (width - labelGutterPx - 12f).coerceAtLeast(1f)
            val norm = ((event.x - labelGutterPx) / timelineW).coerceIn(0f, 1f)
            val newTime = norm * clip.durationSeconds
            playheadSeconds = newTime
            onSeek?.invoke(newTime)
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }
        return super.onTouchEvent(event)
    }
}
