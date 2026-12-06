package com.suraengine.core

import com.suraengine.core.world.FoliageExclusion
import com.suraengine.core.world.FoliageRule
import com.suraengine.core.world.FoliageScatter
import com.suraengine.core.world.TerrainBrush
import com.suraengine.core.world.TerrainBrushMode
import com.suraengine.core.world.TerrainGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TerrainAndFoliageTest {

    @Test
    fun proceduralTerrainIsDeterministicAndBounded() {
        val a = TerrainGrid.procedural(resolution = 32, worldSize = 40f, seed = 5, amplitude = 4f)
        val b = TerrainGrid.procedural(resolution = 32, worldSize = 40f, seed = 5, amplitude = 4f)
        assertTrue(a.heights.contentEquals(b.heights))
        assertTrue(a.minHeight() >= -4.5f)
        assertTrue(a.maxHeight() <= 4.5f)

        val c = TerrainGrid.procedural(resolution = 32, worldSize = 40f, seed = 6, amplitude = 4f)
        assertTrue(!a.heights.contentEquals(c.heights))
    }

    @Test
    fun raiseBrushLiftsOnlyInsideRadius() {
        val grid = TerrainGrid(resolution = 32, worldSize = 32f)
        val brush = TerrainBrush(mode = TerrainBrushMode.RAISE, radius = 4f, strength = 1f, falloff = 0.5f)
        val changed = grid.applyBrush(brush, 0f, 0f)
        assertTrue(changed > 0)
        assertTrue(grid.sampleHeight(0f, 0f) > 0.9f)
        // Outside the radius nothing moves.
        assertTrue(abs(grid.sampleHeight(12f, 12f)) < 0.0001f)
        // Falloff makes the rim lower than the centre.
        assertTrue(grid.sampleHeight(0f, 0f) > grid.sampleHeight(3.5f, 0f))
    }

    @Test
    fun lowerFlattenAndSmoothProduceExpectedShapes() {
        val grid = TerrainGrid(resolution = 16, worldSize = 16f)
        grid.heights.fill(5f)
        grid.applyBrush(TerrainBrush(mode = TerrainBrushMode.LOWER, radius = 5f, strength = 2f), 0f, 0f)
        assertTrue(grid.sampleHeight(0f, 0f) < 5f)

        grid.applyBrush(
            TerrainBrush(mode = TerrainBrushMode.FLATTEN, radius = 6f, strength = 2f, flattenHeight = 1f, falloff = 0.2f),
            0f,
            0f,
        )
        assertEquals(1f, grid.sampleHeight(0f, 0f), 0.25f)

        // Smoothing a spike must reduce its height.
        val spike = TerrainGrid(resolution = 16, worldSize = 16f)
        spike.heights[spike.index(8, 8)] = 10f
        spike.applyBrush(TerrainBrush(mode = TerrainBrushMode.SMOOTH, radius = 3f, strength = 1f), 0f, 0f)
        assertTrue(spike.heights[spike.index(8, 8)] < 10f)
    }

    @Test
    fun layerPaintingMovesBetweenZeroAndOne() {
        val grid = TerrainGrid(resolution = 16, worldSize = 16f)
        grid.paintLayer(0f, 0f, radius = 4f, strength = 1f, value = 1f)
        assertEquals(1f, grid.splatAt(0f, 0f), 0.001f)
        grid.paintLayer(0f, 0f, radius = 4f, strength = 1f, value = 0f)
        assertEquals(0f, grid.splatAt(0f, 0f), 0.001f)
    }

    @Test
    fun terrainJsonRoundTripPreservesHeights() {
        val grid = TerrainGrid.procedural(resolution = 24, worldSize = 48f, seed = 3)
        grid.paintLayer(2f, 2f, radius = 6f, strength = 0.8f, value = 1f)
        val restored = TerrainGrid.fromJsonString(grid.toJsonString())
        assertEquals(grid.resolution, restored.resolution)
        assertEquals(grid.worldSize, restored.worldSize, 0.001f)
        assertTrue(grid.heights.contentEquals(restored.heights))
        assertTrue(grid.splat.contentEquals(restored.splat))
    }

    @Test
    fun scatterIsDeterministicAndRespectsRules() {
        val grid = TerrainGrid.procedural(resolution = 32, worldSize = 64f, seed = 11, amplitude = 8f)
        val rule = FoliageRule(prefabPath = "Assets/Models/Props/Pine.obj", density = 2f, seed = 42, maxInstances = 400)
        val first = FoliageScatter.scatter(grid, rule)
        val second = FoliageScatter.scatter(grid, rule)
        assertEquals(first.instances, second.instances)
        assertTrue(first.count in 1..400)
        // Every instance sits exactly on the terrain surface at its position.
        first.instances.forEach { instance ->
            assertEquals(grid.sampleHeight(instance.x, instance.z), instance.y, 0.001f)
            assertTrue(instance.scale in rule.scaleMin..rule.scaleMax)
        }
        val other = FoliageScatter.scatter(grid, rule.copy(seed = 43))
        assertNotEquals(first.instances, other.instances)
    }

    @Test
    fun scatterHonoursSlopeHeightExclusionAndCap() {
        val flat = TerrainGrid(resolution = 16, worldSize = 32f)
        val rule = FoliageRule(prefabPath = "Assets/Models/Grass.obj", density = 8f, seed = 1, maxInstances = 500)
        val flatResult = FoliageScatter.scatter(flat, rule)
        assertTrue(flatResult.count > 20)

        // Height window that excludes everything.
        val none = FoliageScatter.scatter(flat, rule.copy(minHeight = 50f, maxHeight = 60f))
        assertEquals(0, none.count)

        // Excluding the whole terrain leaves nothing.
        val excluded = FoliageScatter.scatter(
            flat,
            rule.copy(exclusions = listOf(FoliageExclusion(0f, 0f, 100f))),
        )
        assertEquals(0, excluded.count)

        // Cap is enforced.
        val capped = FoliageScatter.scatter(flat, rule.copy(maxInstances = 5))
        assertEquals(5, capped.count)

        // Higher density yields more instances.
        val sparse = FoliageScatter.scatter(flat, rule.copy(density = 1f))
        val dense = FoliageScatter.scatter(flat, rule.copy(density = 6f))
        assertTrue(dense.count > sparse.count)

        // Steep terrain rejects flat-slope-only rules.
        val steep = TerrainGrid(resolution = 16, worldSize = 32f)
        for (z in 0 until steep.verticesPerSide) {
            for (x in 0 until steep.verticesPerSide) {
                steep.heights[steep.index(x, z)] = x * 1.5f
            }
        }
        val flatOnly = FoliageScatter.scatter(steep, rule.copy(maxSlopeDegrees = 5f))
        assertEquals(0, flatOnly.count)
        val anySlope = FoliageScatter.scatter(steep, rule.copy(maxSlopeDegrees = 90f, minSlopeDegrees = 20f))
        assertTrue(anySlope.count > 0)
    }

    @Test
    fun scatterResultSerializes() {
        val grid = TerrainGrid(resolution = 16, worldSize = 24f)
        val result = FoliageScatter.scatter(grid, FoliageRule(prefabPath = "Assets/Models/Rock.obj", density = 2f, seed = 9))
        val json = result.toJsonString()
        assertTrue(json.contains("\"count\""))
        assertTrue(json.contains("Assets/Models/Rock.obj"))
    }
}
