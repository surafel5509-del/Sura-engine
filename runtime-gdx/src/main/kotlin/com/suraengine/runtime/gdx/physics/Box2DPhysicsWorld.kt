package com.suraengine.runtime.gdx.physics

import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.physics.box2d.*
import com.suraengine.core.components.Collider2DComponent
import com.suraengine.core.components.ColliderShape2D
import com.suraengine.core.components.PhysicsBodyType
import com.suraengine.core.components.Rigidbody2DComponent
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Vec2
import com.suraengine.core.physics.PhysicsContact2D
import com.suraengine.core.physics.PhysicsWorld2D
import com.suraengine.core.physics.RaycastHit2D
import com.suraengine.core.scene.Scene
import kotlin.math.abs

/**
 * Real libGDX Box2D 2D physics backend.
 * Bridges SURA Scene GameObjects (Rigidbody2DComponent + Collider2DComponent) with native Box2D World.
 */
class Box2DPhysicsWorld : PhysicsWorld2D {
    private var world: World? = null
    private var debugRenderer: Box2DDebugRenderer? = null
    private val bodiesByObjectId = LinkedHashMap<String, Body>()
    private val contacts = mutableListOf<PhysicsContact2D>()

    init {
        Box2D.init()
    }

    override fun rebuildFromScene(scene: Scene) {
        disposeWorldOnly()
        contacts.clear()
        val w = World(Vector2(scene.gravity2D.x, scene.gravity2D.y), true)
        w.setContactListener(object : ContactListener {
            override fun beginContact(contact: Contact) {
                val idA = contact.fixtureA?.body?.userData as? String ?: return
                val idB = contact.fixtureB?.body?.userData as? String ?: return
                val normal = contact.worldManifold?.normal ?: Vector2.Zero
                contacts.add(
                    PhysicsContact2D(
                        objectAId = idA,
                        objectBId = idB,
                        normal = Vec2(normal.x, normal.y),
                        isSensor = contact.fixtureA.isSensor || contact.fixtureB.isSensor,
                    ),
                )
            }

            override fun endContact(contact: Contact) = Unit
            override fun preSolve(contact: Contact, oldManifold: Manifold) = Unit
            override fun postSolve(contact: Contact, impulse: ContactImpulse) = Unit
        })
        world = w

        for (obj in scene.objects.values) {
            if (!scene.isActiveInHierarchy(obj.id)) continue
            val rb = obj.getComponent<Rigidbody2DComponent>()?.takeIf { it.enabled } ?: continue
            val wt = scene.getWorldTransform(obj.id)

            val bodyDef = BodyDef().apply {
                type = when (rb.bodyType) {
                    PhysicsBodyType.DYNAMIC -> BodyDef.BodyType.DynamicBody
                    PhysicsBodyType.KINEMATIC -> BodyDef.BodyType.KinematicBody
                    PhysicsBodyType.STATIC -> BodyDef.BodyType.StaticBody
                }
                position.set(wt.position.x, wt.position.y)
                angle = wt.rotationEuler.z * MathUtil.DEG_TO_RAD
                linearDamping = rb.linearDamping
                angularDamping = rb.angularDamping
                fixedRotation = rb.fixedRotation
                bullet = rb.bullet
                gravityScale = rb.gravityScale
            }
            val body = w.createBody(bodyDef)
            body.userData = obj.id
            body.setLinearVelocity(rb.linearVelocity.x, rb.linearVelocity.y)
            body.angularVelocity = rb.angularVelocity * MathUtil.DEG_TO_RAD

            val colliders = obj.getComponentsOfType<Collider2DComponent>().filter { it.enabled }
            if (colliders.isEmpty()) {
                val fallbackShape = PolygonShape()
                fallbackShape.setAsBox(
                    (0.5f * abs(wt.scale.x)).coerceAtLeast(0.05f),
                    (0.5f * abs(wt.scale.y)).coerceAtLeast(0.05f),
                )
                val fd = FixtureDef().apply {
                    shape = fallbackShape
                    density = 1f
                    friction = 0.4f
                    restitution = 0.1f
                }
                body.createFixture(fd)
                fallbackShape.dispose()
            } else {
                for (col in colliders) {
                    val shape = buildShape(col, wt.scale.x, wt.scale.y)
                    val fd = FixtureDef().apply {
                        this.shape = shape
                        density = col.density.coerceAtLeast(0.001f)
                        friction = col.friction.coerceIn(0f, 1f)
                        restitution = col.restitution.coerceIn(0f, 1f)
                        isSensor = col.isSensor
                    }
                    body.createFixture(fd)
                    shape.dispose()
                }
            }

            bodiesByObjectId[obj.id] = body
        }
    }

    private fun buildShape(col: Collider2DComponent, scaleX: Float, scaleY: Float): Shape {
        val sx = abs(scaleX).coerceAtLeast(0.05f)
        val sy = abs(scaleY).coerceAtLeast(0.05f)
        return when (col.shape) {
            ColliderShape2D.CIRCLE -> CircleShape().apply {
                radius = (col.radius * maxOf(sx, sy)).coerceAtLeast(0.05f)
                position = Vector2(col.offset.x * sx, col.offset.y * sy)
            }
            ColliderShape2D.POLYGON -> PolygonShape().apply {
                val count = col.polygonVertices.size.coerceIn(3, 8)
                val verts = FloatArray(count * 2)
                for (i in 0 until count) {
                    val v = col.polygonVertices[i]
                    verts[i * 2] = (v.x + col.offset.x) * sx
                    verts[i * 2 + 1] = (v.y + col.offset.y) * sy
                }
                set(verts)
            }
            ColliderShape2D.BOX -> PolygonShape().apply {
                val hx = (col.size.x * 0.5f * sx).coerceAtLeast(0.05f)
                val hy = (col.size.y * 0.5f * sy).coerceAtLeast(0.05f)
                setAsBox(hx, hy, Vector2(col.offset.x * sx, col.offset.y * sy), 0f)
            }
        }
    }

    override fun step(scene: Scene, deltaSeconds: Float) {
        val w = world ?: return
        contacts.clear()
        w.gravity = Vector2(scene.gravity2D.x, scene.gravity2D.y)
        w.step(deltaSeconds, 6, 2)

        // Sync Box2D body transforms back to SURA Scene GameObjects
        for ((objId, body) in bodiesByObjectId) {
            val go = scene.getObject(objId) ?: continue
            val rb = go.getComponent<Rigidbody2DComponent>() ?: continue
            if (rb.bodyType == PhysicsBodyType.STATIC) continue
            go.transform.position.x = body.position.x
            go.transform.position.y = body.position.y
            go.transform.rotationEuler.z = body.angle * MathUtil.RAD_TO_DEG
            rb.linearVelocity.x = body.linearVelocity.x
            rb.linearVelocity.y = body.linearVelocity.y
            rb.angularVelocity = body.angularVelocity * MathUtil.RAD_TO_DEG
        }
    }

    fun renderDebug(projectionMatrix: Matrix4) {
        val w = world ?: return
        val dr = debugRenderer ?: Box2DDebugRenderer().also { debugRenderer = it }
        dr.render(w, projectionMatrix)
    }

    override fun setLinearVelocity(objectId: String, vx: Float, vy: Float) {
        bodiesByObjectId[objectId]?.setLinearVelocity(vx, vy)
    }

    override fun applyLinearImpulse(objectId: String, ix: Float, iy: Float) {
        val body = bodiesByObjectId[objectId] ?: return
        body.applyLinearImpulse(ix, iy, body.worldCenter.x, body.worldCenter.y, true)
    }

    override fun getContacts(): List<PhysicsContact2D> = contacts.toList()

    override fun raycast(from: Vec2, to: Vec2): RaycastHit2D? {
        val w = world ?: return null
        var closest: RaycastHit2D? = null
        w.rayCast(
            { fixture, point, normal, fraction ->
                val objId = fixture.body.userData as? String ?: return@rayCast -1f
                if (closest == null || fraction < closest!!.fraction) {
                    closest = RaycastHit2D(
                        objectId = objId,
                        point = Vec2(point.x, point.y),
                        normal = Vec2(normal.x, normal.y),
                        fraction = fraction,
                    )
                }
                fraction
            },
            Vector2(from.x, from.y),
            Vector2(to.x, to.y),
        )
        return closest
    }

    override fun getBodyCount(): Int = bodiesByObjectId.size

    private fun disposeWorldOnly() {
        bodiesByObjectId.clear()
        world?.dispose()
        world = null
    }

    override fun dispose() {
        disposeWorldOnly()
        debugRenderer?.dispose()
        debugRenderer = null
    }
}
