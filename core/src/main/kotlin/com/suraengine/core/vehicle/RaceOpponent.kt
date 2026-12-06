package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A rival car that races the centreline. Opponents are deliberate "pace cars": they hold a lane
 * offset, brake for the tightest corners and never collide with the player. That is honest — the
 * HUD shows their real positions, but they are not full physics-driven AI (see
 * docs/LIMITATIONS_AND_ROADMAP.md).
 */
class RaceOpponent(
    val name: String,
    val livery: String,
    /** Average speed in m/s along the racing line. */
    val paceMs: Float,
    /** Lateral offset from the centreline in metres (+ = right of the racing direction). */
    val laneOffsetM: Float,
    startProgress: Float = 0f,
    startLap: Int = 0,
) {
    private val gridProgress: Float = startProgress
    private val gridLap: Int = startLap

    var progress: Float = startProgress
        private set
    var lap: Int = startLap
        private set
    /** Current speed, tapers in corners. */
    var speedMs: Float = paceMs
        private set

    val racePositionValue: Float get() = lap + progress

    fun resetToStart() {
        progress = gridProgress
        lap = gridLap
        speedMs = 0f
    }

    fun advance(dtSeconds: Float, trackLengthM: Float, cornerFactor: Float) {
        if (dtSeconds <= 0f || trackLengthM <= 0f) return
        // Corners cost speed: the tighter the segment, the more the rival lifts.
        val targetSpeed = paceMs * (0.72f + 0.28f * cornerFactor)
        speedMs += (targetSpeed - speedMs) * (dtSeconds * 1.6f).coerceIn(0f, 1f)
        progress += speedMs * dtSeconds / trackLengthM
        while (progress >= 1f) {
            progress -= 1f
            lap++
        }
    }
}

/**
 * Moves rivals around a [RaceTrack] and ranks the field. Everything is deterministic, so the
 * standings can be asserted in tests.
 */
class OpponentField(
    val track: RaceTrack,
    opponents: List<RaceOpponent> = defaultField(),
) {
    val opponents: MutableList<RaceOpponent> = opponents.toMutableList()
    private val length: Float = track.totalLengthMeters()

    fun update(dtSeconds: Float) {
        for (opponent in opponents) {
            val sample = samplePose(opponent)
            val segment = sample.first
            val cornerFactor = cornerTightness(segment)
            opponent.advance(dtSeconds, length, cornerFactor)
        }
    }

    /** Segment index + world pose of an opponent, honouring its lane offset. */
    fun samplePose(opponent: RaceOpponent): Triple<Int, Vec3, Float> {
        val distance = opponent.progress * length
        var travelled = 0f
        val path = track.path
        for (i in path.indices) {
            val a = path[i]
            val b = path[(i + 1) % path.size]
            val segmentLength = hypot(b.x - a.x, b.z - a.z)
            if (travelled + segmentLength >= distance || i == path.lastIndex) {
                val t = ((distance - travelled) / segmentLength.coerceAtLeast(0.001f)).coerceIn(0f, 1f)
                val dx = b.x - a.x
                val dz = b.z - a.z
                val heading = headingToward(Vec3(dx, 0f, dz))
                // right vector of the racing direction
                val rx = cos(heading)
                val rz = -sin(heading)
                val x = a.x + dx * t + rx * opponent.laneOffsetM
                val z = a.z + dz * t + rz * opponent.laneOffsetM
                return Triple(i, Vec3(x, 0f, z), heading)
            }
            travelled += segmentLength
        }
        return Triple(0, path[0], 0f)
    }

    /** 0 (hairpin) .. 1 (straight) for a segment. */
    fun cornerTightness(segmentIndex: Int): Float {
        val path = track.path
        val a = path[(segmentIndex - 1 + path.size) % path.size]
        val b = path[segmentIndex]
        val c = path[(segmentIndex + 1) % path.size]
        val ux = b.x - a.x
        val uz = b.z - a.z
        val vx = c.x - b.x
        val vz = c.z - b.z
        val uLen = hypot(ux, uz).coerceAtLeast(0.001f)
        val vLen = hypot(vx, vz).coerceAtLeast(0.001f)
        val cosAngle = ((ux * vx + uz * vz) / (uLen * vLen)).coerceIn(-1f, 1f)
        return ((cosAngle + 1f) * 0.5f).coerceIn(0f, 1f)
    }

    /** 1-based player position given the player's own lap + progress. */
    fun playerPosition(playerLap: Int, playerProgress: Float): Int {
        val playerValue = (playerLap - 1) + playerProgress
        return 1 + opponents.count { it.racePositionValue > playerValue }
    }

    /** Nudges rivals back onto the grid at the start of a fresh race. */
    fun reset() {
        opponents.forEach { it.resetToStart() }
    }

    companion object {
        fun defaultField(): List<RaceOpponent> = listOf(
            // lap = -1 with progress just under 1.0 means "on the grid, just behind the line",
            // so the player starts ahead of them on the same lap.
            RaceOpponent("Vex", "#35E7FF", paceMs = 34f, laneOffsetM = -2.2f, startProgress = 0.988f, startLap = -1),
            RaceOpponent("Nova", "#FF2EC4", paceMs = 32f, laneOffsetM = 2.4f, startProgress = 0.978f, startLap = -1),
            RaceOpponent("Rook", "#FFC63A", paceMs = 30f, laneOffsetM = 0f, startProgress = 0.968f, startLap = -1),
        )
    }
}
