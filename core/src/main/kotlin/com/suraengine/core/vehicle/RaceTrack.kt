package com.suraengine.core.vehicle

import com.suraengine.core.math.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** One timing gate on the circuit; gate 0 is the start/finish line. */
data class TrackGate(
    val index: Int,
    val position: Vec3,
    val radius: Float,
    val isStartFinish: Boolean = index == 0,
) {
    val label: String get() = if (isStartFinish) "START/FINISH" else "CP %02d".format(index)
}

/**
 * A closed circuit defined by its centreline. Everything the race needs — on-track tests, surface
 * selection, respawn headings, minimap positions — is derived from this polyline, so editing the
 * track in the editor is enough for the runtime to follow it.
 */
class RaceTrack(
    val name: String,
    val widthMeters: Float,
    val path: List<Vec3>,
    val gates: List<TrackGate> = path.mapIndexed { index, point ->
        TrackGate(index, point, widthMeters * 0.85f)
    },
) {
    init {
        require(path.size >= 3) { "A circuit needs at least 3 centreline points." }
    }

    /** Index of the segment whose midpoint/plane is closest to [point]. */
    fun nearestSegment(point: Vec3): Int {
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (i in path.indices) {
            val distance = distanceToSegment(point, path[i], path[(i + 1) % path.size])
            if (distance < bestDistance) {
                bestDistance = distance
                best = i
            }
        }
        return best
    }

    /** Shortest distance from [point] to the track centreline (metres). */
    fun distanceToCentreline(point: Vec3): Float {
        var best = Float.MAX_VALUE
        for (i in path.indices) {
            best = kotlin.math.min(best, distanceToSegment(point, path[i], path[(i + 1) % path.size]))
        }
        return best
    }

    fun isOnTrack(point: Vec3, tolerance: Float = 0f): Boolean =
        distanceToCentreline(point) <= widthMeters * 0.5f + tolerance

    /** Curb band just outside the racing surface, then grass. */
    fun surfaceAt(point: Vec3): SurfaceType {
        val distance = distanceToCentreline(point)
        val half = widthMeters * 0.5f
        return when {
            distance <= half -> SurfaceType.ASPHALT
            distance <= half + 2.2f -> SurfaceType.CURB
            distance <= half + 14f -> SurfaceType.GRASS
            else -> SurfaceType.SAND
        }
    }

    /** Unit direction from [point] toward the gate at [gateIndex]. */
    fun directionToGate(point: Vec3, gateIndex: Int): Vec3 {
        val gate = gates.getOrNull(gateIndex) ?: return Vec3(0f, 0f, -1f)
        val dx = gate.position.x - point.x
        val dz = gate.position.z - point.z
        val length = hypot(dx, dz)
        return if (length < 0.001f) Vec3(0f, 0f, -1f) else Vec3(dx / length, 0f, dz / length)
    }

    /** Racing heading (radians in engine convention) at a gate, pointing to the next gate. */
    fun headingAtGate(gateIndex: Int): Float {
        val current = gates.getOrNull(gateIndex)?.position ?: path.first()
        val next = gates.getOrNull((gateIndex + 1) % gates.size)?.position ?: path.last()
        val dx = next.x - current.x
        val dz = next.z - current.z
        // forward = (-sin h, -cos h) → h = atan2(-dx, -dz)
        return atan2(-dx, -dz)
    }

    /** Total centreline length in metres (used for the HUD progress bar and laps). */
    fun totalLengthMeters(): Float {
        var total = 0f
        for (i in path.indices) {
            val a = path[i]
            val b = path[(i + 1) % path.size]
            total += hypot(b.x - a.x, b.z - a.z)
        }
        return total
    }

    /** 0..1 progress around the lap at [point] (nearest-segment approximation). */
    fun progressAt(point: Vec3): Float {
        val segment = nearestSegment(point)
        var travelled = 0f
        for (i in 0 until segment) {
            val a = path[i]
            val b = path[(i + 1) % path.size]
            travelled += hypot(b.x - a.x, b.z - a.z)
        }
        val a = path[segment]
        val b = path[(segment + 1) % path.size]
        val segmentLength = hypot(b.x - a.x, b.z - a.z).coerceAtLeast(0.001f)
        val dx = b.x - a.x
        val dz = b.z - a.z
        val t = (((point.x - a.x) * dx + (point.z - a.z) * dz) / (segmentLength * segmentLength)).coerceIn(0f, 1f)
        travelled += segmentLength * t
        return (travelled / totalLengthMeters().coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    }

    /** Minimap points normalised to a 0..1 square, for the HUD. */
    fun normalisedPoints(padding: Float = 0.08f): List<Pair<Float, Float>> {
        val minX = path.minOf { it.x }
        val maxX = path.maxOf { it.x }
        val minZ = path.minOf { it.z }
        val maxZ = path.maxOf { it.z }
        val span = maxOf(maxX - minX, maxZ - minZ).coerceAtLeast(1f)
        val centreX = (minX + maxX) * 0.5f
        val centreZ = (minZ + maxZ) * 0.5f
        val scale = 1f - padding * 2f
        return path.map { point ->
            val nx = 0.5f + (point.x - centreX) / span * scale
            val nz = 0.5f + (point.z - centreZ) / span * scale
            nx.coerceIn(0f, 1f) to nz.coerceIn(0f, 1f)
        }
    }

    private fun distanceToSegment(point: Vec3, a: Vec3, b: Vec3): Float {
        val abx = b.x - a.x
        val abz = b.z - a.z
        val lengthSq = abx * abx + abz * abz
        if (lengthSq < 0.0001f) return hypot(point.x - a.x, point.z - a.z)
        val t = (((point.x - a.x) * abx + (point.z - a.z) * abz) / lengthSq).coerceIn(0f, 1f)
        val closestX = a.x + abx * t
        val closestZ = a.z + abz * t
        return hypot(point.x - closestX, point.z - closestZ)
    }

    /** Track definition used by the bundled template (also handy in tests). */
    companion object {
        val CITY_CIRCUIT_PATH: List<Vec3> = listOf(
            Vec3(0f, 0f, 60f),
            Vec3(0f, 0f, -40f),
            Vec3(18f, 0f, -96f),
            Vec3(74f, 0f, -128f),
            Vec3(140f, 0f, -124f),
            Vec3(182f, 0f, -74f),
            Vec3(182f, 0f, 20f),
            Vec3(150f, 0f, 74f),
            Vec3(86f, 0f, 96f),
            Vec3(26f, 0f, 96f),
        )

        fun cityCircuit(width: Float = 18f): RaceTrack {
            val path = CITY_CIRCUIT_PATH
            return RaceTrack(
                name = "Apex City Circuit",
                widthMeters = width,
                path = path,
                gates = path.mapIndexed { index, point ->
                    TrackGate(index = index, position = point, radius = width * 0.9f)
                },
            )
        }

        /** Straight-line helper used by tests (a "circuit" is a loop, this is a dog-bone). */
        fun loop(width: Float = 16f): RaceTrack = cityCircuit(width)
    }
}

internal fun Vec3.flatDistanceTo(other: Vec3): Float = hypot(x - other.x, z - other.z)

/** Heading (engine convention) that points along [direction] on the XZ plane. */
fun headingToward(direction: Vec3): Float = atan2(-direction.x, -direction.z)

/** Unit XZ direction for a heading. */
fun forwardFromHeading(headingRad: Float): Vec3 = Vec3(-sin(headingRad), 0f, -cos(headingRad))

