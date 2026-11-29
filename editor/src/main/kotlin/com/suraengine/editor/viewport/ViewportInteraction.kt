package com.suraengine.editor.viewport

import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

enum class ToolMode {
    SELECT,
    MOVE,
    ROTATE,
    SCALE,
    RECT,
    TILE_PAINT,
    TILE_ERASE,
}

enum class ViewportTab {
    SCENE,
    GAME,
}

enum class TransformSpace {
    WORLD,
    LOCAL,
}

enum class GizmoAxis {
    NONE,
    X,
    Y,
    Z,
    XY_PLANE,
    CENTER,
    ROTATE_RING,
    ROTATE_X,
    ROTATE_Y,
    ROTATE_Z,
    RECT_TL,
    RECT_TR,
    RECT_BL,
    RECT_BR,
    RECT_L,
    RECT_R,
    RECT_T,
    RECT_B,
}

data class Camera2DViewportState(
    var centerX: Float = 0.5f,
    var centerY: Float = 0.2f,
    var zoom: Float = 1.0f, // higher zoom = zoomed out (libGDX OrthographicCamera.zoom convention)
)

data class Camera3DViewportState(
    var target: Vec3 = Vec3.ZERO,
    var distance: Float = 12f,
    var yawDegrees: Float = 38f,
    var pitchDegrees: Float = 26f,
)

object ViewportHitTester {
    /**
     * Picks the topmost 2D GameObject under world coordinate (wx, wy).
     */
    fun pick2D(scene: Scene, wx: Float, wy: Float, defaultPickSize: Float = 0.85f): GameObject? {
        val candidates = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .sortedByDescending { it.getComponent<SpriteRendererComponent>()?.sortingOrder ?: -100 }

        for (obj in candidates) {
            // Avoid accidentally selecting full-screen parallax backdrops over gameplay sprites unless nothing else hit
            val sprite = obj.getComponent<SpriteRendererComponent>()
            if (sprite == null && obj.components.size == 1) continue
            val wt = scene.getWorldTransform(obj.id)
            val w = (sprite?.width ?: defaultPickSize) * abs(wt.scale.x).coerceAtLeast(0.25f)
            val h = (sprite?.height ?: defaultPickSize) * abs(wt.scale.y).coerceAtLeast(0.25f)
            if (MathUtil.pointInRotatedBox2D(wx, wy, wt.position.x, wt.position.y, w, h, wt.rotationEuler.z)) {
                return obj
            }
        }
        return null
    }

    fun pick3D(scene: Scene, ray: Ray3): GameObject? {
        val hit = Collision3DSystem.raycast(scene, ray) ?: return null
        return scene.getObject(hit.objectId)
    }

    /**
     * Touch-friendly 2D gizmo handle hit-test around an object's world position.
     * Supports Move (X/Y/Center/XY), Scale (X/Y/Center), Rotate (Ring), and Rect (4 corners + 4 edges + Center).
     */
    fun pickGizmo2D(
        tool: ToolMode,
        worldX: Float,
        worldY: Float,
        anchorX: Float,
        anchorY: Float,
        handleLength: Float,
        hitRadius: Float,
        boxHalfW: Float = 0.5f,
        boxHalfH: Float = 0.5f,
        rotationDeg: Float = 0f,
    ): GizmoAxis {
        val dx = worldX - anchorX
        val dy = worldY - anchorY
        val distCenter = sqrt(dx * dx + dy * dy)

        return when (tool) {
            ToolMode.SELECT -> GizmoAxis.NONE
            ToolMode.MOVE -> {
                // Center free-drag handle (priority on small touch targets)
                if (distCenter <= hitRadius * 0.72f) return GizmoAxis.CENTER
                // Translucent XY plane mini-square in +X/+Y quadrant
                val planeSize = handleLength * 0.34f
                if (dx in (hitRadius * 0.3f)..planeSize && dy in (hitRadius * 0.3f)..planeSize) {
                    return GizmoAxis.XY_PLANE
                }
                // X axis shaft & arrow tip
                if (dx in 0f..(handleLength + hitRadius * 0.9f) && abs(dy) <= hitRadius * 0.85f) {
                    return GizmoAxis.X
                }
                // Y axis shaft & arrow tip
                if (dy in 0f..(handleLength + hitRadius * 0.9f) && abs(dx) <= hitRadius * 0.85f) {
                    return GizmoAxis.Y
                }
                GizmoAxis.NONE
            }
            ToolMode.SCALE -> {
                // Center uniform scale diamond/cube
                if (distCenter <= hitRadius * 0.72f) return GizmoAxis.CENTER
                // X axis scale bar + tip
                if (dx in 0f..(handleLength + hitRadius * 0.9f) && abs(dy) <= hitRadius * 0.85f) {
                    return GizmoAxis.X
                }
                // Y axis scale bar + tip
                if (dy in 0f..(handleLength + hitRadius * 0.9f) && abs(dx) <= hitRadius * 0.85f) {
                    return GizmoAxis.Y
                }
                GizmoAxis.NONE
            }
            ToolMode.ROTATE -> {
                // Generous touch annulus around the rotation circle
                if (abs(distCenter - handleLength) <= hitRadius * 1.15f) {
                    GizmoAxis.ROTATE_RING
                } else {
                    GizmoAxis.NONE
                }
            }
            ToolMode.RECT -> {
                // Transform point into object's local unrotated space for corner/edge handle tests
                val rad = -rotationDeg * MathUtil.DEG_TO_RAD
                val cosA = cos(rad.toDouble()).toFloat()
                val sinA = sin(rad.toDouble()).toFloat()
                val lx = dx * cosA - dy * sinA
                val ly = dx * sinA + dy * cosA
                val hr = hitRadius * 0.85f

                // 4 Corners first (highest priority)
                if (hypot2(lx + boxHalfW, ly - boxHalfH) <= hr) return GizmoAxis.RECT_TL
                if (hypot2(lx - boxHalfW, ly - boxHalfH) <= hr) return GizmoAxis.RECT_TR
                if (hypot2(lx + boxHalfW, ly + boxHalfH) <= hr) return GizmoAxis.RECT_BL
                if (hypot2(lx - boxHalfW, ly + boxHalfH) <= hr) return GizmoAxis.RECT_BR

                // 4 Edge midpoints
                if (hypot2(lx + boxHalfW, ly) <= hr) return GizmoAxis.RECT_L
                if (hypot2(lx - boxHalfW, ly) <= hr) return GizmoAxis.RECT_R
                if (hypot2(lx, ly - boxHalfH) <= hr) return GizmoAxis.RECT_T
                if (hypot2(lx, ly + boxHalfH) <= hr) return GizmoAxis.RECT_B

                // Inside rect = move whole rect freely
                if (abs(lx) <= boxHalfW && abs(ly) <= boxHalfH) return GizmoAxis.CENTER
                GizmoAxis.NONE
            }
            ToolMode.TILE_PAINT, ToolMode.TILE_ERASE -> GizmoAxis.NONE
        }
    }

    /**
     * Exact 3D ray-based gizmo handle picker supporting Move (X/Y/Z/Center),
     * Scale (X/Y/Z/Center), and Rotate (X/Y/Z orthogonal 3D rings).
     */
    fun pickGizmo3D(
        tool: ToolMode,
        ray: Ray3,
        anchor: Vec3,
        handleLength: Float,
        hitRadius: Float,
    ): GizmoAxis {
        val dir = ray.direction.normalized()
        val normRay = Ray3(ray.origin, dir)

        return when (tool) {
            ToolMode.SELECT, ToolMode.RECT, ToolMode.TILE_PAINT, ToolMode.TILE_ERASE -> GizmoAxis.NONE
            ToolMode.MOVE, ToolMode.SCALE -> {
                // Center sphere hit
                if (distanceRayToPoint3D(normRay, anchor) <= hitRadius * 0.65f) {
                    return GizmoAxis.CENTER
                }
                val dX = distanceRayToSegment3D(normRay, anchor, Vec3(anchor.x + handleLength, anchor.y, anchor.z))
                val dY = distanceRayToSegment3D(normRay, anchor, Vec3(anchor.x, anchor.y + handleLength, anchor.z))
                val dZ = distanceRayToSegment3D(normRay, anchor, Vec3(anchor.x, anchor.y, anchor.z + handleLength))
                val best = minOf(dX, dY, dZ)
                if (best > hitRadius) return GizmoAxis.NONE
                when (best) {
                    dX -> GizmoAxis.X
                    dY -> GizmoAxis.Y
                    else -> GizmoAxis.Z
                }
            }
            ToolMode.ROTATE -> {
                val dRingX = distanceRayToRing3D(normRay, anchor, Vec3(1f, 0f, 0f), handleLength)
                val dRingY = distanceRayToRing3D(normRay, anchor, Vec3(0f, 1f, 0f), handleLength)
                val dRingZ = distanceRayToRing3D(normRay, anchor, Vec3(0f, 0f, 1f), handleLength)
                val best = minOf(dRingX, dRingY, dRingZ)
                if (best > hitRadius * 1.15f) return GizmoAxis.NONE
                when (best) {
                    dRingX -> GizmoAxis.ROTATE_X
                    dRingY -> GizmoAxis.ROTATE_Y
                    else -> GizmoAxis.ROTATE_Z
                }
            }
        }
    }

    /**
     * Exact closest scalar parameter `t` along line `origin + t * axisDir` to 3D ray.
     * Used for silky-smooth, zero-jitter 3D axis translation and scaling.
     */
    fun closestParameterOnAxis3D(ray: Ray3, origin: Vec3, axisDir: Vec3): Float {
        val u = ray.direction.normalized()
        val v = axisDir.normalized()
        val w0 = ray.origin - origin
        val a = u.dot(u) // 1
        val b = u.dot(v)
        val c = v.dot(v) // 1
        val d = u.dot(w0)
        val e = v.dot(w0)
        val denom = a * c - b * b
        if (abs(denom) < 1e-5f) return 0f
        return (a * e - b * d) / denom
    }

    /**
     * Intersects a 3D ray with plane `(P - planePoint) . planeNormal = 0`.
     */
    fun intersectRayPlane(ray: Ray3, planePoint: Vec3, planeNormal: Vec3): Vec3? {
        val denom = ray.direction.dot(planeNormal)
        if (abs(denom) < 1e-5f) return null
        val t = (planePoint - ray.origin).dot(planeNormal) / denom
        if (t < 0f) return null
        return ray.pointAt(t)
    }

    /**
     * Signed angle in degrees of `point - center` projected onto the plane orthogonal to `axisNormal`.
     */
    fun angleOnPlane3D(point: Vec3, center: Vec3, axisNormal: Vec3): Float {
        val rel = point - center
        val rad = when {
            abs(axisNormal.x) > 0.5f -> atan2(rel.z.toDouble(), rel.y.toDouble())
            abs(axisNormal.y) > 0.5f -> atan2(rel.x.toDouble(), rel.z.toDouble())
            else -> atan2(rel.y.toDouble(), rel.x.toDouble())
        }
        return (rad * 180.0 / PI).toFloat()
    }

    fun normalizeDeltaAngle(deltaDeg: Float): Float {
        var d = deltaDeg
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        return d
    }

    fun snapValue(value: Float, enabled: Boolean, step: Float): Float {
        if (!enabled || step <= 0f) return value
        return round(value / step) * step
    }

    fun snapAngle(degrees: Float, enabled: Boolean, stepDegrees: Float = 15f): Float {
        if (!enabled || stepDegrees <= 0f) return degrees
        return round(degrees / stepDegrees) * stepDegrees
    }

    private fun hypot2(a: Float, b: Float): Float = sqrt(a * a + b * b)

    private fun distanceRayToPoint3D(ray: Ray3, point: Vec3): Float {
        val v = point - ray.origin
        val t = v.dot(ray.direction).coerceAtLeast(0f)
        val closest = ray.pointAt(t)
        return (point - closest).length()
    }

    private fun distanceRayToSegment3D(ray: Ray3, segA: Vec3, segB: Vec3): Float {
        val seg = segB - segA
        val segLen = seg.length()
        if (segLen < 1e-5f) return distanceRayToPoint3D(ray, segA)
        val segDir = seg / segLen
        val tAxis = closestParameterOnAxis3D(ray, segA, segDir).coerceIn(0f, segLen)
        val pOnSeg = segA + segDir * tAxis
        return distanceRayToPoint3D(ray, pOnSeg)
    }

    private fun distanceRayToRing3D(ray: Ray3, center: Vec3, normal: Vec3, radius: Float): Float {
        val hit = intersectRayPlane(ray, center, normal) ?: return Float.MAX_VALUE
        val dist = (hit - center).length()
        return abs(dist - radius)
    }
}
