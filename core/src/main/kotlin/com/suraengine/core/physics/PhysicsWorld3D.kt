package com.suraengine.core.physics

import com.suraengine.core.components.Collider3DComponent
import com.suraengine.core.components.ColliderShape3D
import com.suraengine.core.components.PhysicsBodyType
import com.suraengine.core.components.Rigidbody3DComponent
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class RaycastHit3D(
    val objectId: String,
    val point: Vec3,
    val normal: Vec3,
    val distance: Float,
)

data class CollisionEvent3D(
    val objectAId: String,
    val objectBId: String,
    val normal: Vec3,
    val isTrigger: Boolean,
)

/**
 * Real-time 3D Rigidbody & Collision Physics World for SURA ENGINE v3.0.
 * Pure Kotlin (JVM & Android) with deterministic fixed-timestep integration,
 * Box/Sphere/Capsule/MeshBounds collision resolution, friction/restitution impulses,
 * trigger detection, grounded queries, and 3D raycasting.
 */
class PhysicsWorld3D {
    private val groundedIds = HashSet<String>()
    private val pendingImpulses = HashMap<String, Vec3>()
    private val pendingForces = HashMap<String, Vec3>()
    private val activePairs = HashSet<Long>()
    private val newCollisionEvents = ArrayList<CollisionEvent3D>()
    private var accumulator = 0f

    var bodyCount: Int = 0
        private set

    fun clear() {
        groundedIds.clear()
        pendingImpulses.clear()
        pendingForces.clear()
        activePairs.clear()
        newCollisionEvents.clear()
        accumulator = 0f
        bodyCount = 0
    }

    fun applyImpulse(objectId: String, impulse: Vec3) {
        val prev = pendingImpulses[objectId] ?: Vec3.ZERO
        pendingImpulses[objectId] = prev + impulse
    }

    fun applyForce(objectId: String, force: Vec3) {
        val prev = pendingForces[objectId] ?: Vec3.ZERO
        pendingForces[objectId] = prev + force
    }

    fun setVelocity(scene: Scene, objectId: String, velocity: Vec3) {
        scene.getObject(objectId)?.getComponent(Rigidbody3DComponent::class.java)?.linearVelocity = velocity.copyOf()
    }

    fun getVelocity(scene: Scene, objectId: String): Vec3 =
        scene.getObject(objectId)?.getComponent(Rigidbody3DComponent::class.java)?.linearVelocity?.copyOf() ?: Vec3.ZERO

    fun isGrounded(objectId: String): Boolean = groundedIds.contains(objectId)

    fun drainCollisionEvents(): List<CollisionEvent3D> {
        if (newCollisionEvents.isEmpty()) return emptyList()
        val copy = newCollisionEvents.toList()
        newCollisionEvents.clear()
        return copy
    }

    fun step(scene: Scene, dt: Float) {
        val clampedDt = dt.coerceIn(0f, 0.1f)
        accumulator += clampedDt
        val fixedDt = 1f / 60f
        var subSteps = 0
        while (accumulator >= fixedDt && subSteps < 4) {
            stepFixed(scene, fixedDt)
            accumulator -= fixedDt
            subSteps++
        }
    }

    private data class BodyEntry(
        val obj: GameObject,
        val rb: Rigidbody3DComponent?,
        val col: Collider3DComponent?,
        var minX: Float, var minY: Float, var minZ: Float,
        var maxX: Float, var maxY: Float, var maxZ: Float,
        var centerX: Float, var centerY: Float, var centerZ: Float,
        var sphereRadius: Float,
    ) {
        val isDynamic: Boolean get() = rb != null && rb.enabled && rb.bodyType == PhysicsBodyType.DYNAMIC
        val isTrigger: Boolean get() = col?.isTrigger == true
        val invMass: Float get() = if (isDynamic) 1f / rb!!.mass.coerceAtLeast(0.05f) else 0f
    }

    private fun buildEntry(obj: GameObject, rb: Rigidbody3DComponent?, col: Collider3DComponent?): BodyEntry {
        val pos = obj.transform.position
        val sc = obj.transform.scale
        val off = col?.offset ?: Vec3.ZERO
        val cx = pos.x + off.x * abs(sc.x)
        val cy = pos.y + off.y * abs(sc.y)
        val cz = pos.z + off.z * abs(sc.z)

        val hx: Float
        val hy: Float
        val hz: Float
        val radius: Float
        when (col?.shape ?: ColliderShape3D.BOX) {
            ColliderShape3D.SPHERE -> {
                val maxScale = max(abs(sc.x), max(abs(sc.y), abs(sc.z)))
                radius = (col?.radius ?: 0.5f) * maxScale
                hx = radius; hy = radius; hz = radius
            }
            ColliderShape3D.CAPSULE -> {
                val r = (col?.radius ?: 0.45f) * max(abs(sc.x), abs(sc.z))
                val h = max(r, ((col?.size?.y ?: 1.8f) * abs(sc.y)) * 0.5f)
                radius = r
                hx = r; hy = h; hz = r
            }
            ColliderShape3D.BOX, ColliderShape3D.MESH_BOUNDS -> {
                val sz = col?.size ?: Vec3.ONE
                hx = (sz.x * abs(sc.x) * 0.5f).coerceAtLeast(0.05f)
                hy = (sz.y * abs(sc.y) * 0.5f).coerceAtLeast(0.05f)
                hz = (sz.z * abs(sc.z) * 0.5f).coerceAtLeast(0.05f)
                radius = sqrt(hx * hx + hy * hy + hz * hz)
            }
        }
        return BodyEntry(
            obj = obj, rb = rb, col = col,
            minX = cx - hx, minY = cy - hy, minZ = cz - hz,
            maxX = cx + hx, maxY = cy + hy, maxZ = cz + hz,
            centerX = cx, centerY = cy, centerZ = cz,
            sphereRadius = radius,
        )
    }

    private fun refreshBounds(e: BodyEntry) {
        val hx = (e.maxX - e.minX) * 0.5f
        val hy = (e.maxY - e.minY) * 0.5f
        val hz = (e.maxZ - e.minZ) * 0.5f
        val pos = e.obj.transform.position
        val sc = e.obj.transform.scale
        val off = e.col?.offset ?: Vec3.ZERO
        val cx = pos.x + off.x * abs(sc.x)
        val cy = pos.y + off.y * abs(sc.y)
        val cz = pos.z + off.z * abs(sc.z)
        e.centerX = cx; e.centerY = cy; e.centerZ = cz
        e.minX = cx - hx; e.minY = cy - hy; e.minZ = cz - hz
        e.maxX = cx + hx; e.maxY = cy + hy; e.maxZ = cz + hz
    }

    private fun stepFixed(scene: Scene, dt: Float) {
        val entries = ArrayList<BodyEntry>()
        for (obj in scene.allObjects()) {
            if (!obj.active) continue
            val rb = obj.getComponent(Rigidbody3DComponent::class.java)?.takeIf { it.enabled }
            val col = obj.getComponent(Collider3DComponent::class.java)?.takeIf { it.enabled }
            if (rb != null || col != null) {
                entries.add(buildEntry(obj, rb, col))
            }
        }
        bodyCount = entries.size
        groundedIds.clear()

        // 1. Integrate forces, gravity, drag, and velocities
        val grav = scene.gravity3D
        for (e in entries) {
            val rb = e.rb ?: continue
            if (rb.bodyType == PhysicsBodyType.STATIC) continue
            val invM = 1f / rb.mass.coerceAtLeast(0.05f)

            if (rb.bodyType == PhysicsBodyType.DYNAMIC) {
                if (rb.useGravity) {
                    rb.linearVelocity = Vec3(
                        rb.linearVelocity.x + grav.x * rb.gravityScale * dt,
                        rb.linearVelocity.y + grav.y * rb.gravityScale * dt,
                        rb.linearVelocity.z + grav.z * rb.gravityScale * dt,
                    )
                }
                pendingForces.remove(e.obj.id)?.let { f ->
                    rb.linearVelocity = rb.linearVelocity + f * (invM * dt)
                }
                pendingImpulses.remove(e.obj.id)?.let { imp ->
                    rb.linearVelocity = rb.linearVelocity + imp * invM
                }
                val linDamp = (1f - rb.drag.coerceIn(0f, 8f) * dt).coerceIn(0f, 1f)
                val angDamp = (1f - rb.angularDrag.coerceIn(0f, 8f) * dt).coerceIn(0f, 1f)
                rb.linearVelocity = rb.linearVelocity * linDamp
                rb.angularVelocity = rb.angularVelocity * angDamp
            }

            // Integrate position
            e.obj.transform.position = e.obj.transform.position + rb.linearVelocity * dt

            // Integrate angular rotation respecting freeze flags
            val av = rb.angularVelocity
            if (av.lengthSquared() > 1e-6f) {
                val rot = e.obj.transform.rotationEuler
                e.obj.transform.rotationEuler = Vec3(
                    if (rb.freezeRotationX) rot.x else rot.x + av.x * dt,
                    if (rb.freezeRotationY) rot.y else rot.y + av.y * dt,
                    if (rb.freezeRotationZ) rot.z else rot.z + av.z * dt,
                )
            }
            refreshBounds(e)
        }
        pendingForces.clear()
        pendingImpulses.clear()

        // 2. Pairwise narrowphase collision resolution
        val currentPairs = HashSet<Long>()
        val n = entries.size
        for (i in 0 until n) {
            val a = entries[i]
            for (j in i + 1 until n) {
                val b = entries[j]
                if (!a.isDynamic && !b.isDynamic) continue
                if (a.col == null && b.col == null) continue

                // Broadphase AABB rejection
                if (a.maxX < b.minX || a.minX > b.maxX) continue
                if (a.maxY < b.minY || a.minY > b.maxY) continue
                if (a.maxZ < b.minZ || a.minZ > b.maxZ) continue

                // Narrowphase contact
                val contact = computeContact(a, b) ?: continue
                val pairKey = pairHash(a.obj.id, b.obj.id)
                currentPairs.add(pairKey)
                val isTrigger = a.isTrigger || b.isTrigger
                if (!activePairs.contains(pairKey)) {
                    newCollisionEvents.add(CollisionEvent3D(a.obj.id, b.obj.id, contact.normal, isTrigger))
                }
                if (isTrigger) continue

                resolveContact(a, b, contact.normal, contact.penetration)
            }
        }
        activePairs.clear()
        activePairs.addAll(currentPairs)
    }

    private data class Contact3D(val normal: Vec3, val penetration: Float)

    private fun computeContact(a: BodyEntry, b: BodyEntry): Contact3D? {
        val shapeA = a.col?.shape ?: ColliderShape3D.BOX
        val shapeB = b.col?.shape ?: ColliderShape3D.BOX
        if (shapeA == ColliderShape3D.SPHERE && shapeB == ColliderShape3D.SPHERE) {
            val dx = b.centerX - a.centerX
            val dy = b.centerY - a.centerY
            val dz = b.centerZ - a.centerZ
            val distSq = dx * dx + dy * dy + dz * dz
            val radSum = a.sphereRadius + b.sphereRadius
            if (distSq >= radSum * radSum) return null
            val dist = sqrt(distSq).coerceAtLeast(1e-4f)
            return Contact3D(Vec3(dx / dist, dy / dist, dz / dist), radSum - dist)
        }
        // AABB minimum translation vector (accurate & rock-solid for vehicles, crates, buildings, capsules)
        val overlapX = min(a.maxX, b.maxX) - max(a.minX, b.minX)
        val overlapY = min(a.maxY, b.maxY) - max(a.minY, b.minY)
        val overlapZ = min(a.maxZ, b.maxZ) - max(a.minZ, b.minZ)
        if (overlapX <= 0f || overlapY <= 0f || overlapZ <= 0f) return null

        return when {
            overlapY <= overlapX && overlapY <= overlapZ -> {
                val sign = if (b.centerY >= a.centerY) 1f else -1f
                Contact3D(Vec3(0f, sign, 0f), overlapY)
            }
            overlapX <= overlapZ -> {
                val sign = if (b.centerX >= a.centerX) 1f else -1f
                Contact3D(Vec3(sign, 0f, 0f), overlapX)
            }
            else -> {
                val sign = if (b.centerZ >= a.centerZ) 1f else -1f
                Contact3D(Vec3(0f, 0f, sign), overlapZ)
            }
        }
    }

    private fun resolveContact(a: BodyEntry, b: BodyEntry, normal: Vec3, penetration: Float) {
        val invA = a.invMass
        val invB = b.invMass
        val invSum = invA + invB
        if (invSum <= 0f) return

        // Positional correction (Baumgarte-style slop prevents jitter)
        val correction = max(penetration - 0.002f, 0f) / invSum * 0.85f
        if (a.isDynamic) {
            a.obj.transform.position = a.obj.transform.position - normal * (correction * invA)
            refreshBounds(a)
        }
        if (b.isDynamic) {
            b.obj.transform.position = b.obj.transform.position + normal * (correction * invB)
            refreshBounds(b)
        }

        // Grounded detection
        if (normal.y < -0.55f && a.isDynamic) groundedIds.add(a.obj.id)
        if (normal.y > 0.55f && b.isDynamic) groundedIds.add(b.obj.id)

        val velA = a.rb?.linearVelocity ?: Vec3.ZERO
        val velB = b.rb?.linearVelocity ?: Vec3.ZERO
        val relVel = velB - velA
        val velAlongNormal = relVel.dot(normal)
        if (velAlongNormal > 0f) return // separating

        val restitution = min(
            a.rb?.bounciness ?: a.col?.restitution ?: 0.1f,
            b.rb?.bounciness ?: b.col?.restitution ?: 0.1f,
        ).coerceIn(0f, 0.95f)
        val j = -(1f + restitution) * velAlongNormal / invSum
        val impulse = normal * j

        if (a.isDynamic) a.rb!!.linearVelocity = a.rb.linearVelocity - impulse * invA
        if (b.isDynamic) b.rb!!.linearVelocity = b.rb.linearVelocity + impulse * invB

        // Coulomb tangential friction
        val newRel = (b.rb?.linearVelocity ?: Vec3.ZERO) - (a.rb?.linearVelocity ?: Vec3.ZERO)
        val tangentRaw = newRel - normal * newRel.dot(normal)
        val tangentLen = tangentRaw.length()
        if (tangentLen > 1e-4f) {
            val tangent = tangentRaw / tangentLen
            val mu = sqrt(
                (a.rb?.friction ?: a.col?.friction ?: 0.45f) *
                    (b.rb?.friction ?: b.col?.friction ?: 0.45f),
            ).coerceIn(0f, 1.5f)
            val jt = (-newRel.dot(tangent) / invSum).coerceIn(-j * mu, j * mu)
            val fricImpulse = tangent * jt
            if (a.isDynamic) a.rb!!.linearVelocity = a.rb.linearVelocity - fricImpulse * invA
            if (b.isDynamic) b.rb!!.linearVelocity = b.rb.linearVelocity + fricImpulse * invB
        }
    }

    /**
     * Casts a 3D ray against all enabled Collider3D components in [scene].
     */
    fun raycast(scene: Scene, origin: Vec3, direction: Vec3, maxDistance: Float = 200f): RaycastHit3D? {
        val dir = direction.normalized()
        if (dir.lengthSquared() < 1e-6f) return null
        var bestHit: RaycastHit3D? = null
        var bestDist = maxDistance

        for (obj in scene.allObjects()) {
            if (!obj.active) continue
            val col = obj.getComponent(Collider3DComponent::class.java)?.takeIf { it.enabled } ?: continue
            val entry = buildEntry(obj, null, col)
            val hit = intersectRayAabb(origin, dir, entry, bestDist) ?: continue
            if (hit.distance < bestDist) {
                bestDist = hit.distance
                bestHit = hit
            }
        }
        return bestHit
    }

    private fun intersectRayAabb(origin: Vec3, dir: Vec3, e: BodyEntry, maxDist: Float): RaycastHit3D? {
        var tMin = 0f
        var tMax = maxDist
        var hitNormal = Vec3.UP

        fun slab(o: Float, d: Float, mn: Float, mx: Float, nx: Float, ny: Float, nz: Float): Boolean {
            if (abs(d) < 1e-6f) {
                return o in mn..mx
            }
            var t1 = (mn - o) / d
            var t2 = (mx - o) / d
            var sign = -1f
            if (t1 > t2) {
                val tmp = t1; t1 = t2; t2 = tmp
                sign = 1f
            }
            if (t1 > tMin) {
                tMin = t1
                hitNormal = Vec3(nx * sign, ny * sign, nz * sign)
            }
            if (t2 < tMax) tMax = t2
            return tMin <= tMax
        }

        if (!slab(origin.x, dir.x, e.minX, e.maxX, 1f, 0f, 0f)) return null
        if (!slab(origin.y, dir.y, e.minY, e.maxY, 0f, 1f, 0f)) return null
        if (!slab(origin.z, dir.z, e.minZ, e.maxZ, 0f, 0f, 1f)) return null
        if (tMin < 0f || tMin > maxDist) return null
        return RaycastHit3D(
            objectId = e.obj.id,
            point = origin + dir * tMin,
            normal = hitNormal,
            distance = tMin,
        )
    }

    private fun pairHash(a: String, b: String): Long {
        val h1 = a.hashCode().toLong()
        val h2 = b.hashCode().toLong()
        val lo = min(h1, h2)
        val hi = max(h1, h2)
        return (hi shl 32) xor (lo and 0xFFFFFFFFL)
    }
}
