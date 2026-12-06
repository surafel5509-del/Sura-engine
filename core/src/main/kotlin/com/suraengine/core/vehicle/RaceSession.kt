package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import java.util.Locale

/** What the car is doing right now, as far as race logic is concerned. */
enum class RaceState { COUNTDOWN, RACING, FINISHED }

/** Game modes offered by Apex Drift. */
enum class RaceMode(val label: String, val laps: Int, val countdownSeconds: Float) {
    CIRCUIT("CIRCUIT", 3, 3f),
    SPRINT("SPRINT", 2, 3f),
    TIME_ATTACK("TIME ATTACK", 1, 2f),
    ;

    fun next(): RaceMode = entries[(ordinal + 1) % entries.size]
}

/** Persistent career values, saved between sessions by [RaceProgressStore]. */
data class RaceProgress(
    val credits: Int = 2500,
    val xp: Int = 0,
    val bestLapMs: Long = 0L,
    val bestTotalMs: Long = 0L,
    val racesFinished: Int = 0,
    val lapsDriven: Int = 0,
    val driftScore: Int = 0,
) {
    val level: Int get() = 1 + xp / 1500
    val levelProgress: Float get() = (xp % 1500) / 1500f
}

/** Everything Scene2D needs to paint the racing HUD. */
data class RaceHudState(
    val modeLabel: String,
    val lap: Int,
    val totalLaps: Int,
    val nextGateLabel: String,
    val lapTimeText: String,
    val bestLapText: String,
    val lastLapText: String,
    val totalTimeText: String,
    val credits: Int,
    val level: Int,
    val levelProgress: Float,
    val statusText: String,
    val countdown: Int,
    val offTrack: Boolean,
    val wrongWay: Boolean,
    val drifting: Boolean,
    val driftScore: Int,
    val progress: Float,
    val minimap: List<Pair<Float, Float>>,
    val playerPoint: Pair<Float, Float>,
    val telemetry: CarTelemetry,
    val position: Int = 1,
    val carCount: Int = 4,
)

/** One-line summary of an on-track event, surfaced by the HUD. */
data class RaceEvent(val message: String, val banner: Boolean = false)

/**
 * Lap counting, timing, drift scoring, respawn placement and rewards for one race.
 *
 * The session is deliberately scene-free: it consumes the car position/forward vector and produces
 * [RaceEvent]s plus HUD state, so it can be unit tested and reused by the runtime.
 */
class RaceSession(
    val track: RaceTrack,
    var mode: RaceMode = RaceMode.CIRCUIT,
    var progress: RaceProgress = RaceProgress(),
) {
    var state: RaceState = RaceState.COUNTDOWN
        private set
    var countdownRemaining: Float = mode.countdownSeconds
        private set
    var currentLap: Int = 1
        private set
    var nextGateIndex: Int = 1
        private set
    var lapTimeMs: Long = 0L
        private set
    var totalTimeMs: Long = 0L
        private set
    var bestLapMs: Long = progress.bestLapMs
        private set
    var lastLapMs: Long = 0L
        private set
    val lapTimes = ArrayList<Long>()
    var offTrack: Boolean = false
        private set
    var wrongWay: Boolean = false
        private set
    var driftScore: Int = 0
        private set
    var lastEvent: RaceEvent? = null
        private set

    /** Live standing, updated by the runtime once opponents are simulated. */
    var standingsPosition: Int = 1
    var standingsCarCount: Int = 4

    private var wrongWayTimer = 0f
    private var driftAccumulator = 0f
    private var lastLapCredits = 0
    private var finishCredits = 0

    val lapCount: Int get() = mode.laps
    val nextGate: TrackGate? get() = track.gates.getOrNull(nextGateIndex)
    val isFinished: Boolean get() = state == RaceState.FINISHED

    fun startCountdown() {
        state = RaceState.COUNTDOWN
        countdownRemaining = mode.countdownSeconds
        currentLap = 1
        nextGateIndex = 1
        lapTimeMs = 0L
        totalTimeMs = 0L
        lastLapMs = 0L
        lapTimes.clear()
        driftScore = 0
        offTrack = false
        wrongWay = false
        lastEvent = null
    }

    fun changeMode(newMode: RaceMode) {
        mode = newMode
        startCountdown()
    }

    fun restart() = startCountdown()

    /** Grid transform: 4 m behind the start line, facing gate 1. */
    fun gridPose(): Pair<Vec3, Float> {
        if (track.gates.isEmpty()) return track.path.first() to 0f
        val start = track.gates.first().position
        val heading = track.headingAtGate(0)
        val forward = forwardFromHeading(heading)
        return Vec3(start.x - forward.x * 6f, start.y, start.z - forward.z * 6f) to heading
    }

    /** Where to drop the car after a respawn: the gate just passed, facing the next one. */
    fun respawnPose(): Pair<Vec3, Float> {
        if (track.gates.isEmpty()) return track.path.first() to 0f
        val passedIndex = (nextGateIndex - 1 + track.gates.size) % track.gates.size
        val gate = track.gates[passedIndex]
        val heading = track.headingAtGate(passedIndex)
        val forward = forwardFromHeading(heading)
        return Vec3(gate.position.x + forward.x * 3f, gate.position.y, gate.position.z + forward.z * 3f) to heading
    }

    /**
     * Advances race logic.
     *
     * @param carPosition world position of the car
     * @param carForward  unit forward vector of the car
     * @param speedMs     signed speed, used to detect wrong-way driving and drifting
     */
    fun update(
        dtSeconds: Float,
        carPosition: Vec3,
        carForward: Vec3,
        speedMs: Float,
        slipAngleDegrees: Float = 0f,
    ): List<RaceEvent> {
        val events = ArrayList<RaceEvent>(2)
        if (dtSeconds <= 0f) return events
        val dt = dtSeconds.coerceAtMost(0.1f)

        if (state == RaceState.COUNTDOWN) {
            val before = kotlin.math.ceil(countdownRemaining.toDouble()).toInt()
            countdownRemaining = (countdownRemaining - dt).coerceAtLeast(0f)
            val after = kotlin.math.ceil(countdownRemaining.toDouble()).toInt()
            if (before != after && after > 0) events += RaceEvent("$after")
            if (countdownRemaining <= 0f) {
                state = RaceState.RACING
                events += RaceEvent("GO!", banner = true)
                lastEvent = events.last()
            }
            return events
        }
        if (state == RaceState.FINISHED) return events

        lapTimeMs += (dt * 1000f).toLong()
        totalTimeMs += (dt * 1000f).toLong()

        offTrack = !track.isOnTrack(carPosition)

        // Wrong-way detection: pointing away from the next gate while moving.
        val direction = track.directionToGate(carPosition, nextGateIndex)
        val facing = carForward.x * direction.x + carForward.z * direction.z
        if (facing < -0.25f && speedMs > 3f) {
            wrongWayTimer += dt
        } else {
            wrongWayTimer = 0f
        }
        val wasWrongWay = wrongWay
        wrongWay = wrongWayTimer > 1.2f
        if (wrongWay && !wasWrongWay) events += RaceEvent("WRONG WAY", banner = true)

        // Gates.
        val gate = track.gates.getOrNull(nextGateIndex)
        if (gate != null) {
            val distance = carPosition.flatDistanceTo(gate.position)
            if (distance <= gate.radius) {
                if (gate.index == 0) {
                    completeLap(events)
                } else {
                    events += RaceEvent("CHECKPOINT ${gate.index}", banner = false)
                    nextGateIndex = (gate.index + 1) % track.gates.size
                    driftScore += 10
                }
            }
        }

        // Drift scoring: holding a real slip angle at speed pays out.
        val sliding = kotlin.math.abs(slipAngleDegrees) > 7f && kotlin.math.abs(speedMs) > 8f
        if (sliding) {
            driftAccumulator += dt
            if (driftAccumulator > 0.4f) {
                driftScore += (dt * kotlin.math.abs(speedMs) * kotlin.math.abs(slipAngleDegrees) * 0.35f).toInt()
            }
        } else {
            driftAccumulator = 0f
        }

        if (events.isNotEmpty()) lastEvent = events.last()
        return events
    }

    private fun completeLap(events: MutableList<RaceEvent>) {
        lastLapMs = lapTimeMs.coerceAtLeast(1L)
        lapTimes += lastLapMs
        if (bestLapMs == 0L || lastLapMs < bestLapMs) {
            bestLapMs = lastLapMs
            lastLapCredits = 750
            events += RaceEvent("NEW BEST LAP ${formatTime(lastLapMs)}", banner = true)
        } else {
            lastLapCredits = 300
            events += RaceEvent("LAP ${formatTime(lastLapMs)}", banner = true)
        }
        if (!offTrack) {
            lastLapCredits += 150
            driftScore += 50
        }
        progress = progress.copy(
            credits = progress.credits + lastLapCredits,
            xp = progress.xp + 220,
            lapsDriven = progress.lapsDriven + 1,
            bestLapMs = bestLapMs,
        )
        lapTimeMs = 0L
        if (currentLap >= mode.laps) {
            state = RaceState.FINISHED
            val total = totalTimeMs
            finishCredits = computeFinishCredits(total)
            progress = progress.copy(
                credits = progress.credits + finishCredits,
                xp = progress.xp + 600,
                racesFinished = progress.racesFinished + 1,
                bestTotalMs = if (progress.bestTotalMs == 0L || total < progress.bestTotalMs) total else progress.bestTotalMs,
                driftScore = progress.driftScore + driftScore,
            )
            events += RaceEvent("RACE COMPLETE +$finishCredits CR", banner = true)
            nextGateIndex = 0
        } else {
            currentLap++
            nextGateIndex = 1
        }
    }

    private fun computeFinishCredits(totalMs: Long): Int {
        val reference = when (mode) {
            RaceMode.CIRCUIT -> 180_000L
            RaceMode.SPRINT -> 120_000L
            RaceMode.TIME_ATTACK -> 90_000L
        }
        val bonus = ((reference - totalMs).coerceAtLeast(0L) / 10L).toInt()
        return 1500 + bonus + (progress.level * 150)
    }

    fun hud(telemetry: CarTelemetry): RaceHudState {
        val status = when {
            state == RaceState.COUNTDOWN -> "GET READY"
            state == RaceState.FINISHED -> "FINISHED — PRESS R TO RACE AGAIN"
            wrongWay -> "WRONG WAY"
            offTrack -> "OFF TRACK"
            else -> "LAP ${currentLap}/${mode.laps}  •  NEXT ${nextGate?.label ?: "--"}"
        }
        val minimap = track.normalisedPoints()
        return RaceHudState(
            modeLabel = mode.label,
            lap = currentLap.coerceAtMost(mode.laps),
            totalLaps = mode.laps,
            nextGateLabel = nextGate?.label ?: "--",
            lapTimeText = formatTime(lapTimeMs),
            bestLapText = if (bestLapMs > 0L) formatTime(bestLapMs) else "--:--.---",
            lastLapText = if (lastLapMs > 0L) formatTime(lastLapMs) else "--:--.---",
            totalTimeText = formatTime(totalTimeMs),
            credits = progress.credits,
            level = progress.level,
            levelProgress = progress.levelProgress,
            statusText = status,
            countdown = kotlin.math.ceil(countdownRemaining.toDouble()).toInt(),
            offTrack = offTrack,
            wrongWay = wrongWay,
            drifting = telemetry.sliding,
            driftScore = driftScore,
            progress = 0f,
            minimap = minimap,
            playerPoint = 0.5f to 0.5f,
            telemetry = telemetry,
            position = standingsPosition,
            carCount = standingsCarCount,
        )
    }

    /** Same as [hud] but computes the player dot on the minimap from the live car position. */
    fun hud(telemetry: CarTelemetry, carPosition: Vec3): RaceHudState {
        val base = hud(telemetry)
        val minX = track.path.minOf { it.x }
        val maxX = track.path.maxOf { it.x }
        val minZ = track.path.minOf { it.z }
        val maxZ = track.path.maxOf { it.z }
        val span = maxOf(maxX - minX, maxZ - minZ).coerceAtLeast(1f)
        val nx = (0.5f + (carPosition.x - (minX + maxX) * 0.5f) / span * 0.84f).coerceIn(0f, 1f)
        val nz = (0.5f + (carPosition.z - (minZ + maxZ) * 0.5f) / span * 0.84f).coerceIn(0f, 1f)
        return base.copy(playerPoint = nx to nz, progress = track.progressAt(carPosition))
    }

    companion object {
        fun formatTime(ms: Long): String {
            if (ms <= 0L) return "0:00.000"
            val totalSeconds = ms / 1000.0
            val minutes = (totalSeconds / 60).toInt()
            val seconds = totalSeconds - minutes * 60
            return String.format(Locale.US, "%d:%06.3f", minutes, seconds)
        }
    }
}
