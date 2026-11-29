package com.suraengine.editor.viewport

import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import kotlin.math.abs
import kotlin.math.round

enum class ToolMode {
    SELECT,
    MOVE,
    ROTATE,
    SCALE,
    TILE_PAINT,
    TILE_ERASE,
}

enum class GizmoAxis {
    NONE,
    X,
    Y,
    Z,
    CENTER,
    ROTATE_RING,
}

data class Camera2DViewportState(
    var centerX: Float = 0f,
    var centerY: Float = 0f,
    var zoom: Float = 1f, // higher zoom = zoomed out (libGDX OrthographicCamera.zoom convention)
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
            .sortedByDescending { it.getComponent<SpriteRendererComponent>()?.sortingOrder ?: 0 }

        for (obj in candidates) {
            val wt = scene.getWorldTransform(obj.id)
            val sprite = obj.getComponent<SpriteRendererComponent>()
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
     */
    fun pickGizmo2D(
        tool: ToolMode,
        worldX: Float,
        worldY: Float,
        anchorX: Float,
        anchorY: Float,
        handleLength: Float,
        hitRadius: Float,
    ): GizmoAxis {
        val dx = worldX - anchorX
        val dy = worldY - anchorY
        return when (tool) {
            ToolMode.SELECT -> GizmoAxis.NONE
            ToolMode.MOVE, ToolMode.SCALE -> {
                val distCenter = Vec2(dx, dy).length()
                if (distCenter <= hitRadius * 0.65f) return GizmoAxis.CENTER
                if (dx in 0f..(handleLength + hitRadius) && abs(dy) <= hitRadius) return GizmoAxis.X
                if (dy in 0f..(handleLength + hitRadius) && abs(dx) <= hitRadius) return GizmoAxis.Y
                GizmoAxis.NONE
            }
            ToolMode.ROTATE -> {
                val dist = Vec2(dx, dy).length()
                if (abs(dist - handleLength) <= hitRadius) GizmoAxis.ROTATE_RING else GizmoAxis.NONE
            }
            ToolMode.TILE_PAINT, ToolMode.TILE_ERASE -> GizmoAxis.NONE
        }
    }

    fun snapValue(value: Float, enabled: Boolean, step: Float): Float {
        if (!enabled || step <= 0f) return value
        return round(value / step) * step
    }
}
