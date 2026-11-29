package com.suraengine.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * SURA ENGINE v3.0 pixel / texture painter surface.
 *
 * Renders a [Bitmap] with nearest-neighbour integer scaling, a transparency checkerboard and
 * (when zoomed in) a crisp pixel grid. Supports pencil, eraser, bucket fill and eyedropper with
 * a single-step undo snapshot — used by both the 2D sprite painter and the 3D texture painter.
 */
class PixelCanvasView(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Tool { PENCIL, ERASER, FILL, PICKER }

    var tool: Tool = Tool.PENCIL
        set(value) {
            field = value
            invalidate()
        }

    var paintColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var brushSize: Int = 1
        set(value) {
            field = value.coerceIn(1, 32)
            invalidate()
        }

    /** Reported when the eyedropper picks a color. */
    var onColorPicked: ((Int) -> Unit)? = null

    /** Reported after each edit so the host dialog can mark itself dirty. */
    var onEdited: (() -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var undoSnapshot: Bitmap? = null
    private var zoom: Float = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    private val checkerPaint = Paint()
    private val bitmapPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val gridPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.parseColor("#33000000")
    }
    private val borderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#4A5568")
    }
    private val brushPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.parseColor("#FFD166")
    }
    private val dstRect = Rect()
    private var lastPixelX = -1
    private var lastPixelY = -1

    fun setBitmap(source: Bitmap?) {
        bitmap = source
        undoSnapshot = null
        recomputeZoom()
        invalidate()
    }

    fun currentBitmap(): Bitmap? = bitmap

    /** Creates a blank canvas of [w]x[h] with transparent pixels. */
    fun newCanvas(w: Int, h: Int) {
        setBitmap(Bitmap.createBitmap(w.coerceIn(2, 1024), h.coerceIn(2, 1024), Bitmap.Config.ARGB_8888))
    }

    fun undo() {
        val snap = undoSnapshot ?: return
        bitmap = snap.copy(Bitmap.Config.ARGB_8888, true)
        undoSnapshot = null
        invalidate()
        onEdited?.invoke()
    }

    fun clear(color: Int = Color.TRANSPARENT) {
        val bmp = bitmap ?: return
        pushUndo()
        bmp.eraseColor(color)
        invalidate()
        onEdited?.invoke()
    }

    fun flipHorizontal() {
        val bmp = bitmap ?: return
        pushUndo()
        val matrix = android.graphics.Matrix().apply { postScale(-1f, 1f) }
        val flipped = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, false)
        bitmap = flipped
        invalidate()
        onEdited?.invoke()
    }

    private fun pushUndo() {
        val bmp = bitmap ?: return
        undoSnapshot = bmp.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun recomputeZoom() {
        val bmp = bitmap ?: return
        val vw = width.toFloat().takeIf { it > 0f } ?: 1f
        val vh = height.toFloat().takeIf { it > 0f } ?: 1f
        val fit = min(vw / bmp.width, vh / bmp.height)
        zoom = max(1f, fit.coerceAtMost(24f))
        offsetX = (vw - bmp.width * zoom) * 0.5f
        offsetY = (vh - bmp.height * zoom) * 0.5f
    }

    private fun viewToPixel(x: Float, y: Float): Pair<Int, Int>? {
        val bmp = bitmap ?: return null
        val px = ((x - offsetX) / zoom).toInt()
        val py = ((y - offsetY) / zoom).toInt()
        if (px !in 0 until bmp.width || py !in 0 until bmp.height) return null
        return px to py
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeZoom()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        val (px, py) = viewToPixel(event.x, event.y) ?: run {
            if (event.actionMasked == MotionEvent.ACTION_UP) lastPixelX = -1
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pushUndo()
                parent?.requestDisallowInterceptTouchEvent(true)
                lastPixelX = -1
                applyTool(bmp, px, py)
            }
            MotionEvent.ACTION_MOVE -> applyTool(bmp, px, py)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastPixelX = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                onEdited?.invoke()
            }
        }
        invalidate()
        return true
    }

    private fun applyTool(bmp: Bitmap, px: Int, py: Int) {
        when (tool) {
            Tool.PICKER -> {
                val picked = bmp.getPixel(px, py)
                onColorPicked?.invoke(picked)
                return
            }
            Tool.FILL -> {
                floodFill(bmp, px, py, paintColor)
                return
            }
            else -> Unit
        }
        val color = if (tool == Tool.ERASER) Color.TRANSPARENT else paintColor
        val radius = (brushSize - 1) / 2
        // Bresenham-ish line between successive samples so fast drags stay continuous.
        if (lastPixelX >= 0 && lastPixelY >= 0) {
            var x0 = lastPixelX
            var y0 = lastPixelY
            val dx = kotlin.math.abs(px - x0)
            val dy = kotlin.math.abs(py - y0)
            val sx = if (x0 < px) 1 else -1
            val sy = if (y0 < py) 1 else -1
            var err = dx - dy
            while (true) {
                stamp(bmp, x0, y0, radius, color)
                if (x0 == px && y0 == py) break
                val e2 = err * 2
                if (e2 > -dy) { err -= dy; x0 += sx }
                if (e2 < dx) { err += dx; y0 += sy }
            }
        } else {
            stamp(bmp, px, py, radius, color)
        }
        lastPixelX = px
        lastPixelY = py
    }

    private fun stamp(bmp: Bitmap, cx: Int, cy: Int, radius: Int, color: Int) {
        if (radius <= 0) {
            if (cx in 0 until bmp.width && cy in 0 until bmp.height) bmp.setPixel(cx, cy, color)
            return
        }
        for (y in cy - radius..cy + radius) {
            for (x in cx - radius..cx + radius) {
                if (x !in 0 until bmp.width || y !in 0 until bmp.height) continue
                val ddx = x - cx
                val ddy = y - cy
                if (ddx * ddx + ddy * ddy <= radius * radius + radius) bmp.setPixel(x, y, color)
            }
        }
    }

    private fun floodFill(bmp: Bitmap, startX: Int, startY: Int, newColor: Int) {
        val target = bmp.getPixel(startX, startY)
        if (target == newColor) return
        val w = bmp.width
        val h = bmp.height
        val queue = ArrayDeque<Int>()
        queue.addLast(startY * w + startX)
        var guard = 0
        while (queue.isNotEmpty() && guard < w * h * 2) {
            guard++
            val packed = queue.removeFirst()
            val x = packed % w
            val y = packed / w
            if (x !in 0 until w || y !in 0 until h) continue
            if (bmp.getPixel(x, y) != target) continue
            bmp.setPixel(x, y, newColor)
            if (x > 0) queue.addLast(y * w + (x - 1))
            if (x < w - 1) queue.addLast(y * w + (x + 1))
            if (y > 0) queue.addLast((y - 1) * w + x)
            if (y < h - 1) queue.addLast((y + 1) * w + x)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap
        if (bmp == null) {
            canvas.drawColor(Color.parseColor("#14171D"))
            return
        }
        dstRect.set(
            offsetX.toInt(),
            offsetY.toInt(),
            (offsetX + bmp.width * zoom).toInt(),
            (offsetY + bmp.height * zoom).toInt(),
        )

        // Transparency checkerboard behind the texture
        val cell = 8
        for (y in dstRect.top until dstRect.bottom step cell) {
            for (x in dstRect.left until dstRect.right step cell) {
                checkerPaint.color = if (((x - dstRect.left) / cell + (y - dstRect.top) / cell) % 2 == 0) {
                    Color.parseColor("#2A2F3A")
                } else {
                    Color.parseColor("#22262F")
                }
                canvas.drawRect(
                    x.toFloat(),
                    y.toFloat(),
                    min(x + cell, dstRect.right).toFloat(),
                    min(y + cell, dstRect.bottom).toFloat(),
                    checkerPaint,
                )
            }
        }

        canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)
        canvas.drawRect(dstRect, borderPaint)

        if (zoom >= 8f) {
            var x = dstRect.left.toFloat()
            while (x <= dstRect.right) {
                canvas.drawLine(x, dstRect.top.toFloat(), x, dstRect.bottom.toFloat(), gridPaint)
                x += zoom
            }
            var y = dstRect.top.toFloat()
            while (y <= dstRect.bottom) {
                canvas.drawLine(dstRect.left.toFloat(), y, dstRect.right.toFloat(), y, gridPaint)
                y += zoom
            }
        }

        // Brush preview ring
        if (brushSize > 1) {
            val r = (brushSize / 2f) * zoom
            canvas.drawCircle(dstRect.centerX().toFloat(), dstRect.centerY().toFloat(), r, brushPaint)
        }
    }

    /** Nearest pixel color, or transparent when outside the canvas. */
    fun colorAt(x: Int, y: Int): Int {
        val bmp = bitmap ?: return Color.TRANSPARENT
        if (x !in 0 until bmp.width || y !in 0 until bmp.height) return Color.TRANSPARENT
        return bmp.getPixel(x, y)
    }
}
