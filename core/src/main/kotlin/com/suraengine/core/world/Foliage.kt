package com.suraengine.core.world

import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import kotlin.math.sqrt

/**
 * Rules for scattering prefabs (grass, rocks, trees) over a [TerrainGrid].
 *
 * All randomness is derived from [seed] plus the candidate cell coordinates, so the same rule over
 * the same terrain always produces exactly the same instances — scatter is reproducible and can be
 * rebuilt deterministically at runtime or during export.
 */
data class FoliageRule(
    val prefabPath: String,
    /** Instances per 100 m² at density 1.0. */
    val density: Float = 1.0f,
    val minSlopeDegrees: Float = 0f,
    val maxSlopeDegrees: Float = 32f,
    val minHeight: Float = -10_000f,
    val maxHeight: Float = 10_000f,
    val scaleMin: Float = 0.8f,
    val scaleMax: Float = 1.3f,
    val randomYaw: Boolean = true,
    val maxInstances: Int = 2_000,
    val seed: Int = 1,
    /** Jitter inside each candidate cell, 0 = perfectly regular lattice, 1 = fully random. */
    val jitter: Float = 0.85f,
    /** Excluded circular areas (world x, z, radius). */
    val exclusions: List<FoliageExclusion> = emptyList(),
) {
    fun normalized(): FoliageRule = copy(
        density = density.coerceIn(0f, 64f),
        minSlopeDegrees = minSlopeDegrees.coerceIn(0f, 90f),
        maxSlopeDegrees = maxSlopeDegrees.coerceIn(minSlopeDegrees, 90f),
        scaleMin = scaleMin.coerceIn(0.01f, 100f),
        scaleMax = scaleMax.coerceIn(scaleMin, 100f),
        maxInstances = maxInstances.coerceIn(0, 100_000),
        jitter = jitter.coerceIn(0f, 1f),
    )
}

data class FoliageExclusion(val x: Float, val z: Float, val radius: Float)

/** A single scattered prefab placement in world space. */
data class FoliageInstance(
    val prefabPath: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val scale: Float,
    val yawDegrees: Float,
    /** 0..3 style variant index for prefab art variation. */
    val variant: Int,
)

data class FoliageScatterResult(
    val rule: FoliageRule,
    val instances: List<FoliageInstance>,
) {
    val count: Int get() = instances.size

    fun toJson(): JsonValue.JObject = JsonValue.JObject()
        .put("version", 1)
        .put("prefabPath", rule.prefabPath)
        .put("seed", rule.seed)
        .put("density", rule.density)
        .put("count", instances.size)
        .put(
            "instances",
            JsonValue.JArray(
                instances.mapTo(ArrayList<JsonValue>(instances.size)) { instance ->
                    JsonValue.JObject()
                        .put("x", instance.x)
                        .put("y", instance.y)
                        .put("z", instance.z)
                        .put("scale", instance.scale)
                        .put("yaw", instance.yawDegrees)
                        .put("variant", instance.variant)
                },
            ),
        )

    fun toJsonString(pretty: Boolean = false): String = JsonCodec.stringify(toJson(), pretty)
}

object FoliageScatter {

    /**
     * Deterministically scatters instances of [rule.prefabPath] over [grid].
     *
     * Candidates come from a jittered lattice sized from the requested density; each candidate is
     * filtered by slope, height and exclusion volumes before being emitted, and the result is capped
     * at `rule.maxInstances`.
     */
    fun scatter(grid: TerrainGrid, rule: FoliageRule): FoliageScatterResult {
        val r = rule.normalized()
        if (r.density <= 0f || r.maxInstances <= 0) return FoliageScatterResult(r, emptyList())

        // One candidate cell per ~1 m² scaled by density, at most a sane lattice for the terrain.
        val targetCount = (grid.areaSquareMetres / 100f * r.density).toInt().coerceAtLeast(1)
        val cellsPerSide = sqrt((targetCount * 2.4f).coerceAtLeast(4f)).toInt().coerceIn(2, 512)
        val spacing = grid.worldSize / cellsPerSide
        val start = -grid.worldSize / 2f + spacing / 2f

        val out = ArrayList<FoliageInstance>(minOf(targetCount, r.maxInstances))
        var emitted = 0
        for (cz in 0 until cellsPerSide) {
            if (emitted >= r.maxInstances) break
            for (cx in 0 until cellsPerSide) {
                if (emitted >= r.maxInstances) break
                // Two deterministic draws per cell: keep/reject, then jitter/scale/rotation.
                val keep = TerrainGrid.hash01(cx, cz, r.seed)
                // ~2.4 candidates per accepted instance keeps the lattice from looking regular.
                if (keep > 0.42f) continue

                val jx = (TerrainGrid.hash01(cx, cz, r.seed + 17) - 0.5f) * spacing * r.jitter
                val jz = (TerrainGrid.hash01(cx, cz, r.seed + 31) - 0.5f) * spacing * r.jitter
                val x = start + cx * spacing + jx
                val z = start + cz * spacing + jz
                if (x < -grid.worldSize / 2f || x > grid.worldSize / 2f) continue
                if (z < -grid.worldSize / 2f || z > grid.worldSize / 2f) continue

                val y = grid.sampleHeight(x, z)
                if (y < r.minHeight || y > r.maxHeight) continue

                val slope = grid.slopeDegrees(x, z)
                if (slope < r.minSlopeDegrees || slope > r.maxSlopeDegrees) continue

                val excluded = r.exclusions.any { ex ->
                    val dx = x - ex.x
                    val dz = z - ex.z
                    dx * dx + dz * dz < ex.radius * ex.radius
                }
                if (excluded) continue

                val scaleDraw = TerrainGrid.hash01(cx, cz, r.seed + 53)
                val yawDraw = TerrainGrid.hash01(cx, cz, r.seed + 71)
                val variantDraw = TerrainGrid.hash01(cx, cz, r.seed + 97)
                out.add(
                    FoliageInstance(
                        prefabPath = r.prefabPath,
                        x = x,
                        y = y,
                        z = z,
                        scale = r.scaleMin + (r.scaleMax - r.scaleMin) * scaleDraw,
                        yawDegrees = if (r.randomYaw) yawDraw * 360f else 0f,
                        variant = (variantDraw * 4f).toInt().coerceIn(0, 3),
                    ),
                )
                emitted++
            }
        }
        return FoliageScatterResult(r, out)
    }

    /** Scatters several rules over the same terrain, keeping per-rule determinism. */
    fun scatterAll(grid: TerrainGrid, rules: List<FoliageRule>): List<FoliageScatterResult> =
        rules.map { scatter(grid, it) }
}
