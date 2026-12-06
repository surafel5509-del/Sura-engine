package com.suraengine.core.world

import com.suraengine.core.math.Vec3
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Sculpting operations available in the terrain brush. */
enum class TerrainBrushMode(val displayName: String) {
    RAISE("Raise"),
    LOWER("Lower"),
    SMOOTH("Smooth"),
    FLATTEN("Flatten"),
}

/**
 * A circular terrain brush. [falloff] is the fraction of the radius that fades out; `0` paints a
 * hard disc, `1` fades all the way from the centre.
 */
data class TerrainBrush(
    var mode: TerrainBrushMode = TerrainBrushMode.RAISE,
    var radius: Float = 6f,
    var strength: Float = 0.6f,
    var falloff: Float = 0.6f,
    /** Target height used by [TerrainBrushMode.FLATTEN]. */
    var flattenHeight: Float = 0f,
) {
    fun normalized(): TerrainBrush = apply {
        radius = radius.coerceIn(0.25f, worldLimit)
        strength = strength.coerceIn(0.01f, 4f)
        falloff = falloff.coerceIn(0f, 1f)
    }

    /** 1 at the centre, smoothly to 0 at [radius]. */
    fun weight(distance: Float): Float {
        if (distance >= radius) return 0f
        val t = (distance / radius).coerceIn(0f, 1f)
        val inner = (1f - falloff).coerceIn(0f, 1f)
        if (t <= inner) return 1f
        val slide = ((t - inner) / max(0.0001f, 1f - inner)).coerceIn(0f, 1f)
        val smooth = slide * slide * (3f - 2f * slide) // smoothstep
        return 1f - smooth
    }

    private companion object {
        const val worldLimit = 512f
    }
}

/**
 * Square heightfield terrain centred on the world origin.
 *
 * `resolution` is the number of cells per side, so the vertex grid is `resolution + 1` wide and the
 * spacing between vertices is `worldSize / resolution` metres. Heights are stored row-major with
 * `index = z * (resolution + 1) + x`. Everything here is pure Kotlin so it can be unit tested and
 * serialized without a GL context.
 */
class TerrainGrid(
    val resolution: Int = 64,
    val worldSize: Float = 64f,
    var heights: FloatArray = FloatArray((resolution + 1) * (resolution + 1)),
    /** Two-layer splat weights per vertex in 0..1 (layer 1 = 1 - layer 0). */
    var splat: FloatArray = FloatArray((resolution + 1) * (resolution + 1)),
) {
    init {
        require(resolution in 4..512) { "Terrain resolution must be 4..512, was $resolution" }
        require(worldSize > 0f) { "Terrain world size must be positive" }
        val expected = verticesPerSide * verticesPerSide
        if (heights.size != expected) heights = FloatArray(expected)
        if (splat.size != expected) splat = FloatArray(expected)
    }

    val verticesPerSide: Int get() = resolution + 1
    val cellSize: Float get() = worldSize / resolution
    val areaSquareMetres: Float get() = worldSize * worldSize

    fun vertexX(i: Int): Float = -worldSize / 2f + i * cellSize

    fun index(x: Int, z: Int): Int = z * verticesPerSide + x

    fun heightAtVertex(x: Int, z: Int): Float =
        heights[index(x.coerceIn(0, resolution), z.coerceIn(0, resolution))]

    /** Bilinear height sample in world space (clamped to the terrain bounds). */
    fun sampleHeight(worldX: Float, worldZ: Float): Float {
        val fx = ((worldX + worldSize / 2f) / cellSize).coerceIn(0f, resolution.toFloat())
        val fz = ((worldZ + worldSize / 2f) / cellSize).coerceIn(0f, resolution.toFloat())
        val x0 = floor(fx).toInt().coerceIn(0, resolution)
        val z0 = floor(fz).toInt().coerceIn(0, resolution)
        val x1 = min(x0 + 1, resolution)
        val z1 = min(z0 + 1, resolution)
        val tx = fx - x0
        val tz = fz - z0
        val h00 = heights[index(x0, z0)]
        val h10 = heights[index(x1, z0)]
        val h01 = heights[index(x0, z1)]
        val h11 = heights[index(x1, z1)]
        val top = h00 + (h10 - h00) * tx
        val bottom = h01 + (h11 - h01) * tx
        return top + (bottom - top) * tz
    }

    fun normalAt(worldX: Float, worldZ: Float): Vec3 {
        val step = cellSize
        val hl = sampleHeight(worldX - step, worldZ)
        val hr = sampleHeight(worldX + step, worldZ)
        val hd = sampleHeight(worldX, worldZ - step)
        val hu = sampleHeight(worldX, worldZ + step)
        val nx = hl - hr
        val nz = hd - hu
        val ny = 2f * step
        val length = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.00001f)
        return Vec3(nx / length, ny / length, nz / length)
    }

    /** Slope in degrees (0 = flat, 90 = vertical). */
    fun slopeDegrees(worldX: Float, worldZ: Float): Float {
        val n = normalAt(worldX, worldZ)
        val up = n.y.coerceIn(-1f, 1f)
        return (atan(sqrt(max(0f, 1f - up * up)).coerceAtLeast(0f) / max(0.00001f, abs(up))) * 180f / PI).toFloat()
    }

    fun splatAt(worldX: Float, worldZ: Float): Float {
        val i = ((worldX + worldSize / 2f) / cellSize).toInt().coerceIn(0, resolution)
        val j = ((worldZ + worldSize / 2f) / cellSize).toInt().coerceIn(0, resolution)
        return splat[index(i, j)]
    }

    /**
     * Applies [brush] centred on world (x, z). Returns the number of vertices whose height changed.
     * SMOOTH averages neighbours inside the brush; FLATTEN pulls towards `brush.flattenHeight`.
     */
    fun applyBrush(brush: TerrainBrush, centreX: Float, centreZ: Float): Int {
        val b = brush.normalized()
        val x0 = ((centreX - b.radius + worldSize / 2f) / cellSize).toInt() - 1
        val x1 = ((centreX + b.radius + worldSize / 2f) / cellSize).toInt() + 1
        val z0 = ((centreZ - b.radius + worldSize / 2f) / cellSize).toInt() - 1
        val z1 = ((centreZ + b.radius + worldSize / 2f) / cellSize).toInt() + 1
        if (x1 < 0 || z1 < 0 || x0 > resolution || z0 > resolution) return 0

        val snapshot = heights.copyOf()
        var changed = 0
        for (z in z0.coerceAtLeast(0)..z1.coerceAtMost(resolution)) {
            for (x in x0.coerceAtLeast(0)..x1.coerceAtMost(resolution)) {
                val dx = vertexX(x) - centreX
                val dz = vertexX(z) - centreZ
                val w = b.weight(sqrt(dx * dx + dz * dz))
                if (w <= 0.0001f) continue
                val i = index(x, z)
                val current = snapshot[i]
                val target = when (b.mode) {
                    TerrainBrushMode.RAISE -> current + b.strength * w
                    TerrainBrushMode.LOWER -> current - b.strength * w
                    TerrainBrushMode.FLATTEN -> current + (b.flattenHeight - current) * (b.strength * w).coerceIn(0f, 1f)
                    TerrainBrushMode.SMOOTH -> {
                        val avg = neighbourAverage(snapshot, x, z)
                        current + (avg - current) * (b.strength * w).coerceIn(0f, 1f)
                    }
                }
                if (target != current) {
                    heights[i] = target
                    changed++
                }
            }
        }
        return changed
    }

    /** Paints layer 1 weight (0 = base material, 1 = blend material). */
    fun paintLayer(worldX: Float, worldZ: Float, radius: Float, strength: Float, value: Float): Int {
        var changed = 0
        val r = max(0.05f, radius)
        for (z in 0..resolution) {
            val wz = vertexX(z) - worldZ
            if (abs(wz) > r) continue
            for (x in 0..resolution) {
                val wx = vertexX(x) - worldX
                if (abs(wx) > r) continue
                val distance = sqrt(wx * wx + wz * wz)
                val w = (1f - distance / r).coerceIn(0f, 1f) * strength
                if (w <= 0.0001f) continue
                val i = index(x, z)
                val next = (splat[i] + (value - splat[i]) * w).coerceIn(0f, 1f)
                if (next != splat[i]) {
                    splat[i] = next
                    changed++
                }
            }
        }
        return changed
    }

    private fun neighbourAverage(source: FloatArray, x: Int, z: Int): Float {
        var sum = 0f
        var count = 0
        for (dz in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dz == 0) continue
                val nx = x + dx
                val nz = z + dz
                if (nx < 0 || nz < 0 || nx > resolution || nz > resolution) continue
                sum += source[index(nx, nz)]
                count++
            }
        }
        return if (count == 0) source[index(x, z)] else sum / count
    }

    /** Fills the heightfield with deterministic fractal value noise. */
    fun generate(seed: Int, amplitude: Float = 6f, frequency: Float = 2.5f, octaves: Int = 4) {
        val steps = resolution + 1
        for (z in 0 until steps) {
            for (x in 0 until steps) {
                val u = x.toFloat() / resolution
                val v = z.toFloat() / resolution
                var amp = amplitude
                var freq = frequency
                var sum = 0f
                var norm = 0f
                repeat(octaves.coerceIn(1, 8)) { octave ->
                    sum += (valueNoise(u * freq, v * freq, seed + octave * 131) - 0.5f) * amp
                    norm += amp
                    amp *= 0.5f
                    freq *= 2f
                }
                heights[index(x, z)] = if (norm == 0f) 0f else sum / norm * amplitude
            }
        }
    }

    fun minHeight(): Float = heights.minOrNull() ?: 0f

    fun maxHeight(): Float = heights.maxOrNull() ?: 0f

    fun toJson(): JsonValue.JObject = JsonValue.JObject()
        .put("version", 1)
        .put("resolution", resolution)
        .put("worldSize", worldSize)
        .put("heights", JsonValue.JArray(heights.mapTo(ArrayList<JsonValue>(heights.size)) { JsonValue.JNumber(it.toDouble()) }))
        .put("splat", JsonValue.JArray(splat.mapTo(ArrayList<JsonValue>(splat.size)) { JsonValue.JNumber(it.toDouble()) }))

    fun toJsonString(pretty: Boolean = false): String = JsonCodec.stringify(toJson(), pretty)

    companion object {
        fun fromJson(obj: JsonValue.JObject): TerrainGrid {
            val resolution = obj.int("resolution", 64).coerceIn(4, 512)
            val worldSize = obj.float("worldSize", 64f).coerceAtLeast(1f)
            val expected = (resolution + 1) * (resolution + 1)
            val heights = obj.array("heights")?.items
                ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                ?.toFloatArray() ?: FloatArray(0)
            val splat = obj.array("splat")?.items
                ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                ?.toFloatArray() ?: FloatArray(0)
            return TerrainGrid(
                resolution = resolution,
                worldSize = worldSize,
                heights = if (heights.size == expected) heights else FloatArray(expected),
                splat = if (splat.size == expected) splat else FloatArray(expected),
            )
        }

        fun fromJsonString(json: String): TerrainGrid = fromJson(JsonCodec.parseObject(json))

        fun procedural(resolution: Int = 64, worldSize: Float = 64f, seed: Int = 7, amplitude: Float = 6f): TerrainGrid =
            TerrainGrid(resolution = resolution, worldSize = worldSize).apply {
                generate(seed = seed, amplitude = amplitude)
            }

        /** Deterministic 2D value noise in 0..1 (bilinear hash interpolation). */
        fun valueNoise(x: Float, y: Float, seed: Int): Float {
            val xi = floor(x).toInt()
            val yi = floor(y).toInt()
            val tx = x - xi
            val ty = y - yi
            val v00 = hash2(xi, yi, seed)
            val v10 = hash2(xi + 1, yi, seed)
            val v01 = hash2(xi, yi + 1, seed)
            val v11 = hash2(xi + 1, yi + 1, seed)
            val sx = tx * tx * (3f - 2f * tx)
            val sy = ty * ty * (3f - 2f * ty)
            val top = v00 + (v10 - v00) * sx
            val bottom = v01 + (v11 - v01) * sx
            return top + (bottom - top) * sy
        }

        fun hash2(x: Int, y: Int, seed: Int): Float {
            var h = x * 374761393 + y * 668265263 + seed * 1274126177
            h = (h xor (h shr 13)) * 1274126177
            h = h xor (h shr 16)
            return (h and 0x7FFFFFFF) / 2147483647f
        }

        /** Cheap deterministic hash for scatter jitter, exposed for tests. */
        fun hash01(a: Int, b: Int, seed: Int): Float = hash2(a, b, seed)

            fun directionFromSlope(normal: Vec3): Float = atan2(normal.x, normal.z) * 180f / PI.toFloat()
    }
}
