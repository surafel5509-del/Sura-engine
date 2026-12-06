package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class RaceSessionTest {
    private val dt = 0.02f

    private fun tick(session: RaceSession, seconds: Float, at: Vec3 = Vec3(0f, 0f, 60f), forward: Vec3 = Vec3(0f, 0f, -1f), speed: Float = 0f) {
        var elapsed = 0f
        while (elapsed < seconds) {
            session.update(dt, at, forward, speed)
            elapsed += dt
        }
    }

    /** Drives the car through every gate of a lap by teleporting onto each gate in order. */
    private fun completeLap(session: RaceSession) {
        val track = session.track
        for (i in 1 until track.gates.size) {
            val gate = track.gates[i]
            val heading = track.headingAtGate(i)
            session.update(dt, gate.position, forwardFromHeading(heading), 30f)
        }
        val finish = track.gates[0]
        session.update(dt, finish.position, forwardFromHeading(track.headingAtGate(0)), 30f)
    }

    @Test
    fun countdownGoesGreenAndStartsTheClock() {
        val session = RaceSession(RaceTrack.cityCircuit())
        assertEquals(RaceState.COUNTDOWN, session.state)
        val events = ArrayList<RaceEvent>()
        var elapsed = 0f
        while (elapsed < 3.2f) {
            events += session.update(dt, Vec3(0f, 0f, 66f), Vec3(0f, 0f, -1f), 0f)
            elapsed += dt
        }
        assertEquals(RaceState.RACING, session.state)
        assertTrue("GO! banner should fire", events.any { it.message == "GO!" && it.banner })
        assertTrue(session.totalTimeMs > 0L)
    }

    @Test
    fun gatesMustBePassedInOrderToCountALap() {
        val session = RaceSession(RaceTrack.cityCircuit())
        tick(session, 3.1f)
        val gateCount = session.track.gates.size

        // Skipping ahead to gate 4 must not advance anything.
        val ahead = session.track.gates[4]
        session.update(dt, ahead.position, Vec3(0f, 0f, -1f), 30f)
        assertEquals(1, session.nextGateIndex)
        assertEquals(1, session.currentLap)

        completeLap(session)
        assertEquals("first lap should be recorded", 1, session.lapTimes.size)
        assertEquals(gateCount - 1, session.track.gates.lastIndex)
        assertTrue(session.bestLapMs > 0L)
        assertEquals(2, session.currentLap)
    }

    @Test
    fun raceFinishesAfterTheConfiguredLapsAndPaysOut() {
        val session = RaceSession(RaceTrack.cityCircuit(), RaceMode.SPRINT)
        tick(session, 3.1f)
        repeat(RaceMode.SPRINT.laps) { completeLap(session) }
        assertEquals(RaceState.FINISHED, session.state)
        assertEquals(RaceMode.SPRINT.laps, session.lapTimes.size)
        assertTrue("credits ${session.progress.credits}", session.progress.credits > 2500)
        assertEquals(1, session.progress.racesFinished)
        assertTrue(session.hud(CarDynamics(CarSpec.GT3).telemetry).statusText.contains("FINISHED"))
    }

    @Test
    fun offTrackAndWrongWayAreReported() {
        val session = RaceSession(RaceTrack.cityCircuit())
        tick(session, 3.1f)
        session.update(dt, Vec3(800f, 0f, 800f), Vec3(0f, 0f, -1f), 20f)
        assertTrue(session.offTrack)

        val onTrack = Vec3(0f, 0f, 20f)
        var elapsed = 0f
        while (elapsed < 1.6f) {
            session.update(dt, onTrack, Vec3(0f, 0f, 1f), 15f)
            elapsed += dt
        }
        assertTrue("wrong-way should latch", session.wrongWay)
    }

    @Test
    fun gridAndRespawnPosesPointDownTheTrack() {
        val session = RaceSession(RaceTrack.cityCircuit())
        val (grid, gridHeading) = session.gridPose()
        assertTrue("grid should sit behind the line", grid.z > 60f)
        assertEquals(session.track.headingAtGate(0), gridHeading, 0.001f)
        assertTrue(session.track.isOnTrack(grid, tolerance = 12f))

        tick(session, 3.1f)
        // Gates only count in order, so take checkpoint 1 on the way to checkpoint 2.
        val gate1 = session.track.gates[1]
        session.update(dt, gate1.position, forwardFromHeading(session.track.headingAtGate(1)), 30f)
        val gate2 = session.track.gates[2]
        session.update(dt, gate2.position, forwardFromHeading(session.track.headingAtGate(2)), 30f)
        val (respawn, heading) = session.respawnPose()
        assertEquals(session.track.headingAtGate(2), heading, 0.001f)
        assertTrue(session.track.gates[2].position.distanceTo(respawn) < 6f)
    }

    @Test
    fun minimapAndProgressFollowTheCircuit() {
        val track = RaceTrack.cityCircuit()
        val points = track.normalisedPoints()
        assertEquals(track.path.size, points.size)
        assertTrue(points.all { it.first in 0f..1f && it.second in 0f..1f })

        val start = track.progressAt(track.path[0])
        val middle = track.progressAt(track.path[5])
        assertTrue(middle > start)
        assertTrue("track length ${track.totalLengthMeters()}", track.totalLengthMeters() > 600f)
        assertTrue(track.isOnTrack(track.path[3]))
        assertFalse(track.isOnTrack(Vec3(900f, 0f, 0f)))
        assertEquals(SurfaceType.ASPHALT, track.surfaceAt(track.path[3]))
        // 14 m to the outside of the corner: past the curb, on the grass.
        val corner = track.path[3]
        val grass = Vec3(corner.x - 0.85f, 0f, corner.z + 13.98f)
        assertEquals("distance ${track.distanceToCentreline(grass)}", SurfaceType.GRASS, track.surfaceAt(grass))
    }

    @Test
    fun hudCarriesDashAndCareerData() {
        val car = CarDynamics(CarSpec.GT3)
        repeat(240) { car.step(1f / 120f, 1f, 0f, 0f) }
        val session = RaceSession(RaceTrack.cityCircuit(), RaceMode.CIRCUIT, RaceProgress(credits = 9000, xp = 3100))
        val hud = session.hud(car.telemetry, car.position)
        assertTrue(hud.telemetry.speedKph > 30f)
        assertEquals(9000, hud.credits)
        assertEquals(3, hud.level)
        assertEquals("CIRCUIT", hud.modeLabel)
        assertEquals(session.track.path.size, hud.minimap.size)
        assertTrue(hud.playerPoint.first in 0f..1f)
        assertNotNull(hud.statusText)
    }

    @Test
    fun timeFormattingIsMillisecondAccurate() {
        assertEquals("0:00.000", RaceSession.formatTime(0L))
        assertEquals("0:59.999", RaceSession.formatTime(59_999L))
        assertEquals("1:23.456", RaceSession.formatTime(83_456L))
        assertEquals("10:00.000", RaceSession.formatTime(600_000L))
    }

    @Test
    fun progressStoreRoundTripsAndSurvivesCorruption() {
        val dir = Files.createTempDirectory("apex-save")
        try {
            val store = RaceProgressStore(dir)
            val saved = RaceProgress(credits = 12345, xp = 4700, bestLapMs = 83_456L, bestTotalMs = 250_000L, racesFinished = 7, lapsDriven = 21, driftScore = 990)
            assertTrue(store.save(saved))
            val loaded = RaceProgressStore(dir).load()
            assertEquals(saved, loaded)

            Files.write(dir.resolve(RaceProgressStore.FILE), "{not json".toByteArray(StandardCharsets.UTF_8))
            val fallback = RaceProgressStore(dir)
            assertEquals(RaceProgress(), fallback.load())
            assertNotNull("corruption must be reported", fallback.loadResult)
        } finally {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun trackDefinitionReaderPrefersAuthoredGatesAndFallsBackHonestly() {
        val blank = Scene()
        val fallback = TrackDefinitionReader(blank)
        val fallbackTrack = fallback.read()
        assertTrue(fallback.source.contains("bundled"))
        assertEquals(RaceTrack.cityCircuit().gates.size, fallbackTrack.gates.size)

        val scene = Scene()
        scene.createObject(name = "StartFinish", position = Vec3(0f, 0f, 80f))
        for (i in 1..5) {
            scene.createObject(
                name = "Checkpoint_$i",
                position = Vec3(i * 40f, 0f, 80f - i * 30f),
            )
        }
        val reader = TrackDefinitionReader(scene)
        val track = reader.read()
        assertEquals(6, track.gates.size)
        assertEquals(6, track.path.size)
        assertTrue(reader.source.contains("scene gates"))
        assertTrue(track.totalLengthMeters() > 100f)
    }

    @Test
    fun rivalsFollowTheRacingLineAndProduceStandings() {
        val track = RaceTrack.cityCircuit()
        val field = OpponentField(track)
        assertEquals(3, field.opponents.size)
        // The player starts on the grid ahead of all three rivals.
        assertEquals(1, field.playerPosition(1, 0.02f))

        for (opponent in field.opponents) {
            val (_, pose, _) = field.samplePose(opponent)
            assertTrue(
                "rival ${opponent.name} is ${track.distanceToCentreline(pose)} m off the line",
                track.distanceToCentreline(pose) < 4f,
            )
        }

        val first = field.opponents.first()
        val startProgress = first.progress
        repeat(600) { field.update(1f / 60f) }
        assertNotEquals(startProgress, first.progress)
        // 10 s of racing carries the grid across the line onto lap 0, and past a parked player.
        assertEquals(0, first.lap)
        assertEquals(4, field.playerPosition(1, 0.02f))

        // A single rival half a lap up the road puts the player second.
        val solo = OpponentField(
            track,
            listOf(RaceOpponent("Lead", "#FFFFFF", paceMs = 40f, laneOffsetM = 0f, startProgress = 0.5f, startLap = 0)),
        )
        assertEquals(2, solo.playerPosition(1, 0.2f))

        field.reset()
        assertEquals(1, field.playerPosition(1, 0.02f))
    }

    @Test
    fun modesRotateForTheGarageMenu() {
        assertEquals(RaceMode.SPRINT, RaceMode.CIRCUIT.next())
        assertEquals(RaceMode.TIME_ATTACK, RaceMode.SPRINT.next())
        assertEquals(RaceMode.CIRCUIT, RaceMode.TIME_ATTACK.next())
        assertEquals(3, RaceMode.CIRCUIT.laps)
    }
}
