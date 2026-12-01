package com.suraengine.core.game.driving

import com.suraengine.core.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Road surface the wheels are on. `grip` scales the maximum lateral/longitudinal force the tyres can
 * transmit, `rollingDrag` is the constant resistance, and `dustHex` drives tyre-smoke / dust colour.
 */
enum class SurfaceType(
    val displayName: String,
    val grip: Float,
    val rollingDrag: Float,
    val dustHex: String,
) {
    ASPHALT("Asphalt", 1.00f, 0.010f, "#4A4A4A"),
    WET_ASPHALT("Wet Asphalt", 0.74f, 0.014f, "#5A6470"),
    GRAVEL("Gravel", 0.64f, 0.028f, "#8F887C"),
    DIRT("Dirt", 0.58f, 0.032f, "#7A5A3A"),
    SAND("Sand", 0.42f, 0.060f, "#C9A15B"),
    GRASS("Grass", 0.50f, 0.048f, "#4C6B2F"),
    ;

    companion object {
        fun fromKey(key: String): SurfaceType =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: ASPHALT
    }
}

/** Vehicle categories offered by the garage; each gets its own numbers and feel. */
enum class VehicleClass(val displayName: String) {
    SPORTS("Sports Coupe"),
    SUPERCAR("Supercar"),
    SEDAN("Sedan"),
    SUV("SUV"),
    PICKUP("Pickup Truck"),
    OFFROAD("Off-Road Buggy"),
    CLASSIC("Classic Muscle"),
}

/**
 * Fully data-driven car. Every number that changes how a car feels lives here, so the garage,
 * upgrades and AI traffic can all reuse the same simulator.
 */
data class VehicleSpec(
    val id: String,
    val displayName: String,
    val vehicleClass: VehicleClass,
    val massKg: Float,
    val maxTorqueNm: Float,
    val idleRpm: Float,
    val redlineRpm: Float,
    /** Torque multiplier sampled at 0%, 25%, 50%, 75%, 100% of the redline. */
    val torqueCurve: FloatArray = floatArrayOf(0.55f, 1.00f, 0.92f, 0.78f, 0.62f),
    val gearRatios: FloatArray = floatArrayOf(3.10f, 2.00f, 1.45f, 1.12f, 0.92f, 0.78f),
    val reverseRatio: Float = 3.30f,
    val finalDrive: Float = 3.70f,
    val drivetrainEfficiency: Float = 0.88f,
    val wheelRadiusM: Float = 0.34f,
    val wheelBaseM: Float = 2.62f,
    val dragCoefficient: Float = 0.31f,
    val frontalAreaM2: Float = 2.05f,
    val downforce: Float = 0.30f,
    val brakeTorqueNm: Float = 9_000f,
    val handbrakeTorqueNm: Float = 4_500f,
    val steerLockDeg: Float = 34f,
    val tyreGrip: Float = 1.05f,
    val suspensionStiffness: Float = 1.0f,
    val fuelCapacityLitres: Float = 55f,
    val fuelBurnLitresPerMinute: Float = 0.55f,
    val bodyRollFactor: Float = 1.0f,
    val paintHex: String = "#D23A2F",
) {
    /** Rough top speed in km/h from power balance — used by the HUD and AI. */
    val estimatedTopSpeedKph: Float
        get() {
            // Power balance: engine power at ~85% of the redline equals aerodynamic drag power.
            val omega = redlineRpm * 0.85f * 2f * PI.toFloat() / 60f
            val powerW = maxTorqueNm * torqueCurve.getOrElse(torqueCurve.size - 2) { 0.8f } * omega * drivetrainEfficiency
            val v = (powerW / (0.5f * 1.225f * dragCoefficient * frontalAreaM2)).pow(1f / 3f)
            return (v * 3.6f).coerceIn(110f, 420f)
        }

    fun withUpgrade(upgrade: PerformanceUpgrade): VehicleSpec = copy(
        maxTorqueNm = maxTorqueNm * (1f + upgrade.enginePercent),
        brakeTorqueNm = brakeTorqueNm * (1f + upgrade.brakePercent),
        tyreGrip = tyreGrip * (1f + upgrade.tyrePercent),
        suspensionStiffness = suspensionStiffness * (1f + upgrade.suspensionPercent),
    )

    companion object {
        val CATALOGUE: List<VehicleSpec> = listOf(
            VehicleSpec(
                id = "apex_gt",
                displayName = "Apex GT",
                vehicleClass = VehicleClass.SPORTS,
                massKg = 1_320f,
                maxTorqueNm = 430f,
                idleRpm = 850f,
                redlineRpm = 7_600f,
                gearRatios = floatArrayOf(3.25f, 2.10f, 1.55f, 1.18f, 0.96f, 0.80f),
                finalDrive = 3.55f,
                dragCoefficient = 0.30f,
                brakeTorqueNm = 10_000f,
                tyreGrip = 1.08f,
                paintHex = "#E23B32",
            ),
            VehicleSpec(
                id = "vega_x",
                displayName = "Vega X",
                vehicleClass = VehicleClass.SUPERCAR,
                massKg = 1_180f,
                maxTorqueNm = 620f,
                idleRpm = 950f,
                redlineRpm = 8_600f,
                gearRatios = floatArrayOf(3.00f, 1.95f, 1.42f, 1.10f, 0.90f, 0.74f, 0.62f),
                finalDrive = 3.30f,
                dragCoefficient = 0.28f,
                wheelRadiusM = 0.33f,
                brakeTorqueNm = 12_000f,
                tyreGrip = 1.16f,
                downforce = 0.55f,
                paintHex = "#F2C14E",
            ),
            VehicleSpec(
                id = "civic_style",
                displayName = "Metro Sedan",
                vehicleClass = VehicleClass.SEDAN,
                massKg = 1_480f,
                maxTorqueNm = 210f,
                idleRpm = 750f,
                redlineRpm = 6_400f,
                gearRatios = floatArrayOf(3.45f, 1.95f, 1.32f, 1.00f, 0.78f),
                finalDrive = 4.10f,
                dragCoefficient = 0.33f,
                tyreGrip = 0.98f,
                brakeTorqueNm = 7_500f,
                fuelCapacityLitres = 50f,
                paintHex = "#7C8A99",
            ),
            VehicleSpec(
                id = "ridge_suv",
                displayName = "Ridge SUV",
                vehicleClass = VehicleClass.SUV,
                massKg = 2_050f,
                maxTorqueNm = 380f,
                idleRpm = 700f,
                redlineRpm = 5_600f,
                gearRatios = floatArrayOf(4.10f, 2.40f, 1.55f, 1.15f, 0.86f),
                finalDrive = 3.90f,
                dragCoefficient = 0.38f,
                frontalAreaM2 = 2.75f,
                wheelRadiusM = 0.40f,
                wheelBaseM = 2.90f,
                brakeTorqueNm = 9_500f,
                tyreGrip = 0.95f,
                suspensionStiffness = 1.35f,
                fuelCapacityLitres = 75f,
                bodyRollFactor = 1.4f,
                paintHex = "#3E5C76",
            ),
            VehicleSpec(
                id = "dune_pickup",
                displayName = "Dune Pickup",
                vehicleClass = VehicleClass.PICKUP,
                massKg = 2_320f,
                maxTorqueNm = 460f,
                idleRpm = 680f,
                redlineRpm = 5_200f,
                gearRatios = floatArrayOf(4.35f, 2.55f, 1.62f, 1.20f, 0.90f),
                finalDrive = 3.73f,
                dragCoefficient = 0.42f,
                frontalAreaM2 = 3.0f,
                wheelRadiusM = 0.44f,
                wheelBaseM = 3.15f,
                brakeTorqueNm = 8_800f,
                tyreGrip = 0.92f,
                suspensionStiffness = 1.55f,
                fuelCapacityLitres = 90f,
                paintHex = "#B8772F",
            ),
            VehicleSpec(
                id = "trail_buggy",
                displayName = "Trail Buggy",
                vehicleClass = VehicleClass.OFFROAD,
                massKg = 980f,
                maxTorqueNm = 330f,
                idleRpm = 900f,
                redlineRpm = 6_800f,
                gearRatios = floatArrayOf(4.60f, 2.80f, 1.75f, 1.28f, 0.98f),
                finalDrive = 4.30f,
                dragCoefficient = 0.52f,
                wheelRadiusM = 0.42f,
                wheelBaseM = 2.45f,
                brakeTorqueNm = 6_500f,
                tyreGrip = 1.02f,
                suspensionStiffness = 1.75f,
                fuelCapacityLitres = 45f,
                paintHex = "#57A773",
            ),
            VehicleSpec(
                id = "classic_v8",
                displayName = "Classic V8",
                vehicleClass = VehicleClass.CLASSIC,
                massKg = 1_560f,
                maxTorqueNm = 520f,
                idleRpm = 620f,
                redlineRpm = 5_800f,
                gearRatios = floatArrayOf(2.90f, 1.80f, 1.30f, 1.00f),
                finalDrive = 3.08f,
                dragCoefficient = 0.44f,
                frontalAreaM2 = 2.35f,
                brakeTorqueNm = 7_000f,
                tyreGrip = 0.86f,
                suspensionStiffness = 0.8f,
                bodyRollFactor = 1.6f,
                fuelCapacityLitres = 70f,
                paintHex = "#2C2C2C",
            ),
        )

        fun byId(id: String): VehicleSpec = CATALOGUE.firstOrNull { it.id == id } ?: CATALOGUE.first()

        fun starter(): VehicleSpec = byId("apex_gt")
    }
}

/** Garage upgrade levels, expressed as percentage bonuses. */
data class PerformanceUpgrade(
    val engineLevel: Int = 0,
    val brakeLevel: Int = 0,
    val tyreLevel: Int = 0,
    val suspensionLevel: Int = 0,
) {
    val enginePercent: Float get() = engineLevel * 0.07f
    val brakePercent: Float get() = brakeLevel * 0.06f
    val tyrePercent: Float get() = tyreLevel * 0.05f
    val suspensionPercent: Float get() = suspensionLevel * 0.06f
    val totalLevels: Int get() = engineLevel + brakeLevel + tyreLevel + suspensionLevel

    fun nextUpgradeCost(): Int = 900 + totalLevels * 650

    fun upgraded(part: UpgradePart): PerformanceUpgrade = when (part) {
        UpgradePart.ENGINE -> copy(engineLevel = (engineLevel + 1).coerceAtMost(5))
        UpgradePart.BRAKES -> copy(brakeLevel = (brakeLevel + 1).coerceAtMost(5))
        UpgradePart.TYRES -> copy(tyreLevel = (tyreLevel + 1).coerceAtMost(5))
        UpgradePart.SUSPENSION -> copy(suspensionLevel = (suspensionLevel + 1).coerceAtMost(5))
    }
}

enum class UpgradePart(val displayName: String) {
    ENGINE("Engine"),
    BRAKES("Brakes"),
    TYRES("Tyres"),
    SUSPENSION("Suspension"),
}

/** One frame of driver input. Values are -1..1 / 0..1. */
data class VehicleInput(
    var throttle: Float = 0f,
    var brake: Float = 0f,
    var steer: Float = 0f,
    var handbrake: Boolean = false,
    var shiftUp: Boolean = false,
    var shiftDown: Boolean = false,
    var clutchKick: Boolean = false,
) {
    fun clamped(): VehicleInput = apply {
        throttle = throttle.coerceIn(0f, 1f)
        brake = brake.coerceIn(0f, 1f)
        steer = steer.coerceIn(-1f, 1f)
    }
}

/** Mutable simulation state, saved by the garage/game save system. */
data class VehicleState(
    var position: Vec3 = Vec3(0f, 0.35f, 0f),
    /** Radians around +Y; 0 = facing -Z (glTF/libGDX forward). */
    var headingRad: Float = 0f,
    var speedMs: Float = 0f,
    var engineRpm: Float = 900f,
    var gear: Int = 1,
    var fuelLitres: Float = 55f,
    var damage: Float = 0f,
    var driftAngleRad: Float = 0f,
    var wheelSlip: Float = 0f,
    var braking: Boolean = false,
    var engineOn: Boolean = true,
    var headlightsOn: Boolean = false,
    var odometerKm: Float = 0f,
    var airborne: Boolean = false,
    var lastShiftSeconds: Float = 0f,
) {
    val speedKph: Float get() = speedMs * 3.6f
}

/**
 * Fixed-step arcade-realistic vehicle model.
 *
 * It is intentionally a *driving* model rather than a full rigid-body solver: longitudinal forces
 * (engine, brakes, drag, rolling resistance), a tyre-grip budget that splits between cornering and
 * acceleration, a quasi-static weight-transfer term that changes grip under braking/acceleration, and
 * a drift state driven by handbrake + over-driving. That is what makes it feel right on a phone
 * while staying deterministic and cheap enough to also drive the AI traffic.
 */
class VehicleSimulator(
    var spec: VehicleSpec,
    var upgrade: PerformanceUpgrade = PerformanceUpgrade(),
    val state: VehicleState = VehicleState(),
    var automaticTransmission: Boolean = true,
) {
    private var effectiveSpec: VehicleSpec = spec.withUpgrade(upgrade)
    private var shiftTimer = 0f

    init {
        // A saved tank can never exceed the car's capacity (e.g. after switching vehicles).
        state.fuelLitres = state.fuelLitres.coerceIn(0f, effectiveSpec.fuelCapacityLitres)
    }
    private var lateralG = 0f

    val maxGear: Int get() = effectiveSpec.gearRatios.size
    val topSpeedMs: Float get() = effectiveSpec.estimatedTopSpeedKph / 3.6f

    fun applySetup(spec: VehicleSpec, upgrade: PerformanceUpgrade) {
        this.spec = spec
        this.upgrade = upgrade
        effectiveSpec = spec.withUpgrade(upgrade)
    }

    /** Fuel tank in litres including the current fill, capped to capacity. */
    fun refuel() {
        state.fuelLitres = effectiveSpec.fuelCapacityLitres
    }

    fun repair() {
        state.damage = 0f
    }

    fun applyImpact(relativeSpeedMs: Float) {
        if (relativeSpeedMs <= 1.5f) return
        val added = ((relativeSpeedMs - 1.5f) / 28f).coerceIn(0f, 0.35f)
        state.damage = (state.damage + added).coerceIn(0f, 1f)
        state.speedMs *= (1f - added * 0.8f).coerceAtLeast(0.2f)
    }

    /**
     * Advances the vehicle by [dt] seconds.
     *
     * @param surface current ground surface
     * @param wetness 0..1 extra loss of grip from rain
     */
    fun step(dt: Float, input: VehicleInput, surface: SurfaceType = SurfaceType.ASPHALT, wetness: Float = 0f) {
        if (dt <= 0f) return
        val s = state
        val vehicle = effectiveSpec
        val i = input.clamped()
        shiftTimer = (shiftTimer - dt).coerceAtLeast(0f)

        // ---- Engine -------------------------------------------------------------
        val damagePenalty = 1f - s.damage * 0.45f
        val fuelOk = s.fuelLitres > 0f
        val throttle = if (s.engineOn && fuelOk) i.throttle * damagePenalty else 0f
        val engineBrake = if (throttle < 0.02f) 0.14f else 0f

        val ratio = when {
            s.gear == 0 -> 0f
            s.gear < 0 -> vehicle.reverseRatio
            else -> vehicle.gearRatios[(s.gear - 1).coerceIn(0, maxGear - 1)]
        }
        val totalRatio = ratio * vehicle.finalDrive
        val wheelCirc = 2f * PI.toFloat() * vehicle.wheelRadiusM

        // RPM follows the wheels; below idle the clutch slips and we hold idle.
        val wheelRpm = if (wheelCirc > 0f) abs(s.speedMs) / wheelCirc * 60f else 0f
        var targetRpm = if (s.gear == 0) vehicle.idleRpm + throttle * (vehicle.redlineRpm - vehicle.idleRpm) * 0.5f
        else wheelRpm * totalRatio
        if (targetRpm < vehicle.idleRpm) targetRpm = vehicle.idleRpm + throttle * 400f
        targetRpm = targetRpm.coerceIn(vehicle.idleRpm, vehicle.redlineRpm * 1.02f)
        s.engineRpm += (targetRpm - s.engineRpm) * (1f - exp(-8f * dt))

        val torqueFraction = torqueAtRpm(s.engineRpm / vehicle.redlineRpm)
        val engineTorque = vehicle.maxTorqueNm * torqueFraction * throttle
        val rawDriveForce = if (ratio == 0f) 0f else engineTorque * totalRatio * vehicle.drivetrainEfficiency / vehicle.wheelRadiusM

        // ---- Resistance ---------------------------------------------------------
        val dragForce = 0.5f * 1.225f * vehicle.dragCoefficient * vehicle.frontalAreaM2 * s.speedMs * s.speedMs
        val downforceN = 0.5f * 1.225f * vehicle.frontalAreaM2 * vehicle.downforce * s.speedMs * s.speedMs
        // Wetness and loose surfaces reduce grip; tyre upgrades add grip; load from downforce helps.
        val gripBase = surface.grip * vehicle.tyreGrip * (1f - wetness * 0.28f)
        val loadGrip = (1f + downforceN / (vehicle.massKg * 9.81f)).coerceIn(1f, 1.9f)
        val grip = gripBase * loadGrip

        // Traction ceiling: beyond this the tyres spin instead of pushing the car. Loose/wet
        // surfaces therefore accelerate noticeably slower even at full throttle.
        val maxTractionN = grip * vehicle.massKg * 9.81f * 0.92f / (1f + abs(s.speedMs) * 0.004f)
        val driveForce = rawDriveForce.coerceAtMost(maxTractionN)
        val wheelSpinRatio = if (rawDriveForce > maxTractionN * 1.0001f && rawDriveForce > 1f) {
            ((rawDriveForce / maxTractionN) - 1f).coerceIn(0f, 1f)
        } else {
            0f
        }

        // Weight transfer: braking loads the front, throttle unloads it slightly.
        val transfer = (i.brake - throttle * 0.35f) * 0.18f * vehicle.bodyRollFactor
        val steerAuthority = grip * (1f - transfer * 0.35f).coerceIn(0.55f, 1.25f)

        val brakeForce = (i.brake * vehicle.brakeTorqueNm / vehicle.wheelRadiusM) *
            (1f + upgrade.brakePercent) * (if (surface == SurfaceType.SAND || surface == SurfaceType.DIRT) 0.82f else 1f)
        val handbrakeForce = if (i.handbrake) vehicle.handbrakeTorqueNm / vehicle.wheelRadiusM else 0f
        val rollForce = surface.rollingDrag * vehicle.massKg * 9.81f
        val engineBrakeForce = engineBrake * vehicle.massKg * 1.2f * abs(s.speedMs).coerceAtMost(30f) / 30f

        val netForce = (if (s.gear < 0) -driveForce else driveForce) -
            dragForce - rollForce - brakeForce - handbrakeForce - engineBrakeForce
        val accel = netForce / vehicle.massKg

        s.speedMs += accel * dt
        if (s.gear >= 0 && s.speedMs < -1f) s.speedMs = -1f
        if (s.gear < 0 && s.speedMs > 1f) s.speedMs = 1f
        s.speedMs = s.speedMs.coerceIn(-topSpeedMs * 0.35f, topSpeedMs)
        s.braking = i.brake > 0.05f

        // ---- Steering & drift ----------------------------------------------------
        val steerAngle = i.steer * Math.toRadians(vehicle.steerLockDeg.toDouble()).toFloat() *
            (1f / (1f + abs(s.speedMs) * 0.045f))
        val speedFactor = s.speedMs.coerceAtLeast(0f)
        val yawRate = if (abs(speedFactor) > 0.1f) {
            speedFactor * kotlin.math.tan(steerAngle) / vehicle.wheelBaseM * steerAuthority
        } else {
            0f
        }
        lateralG = abs(speedFactor * yawRate) / 9.81f
        val gripLimitG = 0.85f * grip
        val overdrive = (lateralG / gripLimitG - 1f).coerceAtLeast(0f)
        val handbrakeDrift = if (i.handbrake && abs(s.speedMs) > 6f) 0.55f else 0f
        val targetDrift = ((overdrive * 0.9f + handbrakeDrift).coerceIn(0f, 1f)) * (if (i.steer == 0f) 0.35f else 1f)
        s.driftAngleRad += (targetDrift * 0.55f - s.driftAngleRad) * (1f - exp(-4f * dt))
        s.wheelSlip = (targetDrift * (if (i.handbrake) 1f else 0.6f) + overdrive * 0.4f + wheelSpinRatio * 0.8f)
            .coerceIn(0f, 1f)

        s.headingRad += (yawRate + s.driftAngleRad * 0.35f * (if (i.steer >= 0f) 1f else -1f)) * dt
        // Drifting scrubs speed.
        if (s.driftAngleRad > 0.02f) s.speedMs *= (1f - s.driftAngleRad * 0.35f * dt).coerceIn(0.5f, 1f)

        // ---- Integrate position --------------------------------------------------
        val forward = Vec3(-sin(s.headingRad), 0f, -cos(s.headingRad))
        s.position.x += forward.x * s.speedMs * dt
        s.position.z += forward.z * s.speedMs * dt
        s.odometerKm += abs(s.speedMs) * dt / 1000f

        // ---- Fuel -----------------------------------------------------------------
        if (s.engineOn && fuelOk) {
            val burn = vehicle.fuelBurnLitresPerMinute / 60f * (0.25f + throttle * 1.75f) * dt
            s.fuelLitres = (s.fuelLitres - burn).coerceAtLeast(0f)
        }

        // ---- Gearbox ---------------------------------------------------------------
        if (s.gear == 0) {
            s.gear = 1
        }
        if (automaticTransmission) {
            autoShift()
        } else {
            if (i.shiftUp && shiftTimer <= 0f) gearUp()
            if (i.shiftDown && shiftTimer <= 0f) gearDown()
        }
        s.headlightsOn = s.headlightsOn || (s.engineOn && (s.engineRpm > 100f))
        s.lastShiftSeconds += dt
    }

    fun gearUp() {
        if (state.gear < maxGear) {
            state.gear++
            shiftTimer = 0.28f
        }
    }

    fun gearDown() {
        if (state.gear > -1) {
            state.gear--
            shiftTimer = 0.22f
        }
    }

    private fun autoShift() {
        val s = state
        val upRpm = effectiveSpec.redlineRpm * 0.92f
        val downRpm = effectiveSpec.redlineRpm * 0.38f
        if (s.gear > 0 && s.engineRpm > upRpm && s.gear < maxGear) {
            s.gear++
            shiftTimer = 0.25f
        } else if (s.gear > 1 && s.engineRpm < downRpm) {
            s.gear--
            shiftTimer = 0.18f
        }
        if (s.speedMs < -0.3f && s.gear > 0) {
            s.gear = -1
            shiftTimer = 0.3f
        } else if (s.speedMs > 0.6f && s.gear < 0) {
            s.gear = 1
            shiftTimer = 0.3f
        }
    }

    private fun torqueAtRpm(fraction: Float): Float {
        val curve = effectiveSpec.torqueCurve
        if (curve.isEmpty()) return 1f
        val scaled = (fraction.coerceIn(0f, 1f) * (curve.size - 1))
        val index = scaled.toInt().coerceIn(0, curve.size - 1)
        val next = (index + 1).coerceAtMost(curve.size - 1)
        val t = scaled - index
        return curve[index] + (curve[next] - curve[index]) * t
    }
}

/** Small numeric helper so the driving model stays dependency free and deterministic. */
internal object DrivingMath {
    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothStep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    fun headingTowards(from: Vec3, to: Vec3): Float {
        val dx = to.x - from.x
        val dz = to.z - from.z
        return atan2(-dx, -dz)
    }

    fun distance2D(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return sqrt(dx * dx + dz * dz)
    }

    fun directionFromHeading(headingRad: Float): Vec3 =
        Vec3(-sin(headingRad), 0f, -cos(headingRad))
}
