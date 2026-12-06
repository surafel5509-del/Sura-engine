package com.suraengine.runtime.gdx.game

import com.suraengine.core.audio.AudioEngine
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import com.suraengine.core.vehicle.CarDynamics
import com.suraengine.core.vehicle.CarSpec
import com.suraengine.core.vehicle.CarTelemetry
import com.suraengine.core.vehicle.OpponentField
import com.suraengine.core.vehicle.RaceEvent
import com.suraengine.core.vehicle.RaceHudState
import com.suraengine.core.vehicle.RaceMode
import com.suraengine.core.vehicle.RaceProgress
import com.suraengine.core.vehicle.RaceProgressStore
import com.suraengine.core.vehicle.RaceSession
import com.suraengine.core.vehicle.RaceState
import com.suraengine.core.vehicle.TrackDefinitionReader
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The Apex Drift gameplay runtime: vehicle physics, race logic, rivals, chase camera and HUD.
 *
 * It drives any 3D scene that contains a car object (`GT_Racer`, or anything tagged `Player`) with a
 * `RaceTrack` authored from `StartFinish` / `Checkpoint_N` objects. The car is simulated by
 * [CarDynamics] and its transform is written directly, so the handling is identical on every
 * device and never fights the 3D physics world.
 */
class RaceRuntime {
    var active: Boolean = false
        private set
    var hud: RaceHudState? = null
        private set
    var cameraPosition: Vec3 = Vec3(0f, 6f, 78f)
        private set
    var cameraTarget: Vec3 = Vec3(0f, 1f, 60f)
        private set
    var fieldOfView: Float = 62f
        private set
    var cameraModeLabel: String = "CHASE"
        private set
    var statusLine: String = ""
        private set
    var trackSource: String = ""
        private set

    private var dynamics: CarDynamics = CarDynamics(CarSpec.GT3)
    private var session: RaceSession? = null
    private var field: OpponentField? = null
    private var store: RaceProgressStore? = null
    private var audio: AudioEngine? = null
    private var carObjectId: String? = null
    private var opponentObjectIds: MutableMap<String, String> = LinkedHashMap()
    private var cameraMode = 0
    private var cameraHeading = 0f
    private var cameraInitialised = false
    private var respawnCooldown = 0f
    private var stuckTimer = 0f
    private var savedProgressLaps = -1

    val carTelemetry: CarTelemetry get() = dynamics.telemetry
    val isCountdown: Boolean get() = session?.state == RaceState.COUNTDOWN
    val isFinished: Boolean get() = session?.state == RaceState.FINISHED

    /** Starts a race if the scene has a drivable car. Returns false for ordinary scenes. */
    fun start(scene: Scene, projectRoot: Path?, audioEngine: AudioEngine?): Boolean {
        stop()
        val car = scene.objects.values.firstOrNull {
            scene.isActiveInHierarchy(it.id) && (it.name == "GT_Racer" || it.name == "PlayerCar" || it.tag == "Player")
        } ?: return false
        val reader = TrackDefinitionReader(scene)
        val track = reader.read()
        trackSource = reader.source
        this.audio = audioEngine
        this.store = projectRoot?.let { RaceProgressStore(it) }
        val progress = store?.load() ?: RaceProgress()
        val race = RaceSession(track, RaceMode.CIRCUIT, progress)
        session = race
        field = OpponentField(track).also { it.reset() }
        carObjectId = car.id

        opponentObjectIds.clear()
        for (name in listOf("Opponent_Vex", "Opponent_Nova", "Opponent_Rook")) {
            scene.objects.values.firstOrNull { it.name == name }?.let { opponentObjectIds[name] = it.id }
        }

        val (grid, heading) = race.gridPose()
        val spawn = Vec3(grid.x, car.transform.position.y, grid.z)
        dynamics = CarDynamics(CarSpec.GT3, Vec3(spawn.x, 0f, spawn.z), heading)
        car.transform.position = spawn
        car.transform.rotationEuler = Vec3(0f, Math.toDegrees(heading.toDouble()).toFloat(), 0f)
        cameraHeading = heading
        cameraInitialised = false
        respawnCooldown = 0f
        stuckTimer = 0f
        savedProgressLaps = progress.lapsDriven
        active = true
        statusLine = "Apex Drift • ${race.track.name}"
        return true
    }

    fun stop() {
        active = false
        hud = null
        session = null
        field = null
        carObjectId = null
        opponentObjectIds.clear()
        cameraInitialised = false
        audio = null
        store = null
    }

    /** Advances one fixed simulation step. */
    fun update(dtSeconds: Float, scene: Scene, input: InputSnapshot) {
        val race = session ?: return
        val car = carObjectId?.let { scene.objects[it] }
        if (car == null) {
            // The scene was replaced or the car deleted mid-race: end cleanly instead of HUDs
            // reporting a car that no longer exists.
            stop()
            return
        }
        val dt = dtSeconds.coerceIn(0f, 0.05f)
        if (dt <= 0f) return

        val throttle = kotlin.math.max(input.axisY.coerceAtLeast(0f), if (input.throttleHeld) 1f else 0f)
        val brake = kotlin.math.max((-input.axisY).coerceAtLeast(0f), if (input.brakeHeld) 1f else 0f)
        val steer = when {
            input.steerRightHeld && !input.steerLeftHeld -> 1f
            input.steerLeftHeld && !input.steerRightHeld -> -1f
            else -> input.axisX
        }
        val handbrake = if (input.handbrakeHeld || input.handbrakeKeyHeld) 1f else 0f
        val boost = input.boostHeld || input.boostKeyHeld || input.actionPressed
        val racing = race.state == RaceState.RACING

        val surface = race.track.surfaceAt(dynamics.position)
        // Fixed sub-steps keep the tyre model stable at any frame rate.
        val steps = (dt / (1f / 120f)).toInt().coerceIn(1, 8)
        val subDt = dt / steps
        repeat(steps) {
            dynamics.step(
                dtSeconds = subDt,
                throttle = if (racing) throttle else 0f,
                brake = if (racing) brake else 0f,
                steer = if (racing) steer else 0f,
                handbrake = if (racing) handbrake else 1f,
                boost = racing && boost,
                surface = surface,
            )
        }

        val headingDeg = Math.toDegrees(dynamics.heading.toDouble()).toFloat()
        // Weight transfer on the body: squat under power, dive under braking, roll in corners.
        val longitudinal = (dynamics.telemetry.wheelSpin * 1.4f).coerceIn(0f, 2.2f) - brake * 1.6f
        val pitchDeg = (longitudinal * 0.9f).coerceIn(-3.5f, 2.2f)
        val rollDeg = (-dynamics.telemetry.lateralG * kotlin.math.sign(dynamics.yawRate) * 1.5f).coerceIn(-4f, 4f)
        car.transform.position = Vec3(dynamics.position.x, car.transform.position.y, dynamics.position.z)
        car.transform.rotationEuler = Vec3(pitchDeg, headingDeg, rollDeg)

        // ---- Race logic -------------------------------------------------------
        val events = race.update(dt, dynamics.position, dynamics.forward(), dynamics.speed, dynamics.driftAngleDegrees())
        handleEvents(events, race)
        if (input.respawnPressed) respawn(race)
        if (input.restartPressed) restart(race)
        if (input.modeTogglePressed) {
            race.changeMode(race.mode.next())
            restart(race)
            statusLine = "MODE: ${race.mode.label} (${race.mode.laps} LAPS)"
        }
        if (input.cameraTogglePressed) {
            cameraMode = (cameraMode + 1) % 3
            cameraModeLabel = when (cameraMode) {
                0 -> "CHASE"
                1 -> "FAR"
                else -> "HOOD"
            }
            cameraInitialised = false
        }
        if (input.respawnPressed || input.restartPressed || input.modeTogglePressed || input.cameraTogglePressed) {
            input.consumeActionFlags()
        }

        respawnCooldown = (respawnCooldown - dt).coerceAtLeast(0f)
        if (racing) {
            // Auto-recovery if the player parks it in the grass for a long time.
            if (dynamics.speedKph < 4f && throttle > 0.6f && !race.track.isOnTrack(dynamics.position)) {
                stuckTimer += dt
            } else {
                stuckTimer = 0f
            }
            if (stuckTimer > 4f) {
                respawn(race)
                statusLine = "AUTO-RECOVERY: back to the last checkpoint"
            }
        }

        // ---- Rivals -----------------------------------------------------------
        val opponents = field
        if (opponents != null && race.state != RaceState.COUNTDOWN) {
            opponents.update(dt)
            for ((name, id) in opponentObjectIds) {
                val opponent = opponents.opponents.firstOrNull { it.name.equals(name.removePrefix("Opponent_"), ignoreCase = true) }
                    ?: continue
                val obj: GameObject = scene.objects[id] ?: continue
                val (_, pose, heading) = opponents.samplePose(opponent)
                obj.transform.position = Vec3(pose.x, obj.transform.position.y, pose.z)
                obj.transform.rotationEuler = Vec3(0f, Math.toDegrees(heading.toDouble()).toFloat(), 0f)
            }
            val playerProgress = race.track.progressAt(dynamics.position)
            race.standingsPosition = opponents.playerPosition(race.currentLap, playerProgress)
            race.standingsCarCount = opponents.opponents.size + 1
        }

        // ---- Audio: engine note follows the revs ------------------------------
        val carId = car.id
        audio?.setLoopingPitch(carId, 0.55f + (dynamics.rpm / CarSpec.GT3.redlineRpm) * 1.25f)

        // ---- Chase camera -----------------------------------------------------
        updateCamera(dt)

        // ---- HUD --------------------------------------------------------------
        hud = race.hud(dynamics.telemetry, dynamics.position)
        // Persist career progress whenever a lap is banked.
        if (race.progress.lapsDriven != savedProgressLaps) {
            savedProgressLaps = race.progress.lapsDriven
            store?.save(race.progress)
        }
    }

    private fun handleEvents(events: List<RaceEvent>, race: RaceSession) {
        for (event in events) {
            when {
                event.message == "GO!" -> statusLine = "GO! • ${race.mode.label} • ${race.mode.laps} LAPS"
                event.message.startsWith("NEW BEST LAP") -> statusLine = event.message
                event.message.startsWith("LAP ") -> statusLine = "${event.message} • P${race.standingsPosition}"
                event.message.startsWith("RACE COMPLETE") ->
                    statusLine = "${event.message} • ${RaceSession.formatTime(race.totalTimeMs)}"
                event.message == "WRONG WAY" -> statusLine = "WRONG WAY — TURN AROUND"
                else -> statusLine = event.message
            }
        }
    }

    private fun respawn(race: RaceSession) {
        if (respawnCooldown > 0f) return
        val (pose, heading) = race.respawnPose()
        dynamics.reset(pose, heading)
        cameraHeading = heading
        cameraInitialised = false
        respawnCooldown = 1.2f
        stuckTimer = 0f
    }

    private fun restart(race: RaceSession) {
        race.restart()
        field?.reset()
        val (grid, heading) = race.gridPose()
        dynamics.reset(grid, heading, resetNitro = true)
        cameraHeading = heading
        cameraInitialised = false
        stuckTimer = 0f
        respawnCooldown = 0.4f
        savedProgressLaps = race.progress.lapsDriven
    }

    private fun updateCamera(dt: Float) {
        val speed = dynamics.speed
        // Camera trails the car's heading, but leans toward the direction of travel while drifting.
        val velocityHeading = if (abs(speed) > 3f) {
            Math.atan2(
                (-dynamics.forward().x * speed - dynamics.right().x * dynamics.lateralSpeed).toDouble(),
                (-dynamics.forward().z * speed - dynamics.right().z * dynamics.lateralSpeed).toDouble(),
            ).toFloat()
        } else {
            dynamics.heading
        }
        val targetHeading = dynamics.heading + wrapRadians(velocityHeading - dynamics.heading) * 0.35f
        cameraHeading += wrapRadians(targetHeading - cameraHeading) * (1f - exp(-dt * 5.5f))

        val distance = when (cameraMode) {
            0 -> 8.6f
            1 -> 12.4f
            else -> 2.6f
        }
        val height = when (cameraMode) {
            0 -> 3.4f
            1 -> 5.2f
            else -> 1.35f
        }
        val forwardX = -sin(cameraHeading)
        val forwardZ = -cos(cameraHeading)
        val carPos = dynamics.position
        val desired = Vec3(
            carPos.x - forwardX * distance,
            height + carPos.y,
            carPos.z - forwardZ * distance,
        )
        val lookAhead = 6f + abs(speed) * 0.12f
        val desiredTarget = Vec3(
            carPos.x + forwardX * lookAhead,
            carPos.y + 1.0f + if (cameraMode == 2) 0.2f else 0f,
            carPos.z + forwardZ * lookAhead,
        )
        if (!cameraInitialised) {
            cameraPosition = desired
            cameraTarget = desiredTarget
            cameraInitialised = true
        } else {
            val posBlend = 1f - exp(-dt * 7.5f)
            val targetBlend = 1f - exp(-dt * 11f)
            cameraPosition = Vec3(
                cameraPosition.x + (desired.x - cameraPosition.x) * posBlend,
                cameraPosition.y + (desired.y - cameraPosition.y) * posBlend,
                cameraPosition.z + (desired.z - cameraPosition.z) * posBlend,
            )
            cameraTarget = Vec3(
                cameraTarget.x + (desiredTarget.x - cameraTarget.x) * targetBlend,
                cameraTarget.y + (desiredTarget.y - cameraTarget.y) * targetBlend,
                cameraTarget.z + (desiredTarget.z - cameraTarget.z) * targetBlend,
            )
        }
        // Speed-sensitive FOV: the faster you go, the wider the lens.
        val speedKph = abs(speed) * 3.6f
        val targetFov = 58f + (speedKph / 300f).coerceIn(0f, 1f) * 22f + if (dynamics.boosting) 3f else 0f
        fieldOfView += (targetFov - fieldOfView) * (1f - exp(-dt * 3.5f))
    }

    private fun wrapRadians(angle: Float): Float {
        var a = angle
        val pi = Math.PI.toFloat()
        val twoPi = (Math.PI * 2.0).toFloat()
        while (a > pi) a -= twoPi
        while (a < -pi) a += twoPi
        return a
    }
}
