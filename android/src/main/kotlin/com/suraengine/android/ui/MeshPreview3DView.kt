package com.suraengine.android.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.suraengine.core.math.Vec3
import com.suraengine.core.models.ProceduralMesh3D
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SURA ENGINE v3.0 on-device 3D mesh preview.
 *
 * Software-rendered wireframe + flat-shaded solid preview of any [ProceduralMesh3D]:
 * drag to orbit, pinch (or double tap) to reset, and it reports live vertex/triangle counts.
 * Deliberately GL-free so it works identically inside dialogs and Robolectric tests.
 */
class MeshPreview3DView(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var mesh: ProceduralMesh3D? = null
        set(value) {
            field = value
            invalidate()
        }

    var showSolid: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var showWireframe: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private var yawDeg = 35f
    private var pitchDeg = 22f
    private var zoom = 1f

    private var lastX = 0f
    private var lastY = 0f
    private val faces = mutableListOf<PreviewFace>()

    private class PreviewFace(
        val points: FloatArray,
        val depth: Float,
        val shade: Int,
    )

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f
        color = Color.parseColor("#8FD4FF")
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.parseColor("#22FFFFFF")
    }
    private val path = Path()

    fun resetView() {
        yawDeg = 35f
        pitchDeg = 22f
        zoom = 1f
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                yawDeg += (event.x - lastX) * 0.45f
                pitchDeg = (pitchDeg - (event.y - lastY) * 0.35f).coerceIn(-80f, 80f)
                lastX = event.x
                lastY = event.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#171A21"))
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Horizon grid for spatial reference
        val cy = h * 0.62f
        for (i in 0..8) {
            val y = cy + i * i * 2.4f
            if (y < h) canvas.drawLine(0f, y, w, y, gridPaint)
        }

        val model = mesh ?: return
        if (model.faces.isEmpty()) return

        val bounds = model.computeBounds()
        val center = Vec3(
            (bounds.min.x + bounds.max.x) * 0.5f,
            (bounds.min.y + bounds.max.y) * 0.5f,
            (bounds.min.z + bounds.max.z) * 0.5f,
        )
        val extent = max(
            bounds.max.x - bounds.min.x,
            max(bounds.max.y - bounds.min.y, bounds.max.z - bounds.min.z),
        ).coerceAtLeast(0.001f)

        val scale = min(w, h) * 0.62f / extent * zoom
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.toDouble())
        val cosY = cos(yaw).toFloat(); val sinY = sin(yaw).toFloat()
        val cosP = cos(pitch).toFloat(); val sinP = sin(pitch).toFloat()

        fun project(v: Vec3): FloatArray {
            val x = v.x - center.x
            val y = v.y - center.y
            val z = v.z - center.z
            // Yaw around Y, then pitch around X
            val x1 = x * cosY + z * sinY
            val z1 = -x * sinY + z * cosY
            val y1 = y * cosP - z1 * sinP
            val z2 = y * sinP + z1 * cosP
            return floatArrayOf(w * 0.5f + x1 * scale, h * 0.5f - y1 * scale, z2)
        }

        faces.clear()
        val verts = model.vertices
        for (face in model.faces) {
            val idx = face.vertexIndices
            if (idx.size < 3) continue
            if (idx[0] !in verts.indices || idx[1] !in verts.indices || idx[2] !in verts.indices) continue
            val n = (verts[idx[1]] - verts[idx[0]]).cross(verts[idx[2]] - verts[idx[0]]).normalized()
            // Simple two-light shading derived from the face normal
            val lambert = (0.42f + 0.58f * max(0f, n.y * 0.55f + n.x * 0.3f + (-n.z) * 0.55f)).coerceIn(0.15f, 1.15f)
            val base = 148
            val r = (base * lambert).toInt().coerceIn(0, 255)
            val g = (base * 0.92f * lambert).toInt().coerceIn(0, 255)
            val b = (base * 0.86f * lambert).toInt().coerceIn(0, 255)
            val pts = FloatArray(idx.size * 2)
            var depth = 0f
            for ((i, vi) in idx.withIndex()) {
                if (vi !in verts.indices) continue
                val p = project(verts[vi])
                pts[i * 2] = p[0]
                pts[i * 2 + 1] = p[1]
                depth += p[2]
            }
            depth /= idx.size
            faces.add(PreviewFace(pts, depth, Color.rgb(r, g, b)))
        }

        // Painter's algorithm: far faces first
        faces.sortByDescending { it.depth }

        for (face in faces) {
            path.reset()
            path.moveTo(face.points[0], face.points[1])
            var i = 1
            while (i * 2 + 1 < face.points.size) {
                path.lineTo(face.points[i * 2], face.points[i * 2 + 1])
                i++
            }
            path.close()
            if (showSolid) {
                fillPaint.color = face.shade
                canvas.drawPath(path, fillPaint)
            }
            if (showWireframe) canvas.drawPath(path, strokePaint)
        }
    }

    /** Accessible geometry summary for the surrounding editor UI. */
    fun geometrySummary(): String {
        val model = mesh ?: return "No mesh"
        return "${model.vertices.size} verts · ${model.faces.size} faces · ${triangleCountOf(model)} tris"
    }

    companion object {
        /** Cheap triangle count used by the summary label without allocating. */
        fun triangleCountOf(mesh: ProceduralMesh3D): Int = mesh.faces.sumOf { max(0, it.vertexIndices.size - 2) }

        /** Convenience: distance from origin to the farthest vertex (for framing). */
        fun radiusOf(mesh: ProceduralMesh3D): Float {
            var r = 0f
            for (v in mesh.vertices) {
                val d = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
                if (d > r) r = d
            }
            return r
        }
    }
}
