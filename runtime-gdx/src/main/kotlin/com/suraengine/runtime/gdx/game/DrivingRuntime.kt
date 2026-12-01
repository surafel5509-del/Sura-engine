package com.suraengine.runtime.gdx.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.suraengine.core.game.driving.DrivingSession
import com.suraengine.core.game.driving.DrivingWorld
import com.suraengine.core.game.driving.GarageSystem
import com.suraengine.core.game.driving.SurfaceType
import com.suraengine.core.game.driving.VehicleInput
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bridges the pure-Kotlin driving simulation ([DrivingSession]) with the libGDX runtime: input, the
 * player car transform, the chase camera and the HUD string.
 *
 * A session starts in PLAY mode whenever the scene contains an object named `PlayerCar` — exactly
 * what the **Crimson Dune — Open World Driving** template creates. Every other project is unaffected.
 */
class DrivingRuntime {

    var session: DrivingSession? = null
        private set
    private var carObjectId: String? = null
    private var cameraPos = Vec3(0f, 6f, 14f)
    private var cameraTarget = Vec3(0f, 1f, 0f)

    val isActive: Boolean get() = session != null

    /** Returns true when a driving session was just started. */
    fun startIfPresent(scene: Scene): Boolean {
        stop()
        val car = scene.objects.values.firstOrNull { it.name.equals("PlayerCar", ignoreCase = true) } ?: return false
        carObjectId = car.id
        val spawn = Vec3(car.transform.position.x, car.transform.position.y, car.transform.position.z)
        val world = DrivingWorld(spawnPoint = spawn, lanes = DrivingWorld.defaultLanes())
        session = DrivingSession(garage = GarageSystem(), world = world)
        cameraPos = Vec3(spawn.x, spawn.y + 3.6f, spawn.z + 9f)
        cameraTarget = Vec3(spawn.x, spawn.y + 1.2f, spawn.z - 4f)
        return true
    }

    fun stop() {
        session = null
        carObjectId = null
    }

    /** Fixed-step update: reads input, advances the car, writes the transform back to the scene. */
    fun step(dt: Float, input: InputSnapshot, scene: Scene): Boolean {
        val active = session ?: return false
        val car = carObjectId?.let { scene.getObject(it) } ?: return false

        active.step(dt, readInput(input), surfaceAt(active.simulator.state.position))

        val state = active.simulator.state
        car.transform.position.x = state.position.x
        car.transform.position.y = state.position.y
        car.transform.position.z = state.position.z
        car.transform.rotationEuler.y = Math.toDegrees(state.headingRad.toDouble()).toFloat()

        // Chase camera: behind and above the car, looking slightly ahead of it.
        val behind = Vec3(-sin(state.headingRad), 0f, -cos(state.headingRad))
        val targetCam = Vec3(
            state.position.x - behind.x * 8.5f,
            state.position.y + 3.6f,
            state.position.z - behind.z * 8.5f,
        )
        cameraPos = lerp(cameraPos, targetCam, (1f - exp(-6f * dt)).coerceIn(0f, 1f))
        val lookAt = Vec3(
            state.position.x + behind.x * 6f,
            state.position.y + 1.2f,
            state.position.z + behind.z * 6f,
        )
        cameraTarget = lerp(cameraTarget, lookAt, (1f - exp(-9f * dt)).coerceIn(0f, 1f))
        return true
    }

    /** HUD text consumed by `Scene2DHudOverlay` (multi-line, already formatted). */
    fun hud(): String? = session?.hudText()

    fun cameraPosition(): Vec3 = cameraPos

    fun cameraLookAt(): Vec3 = cameraTarget

    /** Surface lookup for the generated world: roads first, then desert / grass / beach biomes. */
    fun surfaceAt(position: Vec3): SurfaceType {
        val distFromCenter = sqrt(position.x * position.x + position.z * position.z)
        val onRing = kotlin.math.abs(distFromCenter - 240f) < 9f
        val onHighway = kotlin.math.abs(position.z + 95f) < 8f
        val inCity = kotlin.math.abs(position.x) < 80f && position.z > -10f && position.z < 260f
        return when {
            onRing || onHighway || inCity -> SurfaceType.ASPHALT
            position.x > 320f && position.z > 180f -> SurfaceType.SAND
            position.x > 120f && position.z < 260f -> SurfaceType.SAND
            distFromCenter < 300f -> SurfaceType.GRAVEL
            else -> SurfaceType.GRASS
        }
    }

    private fun readInput(input: InputSnapshot): VehicleInput {
        var throttle = 0f
        var brake = 0f
        var steer = input.axisX
        var handbrake = false

        if (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)) throttle = 1f
        if (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)) brake = 1f
        if (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)) steer -= 1f
        if (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)) steer += 1f
        if (Gdx.input.isKeyPressed(Input.Keys.SPACE)) handbrake = true

        // Virtual HUD controls take over when the player is using touch.
        if (input.axisY > 0.15f) throttle = input.axisY.coerceIn(0f, 1f)
        if (input.axisY < -0.15f) brake = (-input.axisY).coerceIn(0f, 1f)

        return VehicleInput(
            throttle = throttle.coerceIn(0f, 1f),
            brake = brake.coerceIn(0f, 1f),
            steer = steer.coerceIn(-1f, 1f),
            handbrake = handbrake || input.actionPressed,
            shiftUp = Gdx.input.isKeyJustPressed(Input.Keys.E),
            shiftDown = Gdx.input.isKeyJustPressed(Input.Keys.Q),
        )
    }

    private fun lerp(from: Vec3, to: Vec3, t: Float): Vec3 = Vec3(
        from.x + (to.x - from.x) * t,
        from.y + (to.y - from.y) * t,
        from.z + (to.z - from.z) * t,
    )
}
