package com.suraengine.core

import com.suraengine.core.game.driving.DayNightCycle
import com.suraengine.core.game.driving.DrivingSession
import com.suraengine.core.game.driving.DrivingWorld
import com.suraengine.core.game.driving.GarageSystem
import com.suraengine.core.game.driving.MissionRunner
import com.suraengine.core.game.driving.MissionStatus
import com.suraengine.core.game.driving.SurfaceType
import com.suraengine.core.game.driving.UpgradePart
import com.suraengine.core.game.driving.VehicleInput
import com.suraengine.core.game.driving.VehicleSimulator
import com.suraengine.core.game.driving.VehicleSpec
import com.suraengine.core.game.driving.WeatherSystem
import com.suraengine.core.game.driving.WeatherKind
import com.suraengine.core.math.Vec3
import com.suraengine.core.world.OpenWorldGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingGameTest {

    private val dt = 1f / 60f

    private fun run(sim: VehicleSimulator, seconds: Float, input: VehicleInput, surface: SurfaceType = SurfaceType.ASPHALT) {
        val steps = (seconds / dt).toInt()
        repeat(steps) { sim.step(dt, input, surface) }
    }

    @Test
    fun carAcceleratesBrakesAndShiftsUp() {
        val sim = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        run(sim, 4f, VehicleInput(throttle = 1f))
        assertTrue(sim.state.speedMs > 12f)
        assertTrue(sim.state.gear >= 2)             // auto gearbox has shifted
        assertTrue(sim.state.engineRpm > 900f)
        assertTrue(sim.state.position.z < -5f)      // drove forward (-Z)

        val before = sim.state.speedMs
        run(sim, 1.5f, VehicleInput(brake = 1f))
        assertTrue(sim.state.speedMs < before)
        assertTrue(sim.state.braking)
    }

    @Test
    fun surfaceAndWeatherChangeGrip() {
        val asphalt = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        val sand = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        run(asphalt, 3f, VehicleInput(throttle = 1f), SurfaceType.ASPHALT)
        run(sand, 3f, VehicleInput(throttle = 1f), SurfaceType.SAND)
        assertTrue(asphalt.state.speedMs > sand.state.speedMs)

        val wet = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        repeat((3f / dt).toInt()) { wet.step(dt, VehicleInput(throttle = 1f), SurfaceType.ASPHALT, wetness = 0.8f) }
        assertTrue(wet.state.speedMs < asphalt.state.speedMs)
    }

    @Test
    fun handbrakeCreatesDriftAndScrubsSpeed() {
        val sim = VehicleSimulator(VehicleSpec.byId("vega_x"))
        run(sim, 3f, VehicleInput(throttle = 1f))
        val entrySpeed = sim.state.speedMs
        repeat(40) { sim.step(dt, VehicleInput(throttle = 0.4f, steer = 0.9f, handbrake = true)) }
        assertTrue(sim.state.driftAngleRad > 0.02f)
        assertTrue(sim.state.wheelSlip > 0.1f)
        assertTrue(sim.state.speedMs < entrySpeed)
    }

    @Test
    fun fuelBurnAndDamageAffectPerformance() {
        val sim = VehicleSimulator(VehicleSpec.byId("civic_style"))
        run(sim, 5f, VehicleInput(throttle = 1f))
        assertTrue(sim.state.fuelLitres < VehicleSpec.byId("civic_style").fuelCapacityLitres)

        sim.state.fuelLitres = 0f
        val speedAtEmpty = sim.state.speedMs
        run(sim, 2f, VehicleInput(throttle = 1f))
        assertTrue(sim.state.speedMs <= speedAtEmpty + 0.01f)

        val damaged = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        damaged.applyImpact(28f)
        assertTrue(damaged.state.damage > 0.3f)
        val healthy = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        run(healthy, 3f, VehicleInput(throttle = 1f))
        run(damaged, 3f, VehicleInput(throttle = 1f))
        assertTrue(damaged.state.speedMs < healthy.state.speedMs)
    }

    @Test
    fun manualGearboxAndTopSpeedAreBounded() {
        val sim = VehicleSimulator(VehicleSpec.byId("apex_gt"), automaticTransmission = false)
        run(sim, 1f, VehicleInput(throttle = 1f))
        val firstGear = sim.state.gear
        sim.step(dt, VehicleInput(shiftUp = true))
        assertTrue(sim.state.gear > firstGear)

        val long = VehicleSimulator(VehicleSpec.byId("apex_gt"))
        run(long, 120f, VehicleInput(throttle = 1f))
        assertTrue(long.state.speedKph <= long.spec.estimatedTopSpeedKph + 5f)
        assertFalse(long.state.speedMs.isNaN())
        assertTrue(VehicleSpec.CATALOGUE.map { it.estimatedTopSpeedKph }.distinct().size >= 3)
    }

    @Test
    fun garagePurchaseUpgradePaintAndPersistence() {
        val garage = GarageSystem(cash = 20_000)
        assertTrue(garage.owns(VehicleSpec.starter().id))
        assertTrue(garage.purchase("ridge_suv"))
        assertTrue(garage.owns("ridge_suv"))
        assertEquals("ridge_suv", garage.activeVehicleId)
        assertTrue(garage.cash < 20_000)

        assertTrue(garage.upgrade("ridge_suv", UpgradePart.ENGINE))
        assertEquals(1, garage.upgradeFor("ridge_suv").engineLevel)

        garage.paint("ridge_suv", "#00AAFF")
        assertTrue(garage.toJson().contains("#00AAFF"))

        val restored = GarageSystem.fromJson(garage.toJson())
        assertEquals(garage.cash, restored.cash)
        assertTrue(restored.owns("ridge_suv"))
        assertEquals("#00AAFF", restored.paintFor("ridge_suv"))
        assertEquals(1, restored.upgradeFor("ridge_suv").engineLevel)
    }

    @Test
    fun missionsRunCheckpointsAndPayOut() {
        val world = DrivingWorld()
        val mission = world.missions.first { it.type.name == "CHECKPOINT_RACE" }
        val runner = MissionRunner(mission)
        runner.start()
        assertEquals(MissionStatus.RUNNING, runner.status)

        var reward = 0
        for (gate in mission.checkpoints) {
            reward += runner.update(0.5f, gate, 20f, false)
        }
        assertEquals(MissionStatus.COMPLETED, runner.status)
        assertEquals(mission.rewardCash, reward)

        val timedOut = MissionRunner(mission)
        timedOut.start()
        timedOut.update(mission.timeLimitSeconds + 1f, Vec3(500f, 0f, 500f), 0f, false)
        assertEquals(MissionStatus.FAILED, timedOut.status)
    }

    @Test
    fun dayNightWeatherAndTrafficAdvance() {
        val clock = DayNightCycle(hour = 8f, timeScale = 600f)
        clock.advance(60f)
        assertTrue(clock.hour > 8f)
        assertTrue(clock.ambientFactor > 0f)
        clock.hour = 23f
        assertTrue(clock.isNight)
        assertEquals("NIGHT_STARFIELD", clock.skyPresetName)

        val weather = WeatherSystem(WeatherKind.RAIN)
        repeat(120) { weather.advance(dt) }
        assertTrue(weather.gripModifier in 0.55f..1f)
        assertTrue(weather.visibilityM > 0f)

        val session = DrivingSession(garage = GarageSystem(), world = DrivingWorld())
        assertTrue(session.traffic.cars.isNotEmpty())
        val startDistance = session.traffic.cars.first().distance
        repeat(120) { session.step(dt, VehicleInput(throttle = 0.5f)) }
        assertTrue(session.traffic.cars.first().distance != startDistance)
        assertTrue(session.simulator.state.speedMs > 1f)
    }

    @Test
    fun sessionProducesHudAndTracksProgress() {
        val session = DrivingSession(world = DrivingWorld())
        repeat(180) { session.step(dt, VehicleInput(throttle = 1f, steer = 0.2f)) }
        val hud = session.hudText()
        assertTrue(hud.contains("km/h"))
        assertTrue(hud.contains("GEAR"))
        assertTrue(hud.contains("FUEL"))
        assertTrue(hud.contains("CASH"))
        assertTrue(session.startMission())
        repeat(60) { session.step(dt, VehicleInput(throttle = 0.6f)) }
        assertTrue(session.missionRunner!!.status == MissionStatus.RUNNING)
    }

    @Test
    fun openWorldGeneratorBuildsDeterministicWorld() {
        val a = OpenWorldGenerator.generate(seed = 99)
        val b = OpenWorldGenerator.generate(seed = 99)
        assertEquals(a.size, b.size)
        assertEquals(a.map { it.name }, b.map { it.name })
        assertTrue(a.size > 200)

        val tags = a.flatMap { it.tags }.toSet()
        assertTrue(tags.containsAll(listOf("road", "city", "forest", "desert", "beach", "gas_station", "streetlight")))
        assertTrue(a.count { it.tags.contains("tree") } > 100)
        assertTrue(a.any { it.tags.contains("bridge") })
        assertTrue(a.any { it.tags.contains("tunnel") })

        val other = OpenWorldGenerator.generate(seed = 100)
        assertTrue(a.map { it.position.x } != other.map { it.position.x })
    }
}
