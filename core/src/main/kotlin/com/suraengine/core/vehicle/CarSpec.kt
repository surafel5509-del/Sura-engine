package com.suraengine.core.vehicle

/**
 * Performance envelope of a car. All values are SI (kg, N·m, m/s, rad) and are used by
 * [CarDynamics] — the model is a rear-drive, tyre-limited bicycle model with a real torque curve,
 * automatic gearbox, aero drag/downforce and a lateral grip budget that produces understeer and
 * handbrake oversteer instead of scripted "car goes where it points" motion.
 */
data class CarSpec(
    val name: String,
    val massKg: Float,
    val maxTorqueNm: Float,
    val torquePeakRpm: Float,
    val redlineRpm: Float,
    val idleRpm: Float = 900f,
    val gearRatios: FloatArray = floatArrayOf(3.55f, 2.18f, 1.57f, 1.21f, 0.98f, 0.82f),
    val finalDrive: Float = 3.62f,
    val reverseRatio: Float = 3.25f,
    val wheelRadiusM: Float = 0.34f,
    val driveEfficiency: Float = 0.89f,
    val dragCoefficient: Float = 0.33f,
    val frontalAreaM2: Float = 2.05f,
    val rollingResistance: Float = 0.013f,
    val tyreGrip: Float = 1.08f,
    val downforceCoefficient: Float = 0.42f,
    val wheelbaseM: Float = 2.66f,
    val maxSteerDeg: Float = 33f,
    val brakeForceN: Float = 23000f,
    val handbrakeForceN: Float = 11000f,
    val nitroForceN: Float = 7200f,
    /** 0..1 tank, regenerates while driving cleanly. */
    val nitroCapacity: Float = 1f,
) {
    val gearCount: Int get() = gearRatios.size

    /** Wheel force available at the tyre limit at this speed (rear axle share of the load). */
    fun tractionLimitN(speedMs: Float, surfaceGrip: Float = 1f): Float {
        val downforce = 0.5f * 1.225f * downforceCoefficient * frontalAreaM2 * speedMs * speedMs
        val load = massKg * 9.81f + downforce
        return tyreGrip * surfaceGrip * load * 0.62f
    }

    /** Aerodynamic + rolling resistance at a road speed (N). */
    fun resistanceN(speedMs: Float): Float {
        val v = kotlin.math.abs(speedMs)
        val drag = 0.5f * 1.225f * dragCoefficient * frontalAreaM2 * v * v
        val roll = if (v > 0.05f) rollingResistance * massKg * 9.81f else 0f
        return drag + roll
    }

    /** Engine torque at [rpm] from a smooth curve peaked at [torquePeakRpm]. */
    fun torqueAt(rpm: Float): Float {
        if (rpm <= idleRpm * 0.5f) return 0f
        val peak = torquePeakRpm.coerceAtLeast(idleRpm + 100f)
        val span = (redlineRpm - peak).coerceAtLeast(500f)
        val normalized = ((rpm - peak) / span).coerceIn(-1f, 1.35f)
        val factor = (1f - normalized * normalized * 0.55f).coerceIn(0.25f, 1f)
        return maxTorqueNm * factor
    }

    /** Rough power figure in hp, useful for car lists and HUD. */
    fun powerHp(): Int = ((maxTorqueNm * torquePeakRpm * 2.0 * Math.PI / 60.0) / 745.7).toInt()

    fun topSpeedMs(): Float {
        // Highest speed in top gear where drive force still beats drag + rolling resistance.
        // Sampling starts above walking pace because the engine is below idle there.
        var best = 0f
        var speed = 3f
        val ratio = gearRatios.last() * finalDrive * driveEfficiency
        while (speed < 160f) {
            val rpm = engineRpmFor(speed, gearCount).coerceAtMost(redlineRpm)
            val force = torqueAt(rpm) * ratio / wheelRadiusM
            if (force > resistanceN(speed)) best = speed
            speed += 0.5f
        }
        return if (best > 0f) best else 160f
    }

    fun engineRpmFor(speedMs: Float, gear: Int): Float {
        if (gear <= 0) return idleRpm
        val ratio = gearRatios.getOrElse(gear - 1) { gearRatios.last() }
        return kotlin.math.abs(speedMs) / wheelRadiusM * ratio * finalDrive * 60f / (2f * Math.PI.toFloat())
    }

    companion object {
        /** Tuned GT3-style coupe: 0–100 km/h in roughly 3.6 s, ~300 km/h top speed. */
        val GT3 = CarSpec(
            name = "Apex GT3",
            massKg = 1290f,
            maxTorqueNm = 620f,
            torquePeakRpm = 5400f,
            redlineRpm = 8600f,
            gearRatios = floatArrayOf(3.42f, 2.21f, 1.63f, 1.28f, 1.06f, 0.90f),
            finalDrive = 3.55f,
            tyreGrip = 1.22f,
            downforceCoefficient = 0.85f,
            brakeForceN = 26000f,
            handbrakeForceN = 12000f,
        )

        /** Rally-ish all-rounder: softer grip, more suspension travel, easier to drift. */
        val RALLY = CarSpec(
            name = "Dune RS",
            massKg = 1220f,
            maxTorqueNm = 470f,
            torquePeakRpm = 4200f,
            redlineRpm = 7200f,
            gearRatios = floatArrayOf(3.9f, 2.35f, 1.7f, 1.32f, 1.08f, 0.92f),
            tyreGrip = 0.98f,
            downforceCoefficient = 0.22f,
            brakeForceN = 21000f,
        )

        /** Street tune: slower, heavier, the "starter car". */
        val STREET = CarSpec(
            name = "Metro GT",
            massKg = 1410f,
            maxTorqueNm = 330f,
            torquePeakRpm = 3800f,
            redlineRpm = 6600f,
            gearRatios = floatArrayOf(3.7f, 2.05f, 1.42f, 1.1f, 0.88f),
            tyreGrip = 0.92f,
            downforceCoefficient = 0.12f,
            brakeForceN = 18000f,
        )

        fun preset(name: String): CarSpec = when (name.lowercase()) {
            "rally", "dune", "dune_rs" -> RALLY
            "street", "metro", "metro_gt" -> STREET
            else -> GT3
        }
    }
}

/** Road surface under the car. */
enum class SurfaceType(val grip: Float, val rolling: Float, val label: String) {
    ASPHALT(1f, 1f, "ASPHALT"),
    CURB(0.9f, 1.05f, "CURB"),
    GRASS(0.58f, 2.6f, "GRASS"),
    SAND(0.5f, 3.4f, "SAND"),
    ;

    companion object {
        fun fromName(name: String): SurfaceType =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ASPHALT
    }
}
