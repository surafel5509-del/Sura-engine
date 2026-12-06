package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * Telemetry the HUD, camera and audio consume every frame.
 */
data class CarTelemetry(
    val speedKph: Float = 0f,
    val rpm: Float = 0f,
    /** -1 = reverse, 0 = neutral, 1..6 = forward gears. */
    val gear: Int = 0,
    val gearLabel: String = "N",
    val throttle: Float = 0f,
    val brake: Float = 0f,
    val steering: Float = 0f,
    val slipAngleDeg: Float = 0f,
    val wheelSpin: Float = 0f,
    val nitro: Float = 0f,
    val boosting: Boolean = false,
    val sliding: Boolean = false,
    val surface: SurfaceType = SurfaceType.ASPHALT,
    val lateralG: Float = 0f,
    val longestDriftSeconds: Float = 0f,
) {
    val rpmFraction: Float get() = (rpm / 8600f).coerceIn(0f, 1f)
}

/**
 * The car: a rear-drive bicycle model with engine/gearbox, tyre-limited longitudinal and lateral
 * force, aero drag/downforce, ABS-assisted brakes, handbrake oversteer and nitro.
 *
 * The simulation is pure Kotlin with no engine or scene dependencies, so the handling can be unit
 * tested headless (acceleration, braking, cornering limits, drift, off-road grip, gear shifts).
 */
class CarDynamics(
    val spec: CarSpec = CarSpec.GT3,
    startPosition: Vec3 = Vec3.ZERO,
    startHeadingRad: Float = 0f,
) {
    var position: Vec3 = startPosition.copyOf()
        private set
    /** Radians, 0 = facing -Z (engine convention used by `transform.moveForward3D`). */
    var heading: Float = startHeadingRad
        private set

    /** Signed longitudinal speed in m/s (positive = forward). */
    var speed: Float = 0f
        private set
    var gear: Int = 1
        private set
    var rpm: Float = spec.idleRpm
        private set
    var steeringAngle: Float = 0f
        private set
    var slipAngle: Float = 0f
        private set
    var lateralSpeed: Float = 0f
        private set
    var yawRate: Float = 0f
        private set
    var wheelSpin: Float = 0f
        private set
    var nitro: Float = spec.nitroCapacity * 0.6f
        private set
    var boosting: Boolean = false
        private set
    var isSliding: Boolean = false
        private set
    var surface: SurfaceType = SurfaceType.ASPHALT
        private set

    private val reverseSpeedLimit: Float = minOf(spec.topSpeedMs() * 0.35f, 9f)
    private var gripLateralG = 0f
    private var nitroLocked = false
    private var throttleInput = 0f
    private var brakeInput = 0f
    private var shiftTimer = 0f
    private var driftTimer = 0f
    private var longestDrift = 0f
    private var targetGear = 1

    val speedKph: Float get() = abs(speed) * 3.6f

    val gearLabel: String
        get() = when {
            gear < 0 -> "R"
            gear == 0 -> "N"
            else -> gear.toString()
        }

    val telemetry: CarTelemetry
        get() = CarTelemetry(
            speedKph = speedKph,
            rpm = rpm,
            gear = gear,
            gearLabel = gearLabel,
            throttle = throttleInput,
            brake = brakeInput,
            steering = (steeringAngle / Math.toRadians(spec.maxSteerDeg.toDouble()).toFloat()).coerceIn(-1f, 1f),
            slipAngleDeg = Math.toDegrees(slipAngle.toDouble()).toFloat(),
            wheelSpin = wheelSpin,
            nitro = (nitro / spec.nitroCapacity).coerceIn(0f, 1f),
            boosting = boosting,
            sliding = isSliding,
            surface = surface,
            lateralG = gripLateralG,
            longestDriftSeconds = longestDrift,
        )

    /** World-space forward vector (unit, XZ plane). */
    fun forward(): Vec3 = Vec3(-sin(heading), 0f, -cos(heading))

    /** World-space right vector (unit, XZ plane). */
    fun right(): Vec3 = Vec3(cos(heading), 0f, -sin(heading))

    fun reset(at: Vec3, headingRad: Float, resetNitro: Boolean = false) {
        position = at.copyOf()
        heading = headingRad
        speed = 0f
        gear = 1
        targetGear = 1
        rpm = spec.idleRpm
        steeringAngle = 0f
        slipAngle = 0f
        lateralSpeed = 0f
        yawRate = 0f
        wheelSpin = 0f
        shiftTimer = 0f
        driftTimer = 0f
        isSliding = false
        boosting = false
        nitroLocked = false
        if (resetNitro) nitro = spec.nitroCapacity * 0.6f
    }

    /**
     * Advances the simulation.
     *
     * @param throttle 0..1 accelerator
     * @param brake    0..1 brake pedal (also engages reverse when stopped)
     * @param steer    -1 (left) .. +1 (right)
     * @param handbrake 0..1 handbrake
     * @param boost     nitro request
     * @param surface   grip multiplier of the surface under the tyres
     */
    fun step(
        dtSeconds: Float,
        throttle: Float,
        brake: Float,
        steer: Float,
        handbrake: Float = 0f,
        boost: Boolean = false,
        surface: SurfaceType = SurfaceType.ASPHALT,
    ) {
        if (dtSeconds <= 0f) return
        val dt = dtSeconds.coerceAtMost(0.05f)
        this.surface = surface
        val throttleIn = throttle.coerceIn(0f, 1f)
        val brakeIn = brake.coerceIn(0f, 1f)
        throttleInput = throttleIn
        brakeInput = brakeIn
        val handbrakeIn = handbrake.coerceIn(0f, 1f)
        val steerIn = steer.coerceIn(-1f, 1f)
        val gripSurface = surface.grip

        // ---- Gearbox --------------------------------------------------------------
        shiftTimer = (shiftTimer - dt).coerceAtLeast(0f)
        if (gear == 0) gear = 1
        if (gear > 0 && brakeIn > 0.6f && throttleIn < 0.1f && abs(speed) < 0.7f) {
            gear = -1
            shiftTimer = 0.15f
        } else if (gear < 0 && throttleIn > 0.25f) {
            // Throttle always means "go forward": the car brakes through zero and pulls away.
            gear = 1
            shiftTimer = 0.12f
        }

        val ratio = if (gear < 0) -spec.reverseRatio else spec.gearRatios[(gear - 1).coerceIn(0, spec.gearCount - 1)]
        val wheelAngular = speed / spec.wheelRadiusM
        val rawRpm = abs(wheelAngular * ratio * spec.finalDrive) * 60f / (2f * Math.PI.toFloat())
        rpm = when {
            gear == 0 -> spec.idleRpm
            abs(speed) < 0.2f -> spec.idleRpm + throttleIn * (spec.redlineRpm - spec.idleRpm) * 0.45f
            else -> rawRpm.coerceIn(spec.idleRpm, spec.redlineRpm * 1.02f)
        }

        // Automatic shifting with a short torque cut.
        if (gear > 0 && shiftTimer <= 0f) {
            if (rpm > spec.redlineRpm * 0.97f && gear < spec.gearCount) {
                targetGear = gear + 1
            } else if (gear > 1 && rpm < spec.torquePeakRpm * 0.45f && throttleIn < 0.35f) {
                targetGear = gear - 1
            }
            if (targetGear != gear) {
                val upshift = targetGear > gear
                gear = targetGear
                shiftTimer = if (upshift) 0.16f else 0.12f
            }
        }

        // ---- Longitudinal forces --------------------------------------------------
        val torque = spec.torqueAt(rpm)
        var driveForce = if (gear < 0) {
            // In reverse the brake pedal is the accelerator.
            -torque * spec.reverseRatio * spec.finalDrive * spec.driveEfficiency / spec.wheelRadiusM * brakeIn
        } else {
            torque * ratio * spec.finalDrive * spec.driveEfficiency / spec.wheelRadiusM * throttleIn
        }
        if (shiftTimer > 0.02f) driveForce *= 0.15f // torque cut while shifting

        // Hysteresis: an empty bottle locks the boost until it has recharged a quarter tank, so the
        // nitro cannot stutter on and off at 0 %.
        if (nitro <= 0.001f) nitroLocked = true
        if (nitro >= spec.nitroCapacity * 0.25f) nitroLocked = false
        boosting = boost && !nitroLocked && nitro > 0.01f && throttleIn > 0.15f && gear > 0
        if (boosting) {
            driveForce += spec.nitroForceN * throttleIn
            nitro = (nitro - 0.32f * dt).coerceAtLeast(0f)
        } else if (abs(speed) > 6f) {
            // Clean driving recharges the nitro bottle.
            nitro = (nitro + 0.075f * dt * (1f - handbrakeIn)).coerceAtMost(spec.nitroCapacity)
        }

        val speedAbs = abs(speed)
        var tractionLimit = spec.tractionLimitN(speedAbs, gripSurface)
        if (handbrakeIn > 0.1f) tractionLimit *= 1f - 0.25f * handbrakeIn
        wheelSpin = if (abs(driveForce) > tractionLimit) {
            ((abs(driveForce) / tractionLimit) - 1f).coerceIn(0f, 1.5f)
        } else {
            0f
        }
        // Wheelspin wastes force: the tyres can only put down so much.
        if (abs(driveForce) > tractionLimit) {
            driveForce = tractionLimit * (1f + wheelSpin * 0.12f) * if (driveForce < 0f) -1f else 1f
        }

        // In reverse the brake pedal is the accelerator, so only the handbrake slows the car.
        val footBrake = if (gear < 0) 0f else brakeIn
        var brakeForce = footBrake * spec.brakeForceN * (0.55f + 0.45f * gripSurface)
        brakeForce += handbrakeIn * spec.handbrakeForceN * gripSurface
        // ABS: never ask for more deceleration than the tyres can deliver.
        val brakeLimit = spec.tyreGrip * gripSurface * spec.massKg * 9.81f * 1.15f
        brakeForce = brakeForce.coerceAtMost(brakeLimit)

        val resistance = spec.resistanceN(speed) * surface.rolling
        val direction = when {
            speed > 0.05f -> 1f
            speed < -0.05f -> -1f
            else -> 0f
        }
        val brakeApply = if (abs(speed) < 0.35f) 0f else brakeForce * direction
        val netForce = driveForce - brakeApply - resistance * direction
        val previousSpeed = speed
        speed += netForce / spec.massKg * dt
        // Brakes must be able to stop the car, never reverse it.
        if (direction != 0f && previousSpeed * speed < 0f && brakeIn > 0.05f && driveForce * direction <= 0f) {
            speed = 0f
        }
        if (gear < 0) speed = speed.coerceIn(-reverseSpeedLimit, 4f)

        // ---- Steering & lateral grip ---------------------------------------------
        val speedFactor = 1f / (1f + (speedAbs / 26f).pow(1.7f))
        val maxSteer = Math.toRadians(spec.maxSteerDeg.toDouble()).toFloat() * (0.22f + 0.78f * speedFactor)
        val targetSteer = steerIn * maxSteer
        val steerRate = if (abs(targetSteer) > abs(steeringAngle)) 7.5f else 10.5f
        steeringAngle += (targetSteer - steeringAngle) * (dt * steerRate).coerceIn(0f, 1f)

        val desiredYaw = speed * tan(steeringAngle) / spec.wheelbaseM
        val lateralGrip = spec.tyreGrip * gripSurface * 9.81f *
            (0.9f + spec.downforceCoefficient * speedAbs * speedAbs / 900f)
        val maxYaw = if (speedAbs > 0.5f) lateralGrip / speedAbs else 3.5f
        var yaw = desiredYaw.coerceIn(-maxYaw, maxYaw)
        gripLateralG = kotlin.math.abs(yaw * speed) / 9.81f
        if (handbrakeIn > 0.15f && speedAbs > 4f) {
            // Handbrake breaks the rear loose: extra rotation in the steering direction.
            yaw += steerIn * handbrakeIn * (1.15f + speedAbs / 40f).coerceAtMost(2.2f)
        }
        yawRate = yaw

        val demandedLateral = abs(desiredYaw * speed)
        val overDemand = if (lateralGrip > 0.001f) demandedLateral / lateralGrip else 0f
        isSliding = overDemand > 1.02f || (handbrakeIn > 0.2f && speedAbs > 4f)
        val slipTarget = when {
            !isSliding -> 0f
            else -> (steerIn * (overDemand - 1f) * 0.42f + steerIn * handbrakeIn * 0.55f)
                .coerceIn(-0.75f, 0.75f)
        }
        slipAngle += (slipTarget - slipAngle) * (dt * 4.5f).coerceIn(0f, 1f)
        lateralSpeed = speed * sin(slipAngle)
        // Sliding scrubs speed and adds tyre smoke-worthy yaw.
        if (isSliding) {
            // A slide scrubs speed and rotates the car — but it must stay controllable.
            speed -= abs(lateralSpeed) * 0.35f * dt * if (speed > 0f) 1f else -1f
            yawRate += slipAngle * 0.6f
        }
        if (isSliding && abs(lateralSpeed) > 1.5f) {
            driftTimer += dt
            longestDrift = kotlin.math.max(longestDrift, driftTimer)
        } else {
            driftTimer = 0f
        }

        // ---- Integrate ------------------------------------------------------------
        heading += yawRate * dt
        val forward = forward()
        val right = right()
        position = Vec3(
            position.x + forward.x * speed * dt + right.x * lateralSpeed * dt,
            position.y,
            position.z + forward.z * speed * dt + right.z * lateralSpeed * dt,
        )
        if (abs(speed) < 0.02f && throttleIn < 0.02f) speed = 0f
    }

    /** Driver aid: snap the car back onto the track (used by respawn / recovery). */
    fun recoverTo(at: Vec3, headingRad: Float) = reset(at, headingRad)

    /** Drift angle for the HUD in degrees (signed). */
    fun driftAngleDegrees(): Float = Math.toDegrees(atan2(lateralSpeed, abs(speed).coerceAtLeast(0.01f)).toDouble()).toFloat()
}
