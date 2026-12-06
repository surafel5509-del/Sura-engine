package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CarDynamicsTest {
    private val dt = 1f / 120f

    private fun drive(
        car: CarDynamics,
        seconds: Float,
        throttle: Float = 0f,
        brake: Float = 0f,
        steer: Float = 0f,
        handbrake: Float = 0f,
        boost: Boolean = false,
        surface: SurfaceType = SurfaceType.ASPHALT,
    ) {
        var elapsed = 0f
        while (elapsed < seconds) {
            car.step(dt, throttle, brake, steer, handbrake, boost, surface)
            elapsed += dt
        }
    }

    private fun accelerateTo(car: CarDynamics, targetKph: Float, maxSeconds: Float = 30f): Float {
        var elapsed = 0f
        while (elapsed < maxSeconds && car.speedKph < targetKph) {
            car.step(dt, 1f, 0f, 0f)
            elapsed += dt
        }
        return elapsed
    }

    @Test
    fun gt3AcceleratesTo100KphInAPlausibleTime() {
        val car = CarDynamics(CarSpec.GT3)
        val seconds = accelerateTo(car, 100f)
        assertTrue("0-100 took ${seconds}s", seconds in 3.0f..6.0f)
        assertTrue("should be in a forward gear", car.gear >= 2)
        assertTrue("rpm must stay on the dash", car.rpm in CarSpec.GT3.idleRpm..CarSpec.GT3.redlineRpm * 1.05f)
    }

    @Test
    fun topSpeedIsSupercarGradeButNotInfinite() {
        val car = CarDynamics(CarSpec.GT3)
        drive(car, 90f, throttle = 1f)
        val kph = car.speedKph
        assertTrue("top speed was $kph km/h", kph in 220f..350f)
        assertEquals("must not exceed the top gear", CarSpec.GT3.gearCount, car.gear)
    }

    @Test
    fun brakesStopTheCarInAShortDistance() {
        val car = CarDynamics(CarSpec.GT3)
        accelerateTo(car, 100f)
        val startZ = car.position.z
        // 100 km/h to a standstill: ~2 s with ABS-limited brakes.
        drive(car, 2f, brake = 1f)
        assertTrue("speed after braking ${car.speed}", kotlin.math.abs(car.speed) < 1.5f)
        assertTrue("rpm ${car.rpm}", car.rpm <= CarSpec.GT3.redlineRpm * 1.05f)
        val brakingDistance = kotlin.math.abs(car.position.z - startZ)
        assertTrue("braking distance was $brakingDistance m", brakingDistance in 10f..70f)
    }

    @Test
    fun steeringLockShrinksWithSpeed() {
        val slow = CarDynamics(CarSpec.GT3)
        drive(slow, 0.5f, throttle = 0.35f, steer = 1f)
        val slowAngle = abs(slow.steeringAngle)

        val fast = CarDynamics(CarSpec.GT3)
        accelerateTo(fast, 160f)
        drive(fast, 0.35f, throttle = 0.6f, steer = 1f)
        val fastAngle = abs(fast.steeringAngle)

        assertTrue("slow $slowAngle vs fast $fastAngle", slowAngle > fastAngle * 1.5f)
        assertTrue("steering must stay within the mechanical lock", fastAngle < Math.toRadians(CarSpec.GT3.maxSteerDeg.toDouble()).toFloat())
    }

    @Test
    fun corneringRespectsTheGripCircle() {
        val car = CarDynamics(CarSpec.GT3)
        accelerateTo(car, 120f)
        var maxLateralG = 0f
        repeat(600) {
            car.step(dt, 0.7f, 0f, 1f)
            maxLateralG = maxOf(maxLateralG, car.telemetry.lateralG)
        }
        assertTrue("lateral g was $maxLateralG", maxLateralG > 0.6f)
        // The tyre model caps cornering at the grip circle (downforce raises it with speed).
        assertTrue("lateral g was $maxLateralG", maxLateralG < 3.0f)
    }

    @Test
    fun handbrakeProducesSlipAndRotation() {
        val car = CarDynamics(CarSpec.GT3)
        accelerateTo(car, 90f)
        val headingBefore = car.heading
        drive(car, 1.2f, throttle = 0.5f, steer = 0.8f, handbrake = 1f)
        assertTrue("handbrake should break traction", car.isSliding)
        assertTrue("slip angle ${car.slipAngle}", abs(car.slipAngle) > 0.04f)
        assertTrue("car should rotate", abs(headingBefore - car.heading) > 0.001f)
    }

    @Test
    fun grassIsSlowerThanAsphalt() {
        val asphalt = CarDynamics(CarSpec.GT3)
        val grass = CarDynamics(CarSpec.GT3)
        drive(asphalt, 5f, throttle = 1f)
        drive(grass, 5f, throttle = 1f, surface = SurfaceType.GRASS)
        assertTrue("asphalt ${asphalt.speedKph} grass ${grass.speedKph}", asphalt.speedKph > grass.speedKph + 15f)
    }

    @Test
    fun gearboxClimbsThroughEveryGearWithoutOverRevving() {
        val car = CarDynamics(CarSpec.GT3)
        val seen = LinkedHashSet<Int>()
        var elapsed = 0f
        while (elapsed < 25f) {
            car.step(dt, 1f, 0f, 0f)
            elapsed += dt
            seen += car.gear
            assertTrue("gear ${car.gear}", car.gear in 1..CarSpec.GT3.gearCount)
            assertTrue("rpm ${car.rpm}", car.rpm <= CarSpec.GT3.redlineRpm * 1.05f)
        }
        assertTrue("should climb the gearbox, saw $seen", seen.size >= 4)
    }

    @Test
    fun nitroAddsThrustAndDrainsTheBottle() {
        val plain = CarDynamics(CarSpec.GT3)
        val boosted = CarDynamics(CarSpec.GT3)
        drive(plain, 1f, throttle = 1f)
        drive(boosted, 1f, throttle = 1f, boost = true)
        assertTrue("boost should be faster", boosted.speed > plain.speed)
        assertTrue("nitro should drain", boosted.nitro < CarSpec.GT3.nitroCapacity * 0.6f)
        assertTrue("boost should be active", boosted.telemetry.boosting)
        // The bottle empties after ~2 s of use and the car falls back to engine power.
        drive(boosted, 2.5f, throttle = 1f, boost = true)
        assertTrue("nitro should be nearly empty, was ${boosted.nitro}", boosted.nitro < 0.2f)
        assertTrue("boost must stop when empty", !boosted.telemetry.boosting)
    }

    @Test
    fun brakeFromStandstillEngagesReverseAndThrottleReturnsToFirst() {
        val car = CarDynamics(CarSpec.GT3)
        drive(car, 0.6f, brake = 1f)
        assertEquals("brake on the grid selects reverse", -1, car.gear)
        // In reverse the brake pedal is the accelerator.
        drive(car, 2f, brake = 1f)
        assertTrue("reverse speed ${car.speed}", car.speed < -1f)
        assertEquals("R", car.gearLabel)
        // Throttle always means forward again.
        drive(car, 4f, throttle = 1f)
        assertEquals(1, car.gear)
        assertTrue("forward speed ${car.speed}", car.speed > 5f)
    }

    @Test
    fun telemetryIsDashReady() {
        val car = CarDynamics(CarSpec.GT3)
        drive(car, 3f, throttle = 1f)
        val telemetry = car.telemetry
        assertTrue(telemetry.speedKph > 40f)
        assertTrue(telemetry.rpmFraction in 0.05f..1f)
        assertTrue(telemetry.gearLabel != "N")
        assertTrue(telemetry.nitro in 0f..1f)
    }

    @Test
    fun resetRestoresTheGridState() {
        val car = CarDynamics(CarSpec.GT3)
        drive(car, 6f, throttle = 1f, steer = 0.5f)
        car.reset(Vec3(10f, 0.5f, -20f), 1.2f, resetNitro = true)
        assertEquals(0f, car.speed, 0.0001f)
        assertEquals(1, car.gear)
        assertEquals(CarSpec.GT3.idleRpm, car.rpm, 1f)
        assertEquals(10f, car.position.x, 0.0001f)
        assertEquals(1.2f, car.heading, 0.0001f)
    }
}
