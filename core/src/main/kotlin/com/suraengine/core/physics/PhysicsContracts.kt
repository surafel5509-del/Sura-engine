package com.suraengine.core.physics

import com.suraengine.core.components.Collider2DComponent
import com.suraengine.core.components.Collider3DComponent
import com.suraengine.core.components.ColliderShape2D
import com.suraengine.core.components.ColliderShape3D
import com.suraengine.core.components.PhysicsBodyType
import com.suraengine.core.components.Rigidbody2DComponent
import com.suraengine.core.math.Bounds3
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import kotlin.math.abs

data class PhysicsContact2D(
    val objectAId: String,
    val objectBId: String,
    val normal: Vec2,
    val isSensor: Boolean,
)

data class RaycastHit2D(
    val objectId: String,
    val point: Vec2,
    val normal: Vec2,
    val fraction: Float,
)

/**
 * Backend-agnostic 2D physics world contract.
 * Implemented by Box2DPhysicsWorld in :runtime-gdx and HeadlessPhysics2DSimulator in :core.
 */
interface PhysicsWorld2D {
    fun rebuildFromScene(scene: Scene)
    fun step(scene: Scene, deltaSeconds: Float)
    fun setLinearVelocity(objectId: String, vx: Float, vy: Float)
    fun applyLinearImpulse(objectId: String, ix: Float, iy: Float)
    fun getContacts(): List<PhysicsContact2D>
    fun raycast(from: Vec2, to: Vec2): RaycastHit2D?
    fun getBodyCount(): Int
    fun dispose()
}

/**
 * Deterministic lightweight 2D physics simulator used for headless unit testing and fallback
 * when native Box2D JNI binaries are unavailable.
 */
class HeadlessPhysics2DSimulator : PhysicsWorld2D {
    private val contacts = mutableListOf<PhysicsContact2D>()
    private val pendingVelocities = LinkedHashMap<String, Vec2>()
    private val pendingImpulses = LinkedHashMap<String, Vec2>()
    private var bodyCount: Int = 0

    override fun rebuildFromScene(scene: Scene) {
        contacts.clear()
        pendingVelocities.clear()
        pendingImpulses.clear()
        bodyCount = scene.objects.values.count {
            scene.isActiveInHierarchy(it.id) && it.getComponent<Rigidbody2DComponent>()?.enabled == true
        }
    }

    override fun step(scene: Scene, deltaSeconds: Float) {
        contacts.clear()
        val bodies = scene.objects.values.filter {
            scene.isActiveInHierarchy(it.id) && it.getComponent<Rigidbody2DComponent>()?.enabled == true
        }
        bodyCount = bodies.size

        // 1. Integrate forces & velocities
        for (go in bodies) {
            val rb = go.getComponent<Rigidbody2DComponent>() ?: continue
            pendingVelocities.remove(go.id)?.let { rb.linearVelocity = it }
            pendingImpulses.remove(go.id)?.let { imp ->
                val invMass = if (rb.mass > 1e-4f) 1f / rb.mass else 1f
                rb.linearVelocity = rb.linearVelocity + imp * invMass
            }
            if (rb.bodyType == PhysicsBodyType.STATIC) continue
            if (rb.bodyType == PhysicsBodyType.DYNAMIC) {
                rb.linearVelocity.x += scene.gravity2D.x * rb.gravityScale * deltaSeconds
                rb.linearVelocity.y += scene.gravity2D.y * rb.gravityScale * deltaSeconds
            }
            val damping = (1f - rb.linearDamping * deltaSeconds).coerceIn(0f, 1f)
            rb.linearVelocity.x *= damping
            rb.linearVelocity.y *= damping

            go.transform.position.x += rb.linearVelocity.x * deltaSeconds
            go.transform.position.y += rb.linearVelocity.y * deltaSeconds
            if (!rb.fixedRotation) {
                go.transform.rotationEuler.z += rb.angularVelocity * deltaSeconds
            }
        }

        // 2. Pairwise AABB / Circle collision detection & positional separation
        for (i in bodies.indices) {
            for (j in i + 1 until bodies.size) {
                val a = bodies[i]
                val b = bodies[j]
                val rbA = a.getComponent<Rigidbody2DComponent>() ?: continue
                val rbB = b.getComponent<Rigidbody2DComponent>() ?: continue
                if (rbA.bodyType == PhysicsBodyType.STATIC && rbB.bodyType == PhysicsBodyType.STATIC) continue
                val colA = a.getComponent<Collider2DComponent>()?.takeIf { it.enabled } ?: continue
                val colB = b.getComponent<Collider2DComponent>()?.takeIf { it.enabled } ?: continue

                val hitNormal = testOverlap2D(a, colA, b, colB) ?: continue
                val sensor = colA.isSensor || colB.isSensor
                contacts.add(PhysicsContact2D(a.id, b.id, hitNormal, sensor))
                if (!sensor) {
                    resolveSimpleContact(a, rbA, colA, b, rbB, colB, hitNormal)
                }
            }
        }
    }

    private fun halfExtents(go: GameObject, col: Collider2DComponent): Vec2 {
        val sx = abs(go.transform.scale.x)
        val sy = abs(go.transform.scale.y)
        return when (col.shape) {
            ColliderShape2D.CIRCLE -> Vec2(col.radius * sx, col.radius * sy)
            ColliderShape2D.BOX, ColliderShape2D.POLYGON -> Vec2(col.size.x * 0.5f * sx, col.size.y * 0.5f * sy)
        }
    }

    private fun testOverlap2D(a: GameObject, colA: Collider2DComponent, b: GameObject, colB: Collider2DComponent): Vec2? {
        val ca = Vec2(a.transform.position.x + colA.offset.x, a.transform.position.y + colA.offset.y)
        val cb = Vec2(b.transform.position.x + colB.offset.x, b.transform.position.y + colB.offset.y)
        val ha = halfExtents(a, colA)
        val hb = halfExtents(b, colB)
        val dx = cb.x - ca.x
        val dy = cb.y - ca.y
        val ox = (ha.x + hb.x) - abs(dx)
        val oy = (ha.y + hb.y) - abs(dy)
        if (ox <= 0f || oy <= 0f) return null
        return if (ox < oy) {
            Vec2(if (dx >= 0f) 1f else -1f, 0f)
        } else {
            Vec2(0f, if (dy >= 0f) 1f else -1f)
        }
    }

    private fun resolveSimpleContact(
        a: GameObject,
        rbA: Rigidbody2DComponent,
        colA: Collider2DComponent,
        b: GameObject,
        rbB: Rigidbody2DComponent,
        colB: Collider2DComponent,
        normal: Vec2,
    ) {
        val ca = Vec2(a.transform.position.x + colA.offset.x, a.transform.position.y + colA.offset.y)
        val cb = Vec2(b.transform.position.x + colB.offset.x, b.transform.position.y + colB.offset.y)
        val ha = halfExtents(a, colA)
        val hb = halfExtents(b, colB)
        val pen = if (abs(normal.x) > 0.5f) {
            (ha.x + hb.x) - abs(cb.x - ca.x)
        } else {
            (ha.y + hb.y) - abs(cb.y - ca.y)
        }
        val moveA = rbA.bodyType == PhysicsBodyType.DYNAMIC
        val moveB = rbB.bodyType == PhysicsBodyType.DYNAMIC
        when {
            moveA && moveB -> {
                a.transform.position.x -= normal.x * pen * 0.5f
                a.transform.position.y -= normal.y * pen * 0.5f
                b.transform.position.x += normal.x * pen * 0.5f
                b.transform.position.y += normal.y * pen * 0.5f
            }
            moveA -> {
                a.transform.position.x -= normal.x * pen
                a.transform.position.y -= normal.y * pen
                if (normal.y < -0.5f && rbA.linearVelocity.y < 0f) rbA.linearVelocity.y = 0f
                if (normal.y > 0.5f && rbA.linearVelocity.y > 0f) rbA.linearVelocity.y = 0f
            }
            moveB -> {
                b.transform.position.x += normal.x * pen
                b.transform.position.y += normal.y * pen
                if (normal.y > 0.5f && rbB.linearVelocity.y < 0f) rbB.linearVelocity.y = 0f
                if (normal.y < -0.5f && rbB.linearVelocity.y > 0f) rbB.linearVelocity.y = 0f
            }
        }
    }

    override fun setLinearVelocity(objectId: String, vx: Float, vy: Float) {
        pendingVelocities[objectId] = Vec2(vx, vy)
    }

    override fun applyLinearImpulse(objectId: String, ix: Float, iy: Float) {
        val prev = pendingImpulses[objectId] ?: Vec2.ZERO
        pendingImpulses[objectId] = Vec2(prev.x + ix, prev.y + iy)
    }

    override fun getContacts(): List<PhysicsContact2D> = contacts.toList()

    override fun raycast(from: Vec2, to: Vec2): RaycastHit2D? = null

    override fun getBodyCount(): Int = bodyCount

    override fun dispose() {
        contacts.clear()
        pendingVelocities.clear()
        pendingImpulses.clear()
    }
}

data class Collision3DHit(
    val objectAId: String,
    val objectBId: String,
    val isTrigger: Boolean,
)

data class RaycastHit3D(
    val objectId: String,
    val distance: Float,
    val point: Vec3,
    val normal: Vec3 = Vec3.UP,
)

/**
 * Verified 3D AABB/Sphere collision detection and raycasting system.
 * Note: Full 3D rigidbody dynamics require the optional libGDX gdx-bullet extension.
 */
object Collision3DSystem {
    fun computeWorldBounds(scene: Scene, obj: GameObject): Bounds3 {
        val wt = scene.getWorldTransform(obj.id)
        val col = obj.getComponent<Collider3DComponent>()
        return if (col != null && col.enabled) {
            val center = wt.position + col.offset
            when (col.shape) {
                ColliderShape3D.BOX -> Bounds3.fromCenterSize(
                    center = center,
                    size = Vec3(col.size.x * wt.scale.x, col.size.y * wt.scale.y, col.size.z * wt.scale.z),
                )
                ColliderShape3D.SPHERE -> {
                    val maxS = maxOf(abs(wt.scale.x), abs(wt.scale.y), abs(wt.scale.z))
                    val d = col.radius * 2f * maxS
                    Bounds3.fromCenterSize(center = center, size = Vec3(d, d, d))
                }
                ColliderShape3D.CAPSULE -> Bounds3.fromCenterSize(
                    center = center,
                    size = Vec3(
                        col.radius * 2f * abs(wt.scale.x),
                        col.size.y * abs(wt.scale.y),
                        col.radius * 2f * abs(wt.scale.z),
                    ),
                )
                ColliderShape3D.MESH_BOUNDS -> Bounds3.fromCenterSize(
                    center = center,
                    size = Vec3(col.size.x * wt.scale.x, col.size.y * wt.scale.y, col.size.z * wt.scale.z),
                )
            }
        } else {
            Bounds3.fromCenterSize(center = wt.position, size = wt.scale)
        }
    }

    fun detectCollisions(scene: Scene): List<Collision3DHit> {
        val colliders = scene.objects.values.filter {
            scene.isActiveInHierarchy(it.id) && it.getComponent<Collider3DComponent>()?.enabled == true
        }
        val hits = mutableListOf<Collision3DHit>()
        for (i in colliders.indices) {
            for (j in i + 1 until colliders.size) {
                val a = colliders[i]
                val b = colliders[j]
                val colA = a.getComponent<Collider3DComponent>() ?: continue
                val colB = b.getComponent<Collider3DComponent>() ?: continue
                val wtA = scene.getWorldTransform(a.id)
                val wtB = scene.getWorldTransform(b.id)
                val overlaps = if (colA.shape == ColliderShape3D.SPHERE && colB.shape == ColliderShape3D.SPHERE) {
                    val rA = colA.radius * maxOf(abs(wtA.scale.x), abs(wtA.scale.y), abs(wtA.scale.z))
                    val rB = colB.radius * maxOf(abs(wtB.scale.x), abs(wtB.scale.y), abs(wtB.scale.z))
                    (wtA.position + colA.offset).distanceTo(wtB.position + colB.offset) <= (rA + rB)
                } else {
                    computeWorldBounds(scene, a).intersects(computeWorldBounds(scene, b))
                }
                if (overlaps) {
                    hits.add(Collision3DHit(a.id, b.id, colA.isTrigger || colB.isTrigger))
                }
            }
        }
        return hits
    }

    fun raycast(scene: Scene, ray: Ray3): RaycastHit3D? {
        var nearest: RaycastHit3D? = null
        for (obj in scene.objects.values) {
            if (!scene.isActiveInHierarchy(obj.id)) continue
            val col = obj.getComponent<Collider3DComponent>()
            val wt = scene.getWorldTransform(obj.id)
            val dist = if (col != null && col.enabled && col.shape == ColliderShape3D.SPHERE) {
                val r = col.radius * maxOf(abs(wt.scale.x), abs(wt.scale.y), abs(wt.scale.z))
                MathUtil.intersectRaySphere(ray, wt.position + col.offset, r)
            } else {
                MathUtil.intersectRayBounds(ray, computeWorldBounds(scene, obj))
            }
            if (dist != null && (nearest == null || dist < nearest.distance)) {
                nearest = RaycastHit3D(obj.id, dist, ray.pointAt(dist))
            }
        }
        return nearest
    }
}
