package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.utils.Disposable
import com.suraengine.core.components.*
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.MathUtil
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.abs
import kotlin.math.floor
import kotlin.random.Random

/**
 * libGDX 2D Scene Renderer supporting:
 * - Architectural charcoal grid & origin axes
 * - Parallax backgrounds
 * - Multi-layer TileMaps
 * - Sprites, Sprite Sheets, and TextureAtlas regions
 * - Live 2D particle pools
 * - Additive 2D radial lighting pass
 * - Camera frustum preview & touch-friendly Move/Rotate/Scale gizmos
 */
class SceneRenderer2D(
    private val assetCache: GdxAssetCache,
) : Disposable {
    private val batch = SpriteBatch()
    private val shapes = ShapeRenderer()

    private data class Particle2D(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var age: Float,
        var lifetime: Float,
    )

    private val particlePools = LinkedHashMap<String, MutableList<Particle2D>>()
    private val emissionAccumulators = LinkedHashMap<String, Float>()

    var lastDrawCalls: Int = 0
        private set

    fun render(
        scene: Scene,
        camera: OrthographicCamera,
        mode: EngineMode,
        selectedIds: Set<String>,
        activeTool: ToolMode,
        activeGizmoAxis: GizmoAxis,
        showGrid: Boolean,
        gridSpacing: Float,
        showCameraPreview: Boolean,
        deltaSeconds: Float,
    ) {
        lastDrawCalls = 0

        // 1. Editor Grid
        if (mode == EngineMode.EDIT && showGrid) {
            renderGrid(camera, gridSpacing.coerceAtLeast(0.25f))
        }

        // 2. Parallax + TileMap + Sprites + Particles via SpriteBatch
        batch.projectionMatrix = camera.combined
        batch.begin()
        renderParallaxLayers(scene, camera)
        renderTileMaps(scene)
        renderSprites(scene)
        updateAndRenderParticles(scene, deltaSeconds)
        batch.end()
        lastDrawCalls += batch.renderCalls

        // 3. Additive 2D Radial Lights
        renderLights2D(scene, camera)

        // 4. Editor Overlays: Camera preview, selection outlines, and transform gizmos
        if (mode == EngineMode.EDIT) {
            if (showCameraPreview) {
                renderCameraFrustums(scene, camera)
            }
            renderSelectionAndGizmos(scene, camera, selectedIds, activeTool, activeGizmoAxis)
        }
    }

    private fun renderGrid(camera: OrthographicCamera, spacing: Float) {
        val halfW = camera.viewportWidth * camera.zoom * 0.5f
        val halfH = camera.viewportHeight * camera.zoom * 0.5f
        val minX = camera.position.x - halfW
        val maxX = camera.position.x + halfW
        val minY = camera.position.y - halfH
        val maxY = camera.position.y + halfH

        // Adaptive step when zoomed far out to stay legible and fast on mobile GPUs
        var step = spacing
        while ((maxX - minX) / step > 90f) step *= 2f

        Gdx.gl.glEnable(GL20.GL_BLEND)
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)

        val startX = floor(minX / step) * step
        var x = startX
        while (x <= maxX) {
            val isMajor = abs((x / (step * 5f)) - kotlin.math.round(x / (step * 5f))) < 0.01f
            shapes.setColor(if (isMajor) 0.25f else 0.19f, if (isMajor) 0.28f else 0.21f, if (isMajor) 0.32f else 0.25f, 1f)
            shapes.line(x, minY, x, maxY)
            x += step
        }

        val startY = floor(minY / step) * step
        var y = startY
        while (y <= maxY) {
            val isMajor = abs((y / (step * 5f)) - kotlin.math.round(y / (step * 5f))) < 0.01f
            shapes.setColor(if (isMajor) 0.25f else 0.19f, if (isMajor) 0.28f else 0.21f, if (isMajor) 0.32f else 0.25f, 1f)
            shapes.line(minX, y, maxX, y)
            y += step
        }

        // Origin axes (muted red X, muted green Y)
        shapes.setColor(0.65f, 0.30f, 0.32f, 0.9f)
        shapes.line(minX, 0f, maxX, 0f)
        shapes.setColor(0.31f, 0.55f, 0.38f, 0.9f)
        shapes.line(0f, minY, 0f, maxY)
        shapes.end()
        lastDrawCalls++
    }

    private fun renderParallaxLayers(scene: Scene, camera: OrthographicCamera) {
        val layers = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .mapNotNull { go -> go.getComponent<ParallaxComponent>()?.takeIf { it.enabled }?.let { go to it } }
            .sortedBy { it.second.sortingOrder }

        val white = assetCache.getWhitePixel()
        for ((go, p) in layers) {
            val tex = assetCache.getTexture(p.textureAssetPath) ?: white
            val wt = scene.getWorldTransform(go.id)
            val offsetX = camera.position.x * (1f - p.scrollFactorX)
            val offsetY = camera.position.y * (1f - p.scrollFactorY)
            val w = 16f * wt.scale.x
            val h = 9f * wt.scale.y
            batch.setColor(p.tint.r, p.tint.g, p.tint.b, p.tint.a)
            if (p.repeatX) {
                for (tile in -1..1) {
                    batch.draw(tex, wt.position.x + offsetX + tile * w - w * 0.5f, wt.position.y + offsetY - h * 0.5f, w, h)
                }
            } else {
                batch.draw(tex, wt.position.x + offsetX - w * 0.5f, wt.position.y + offsetY - h * 0.5f, w, h)
            }
        }
        batch.color = Color.WHITE
    }

    private fun renderTileMaps(scene: Scene) {
        val white = assetCache.getWhitePixel()
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val tm = go.getComponent<TileMapComponent>()?.takeIf { it.enabled } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val tileset = assetCache.getTexture(tm.tilesetAssetPath)
            val tw = tm.tileWidth * wt.scale.x
            val th = tm.tileHeight * wt.scale.y

            for (layer in tm.layers) {
                if (!layer.visible) continue
                for ((coordKey, tileId) in layer.tiles) {
                    val parts = coordKey.split(',')
                    if (parts.size != 2) continue
                    val col = parts[0].toIntOrNull() ?: continue
                    val row = parts[1].toIntOrNull() ?: continue
                    val wx = wt.position.x + col * tw
                    val wy = wt.position.y + row * th

                    if (tileset != null) {
                        val cols = tm.tilesetCols.coerceAtLeast(1)
                        val rows = tm.tilesetRows.coerceAtLeast(1)
                        val cellW = tileset.width / cols
                        val cellH = tileset.height / rows
                        val srcX = (tileId % cols) * cellW
                        val srcY = ((tileId / cols) % rows) * cellH
                        batch.setColor(1f, 1f, 1f, layer.opacity)
                        batch.draw(tileset, wx, wy, tw, th, srcX, srcY, cellW, cellH, false, false)
                    } else {
                        // Crisp architectural charcoal tiles when no custom tileset PNG is assigned
                        val shade = if (tileId == 0) 0.24f else 0.34f + ((tileId % 4) * 0.05f)
                        batch.setColor(shade, shade + 0.02f, shade + 0.06f, layer.opacity)
                        batch.draw(white, wx + 0.02f, wy + 0.02f, tw - 0.04f, th - 0.04f)
                    }
                }
            }
        }
        batch.color = Color.WHITE
    }

    private fun renderSprites(scene: Scene) {
        val white = assetCache.getWhitePixel()
        val sprites = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .mapNotNull { go -> go.getComponent<SpriteRendererComponent>()?.takeIf { it.enabled }?.let { go to it } }
            .sortedBy { it.second.sortingOrder }

        for ((go, sr) in sprites) {
            val wt = scene.getWorldTransform(go.id)
            val drawW = sr.width * abs(wt.scale.x)
            val drawH = sr.height * abs(wt.scale.y)
            val originX = drawW * 0.5f
            val originY = drawH * 0.5f
            val drawX = wt.position.x - originX
            val drawY = wt.position.y - originY

            val region: TextureRegion = resolveSpriteRegion(sr, white)
            batch.setColor(sr.color.r, sr.color.g, sr.color.b, sr.color.a)
            batch.draw(
                region,
                drawX,
                drawY,
                originX,
                originY,
                drawW,
                drawH,
                if (sr.flipX) -1f else 1f,
                if (sr.flipY) -1f else 1f,
                wt.rotationEuler.z,
            )
        }
        batch.color = Color.WHITE
    }

    private fun resolveSpriteRegion(sr: SpriteRendererComponent, fallback: com.badlogic.gdx.graphics.Texture): TextureRegion {
        if (sr.atlasAssetPath.isNotBlank() && sr.atlasRegionName.isNotBlank()) {
            assetCache.getAtlas(sr.atlasAssetPath)?.findRegion(sr.atlasRegionName)?.let { return it }
        }
        val tex = assetCache.getTexture(sr.textureAssetPath) ?: fallback
        val cols = sr.spriteSheetCols.coerceAtLeast(1)
        val rows = sr.spriteSheetRows.coerceAtLeast(1)
        if (cols == 1 && rows == 1) return TextureRegion(tex)
        val frameW = (tex.width / cols).coerceAtLeast(1)
        val frameH = (tex.height / rows).coerceAtLeast(1)
        val col = sr.frameIndex % cols
        val row = (sr.frameIndex / cols) % rows
        return TextureRegion(tex, col * frameW, row * frameH, frameW, frameH)
    }

    private fun updateAndRenderParticles(scene: Scene, dt: Float) {
        val white = assetCache.getWhitePixel()
        val safeDt = dt.coerceIn(0f, 0.05f)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val emitter = go.getComponent<ParticleEmitterComponent>()?.takeIf { it.enabled && it.playing } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val pool = particlePools.getOrPut(go.id) { mutableListOf() }

            // Emit new particles
            val accum = (emissionAccumulators[go.id] ?: 0f) + emitter.emissionRate * safeDt
            val toSpawn = accum.toInt()
            emissionAccumulators[go.id] = accum - toSpawn
            repeat(toSpawn) {
                if (pool.size < emitter.maxParticles) {
                    val vx = MathUtil.lerp(emitter.velocityMin.x, emitter.velocityMax.x, Random.nextFloat())
                    val vy = MathUtil.lerp(emitter.velocityMin.y, emitter.velocityMax.y, Random.nextFloat())
                    pool.add(Particle2D(wt.position.x, wt.position.y, vx, vy, 0f, emitter.lifetime.coerceAtLeast(0.1f)))
                }
            }

            // Integrate & draw
            val tex = assetCache.getTexture(emitter.textureAssetPath) ?: white
            val it = pool.iterator()
            while (it.hasNext()) {
                val p = it.next()
                p.age += safeDt
                if (p.age >= p.lifetime) {
                    it.remove()
                    continue
                }
                p.vx += emitter.gravity.x * safeDt
                p.vy += emitter.gravity.y * safeDt
                p.x += p.vx * safeDt
                p.y += p.vy * safeDt
                val t = (p.age / p.lifetime).coerceIn(0f, 1f)
                val size = MathUtil.lerp(emitter.startSize, emitter.endSize, t)
                val r = MathUtil.lerp(emitter.startColor.r, emitter.endColor.r, t)
                val g = MathUtil.lerp(emitter.startColor.g, emitter.endColor.g, t)
                val b = MathUtil.lerp(emitter.startColor.b, emitter.endColor.b, t)
                val a = MathUtil.lerp(emitter.startColor.a, emitter.endColor.a, t)
                batch.setColor(r, g, b, a)
                batch.draw(tex, p.x - size * 0.5f, p.y - size * 0.5f, size, size)
            }
        }
        batch.color = Color.WHITE
    }

    private fun renderLights2D(scene: Scene, camera: OrthographicCamera) {
        val lights = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .mapNotNull { go ->
                go.getComponent<LightComponent>()?.takeIf { it.enabled && it.lightType == LightType.LIGHT_2D_RADIAL }
                    ?.let { go to it }
            }
        if (lights.isEmpty()) return

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        for ((go, light) in lights) {
            val wt = scene.getWorldTransform(go.id)
            val rings = 4
            for (i in rings downTo 1) {
                val ratio = i.toFloat() / rings
                val radius = light.range * ratio
                val alpha = (0.12f * light.intensity * (1.1f - ratio)).coerceIn(0f, 0.45f)
                shapes.setColor(light.color.r, light.color.g, light.color.b, alpha)
                shapes.circle(wt.position.x, wt.position.y, radius, 28)
            }
        }
        shapes.end()
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        lastDrawCalls++
    }

    private fun renderCameraFrustums(scene: Scene, viewportCam: OrthographicCamera) {
        shapes.projectionMatrix = viewportCam.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val cam = go.getComponent<CameraComponent>()?.takeIf { it.enabled } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val aspect = if (viewportCam.viewportHeight > 0f) viewportCam.viewportWidth / viewportCam.viewportHeight else 16f / 9f
            val h = cam.orthographicSize
            val w = h * aspect
            shapes.setColor(0.67f, 0.71f, 0.76f, 0.7f)
            shapes.rect(wt.position.x - w * 0.5f, wt.position.y - h * 0.5f, w, h)
        }
        shapes.end()
        lastDrawCalls++
    }

    private fun renderSelectionAndGizmos(
        scene: Scene,
        camera: OrthographicCamera,
        selectedIds: Set<String>,
        tool: ToolMode,
        activeAxis: GizmoAxis,
    ) {
        if (selectedIds.isEmpty()) return
        shapes.projectionMatrix = camera.combined
        val handleLen = 1.6f * camera.zoom
        val tipSize = 0.22f * camera.zoom

        // Selection outlines
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (id in selectedIds) {
            val go = scene.getObject(id) ?: continue
            val wt = scene.getWorldTransform(id)
            val sr = go.getComponent<SpriteRendererComponent>()
            val w = (sr?.width ?: 1f) * abs(wt.scale.x)
            val h = (sr?.height ?: 1f) * abs(wt.scale.y)
            shapes.setColor(0.29f, 0.48f, 0.71f, 1f) // Muted blue accent
            shapes.rect(wt.position.x - w * 0.5f, wt.position.y - h * 0.5f, w, h)
        }

        // Primary object gizmo
        val primary = selectedIds.lastOrNull()?.let { scene.getObject(it) }
        if (primary != null && tool != ToolMode.SELECT) {
            val wt = scene.getWorldTransform(primary.id)
            val x = wt.position.x
            val y = wt.position.y
            when (tool) {
                ToolMode.MOVE, ToolMode.SCALE -> {
                    // X axis handle (red, highlighted amber when active)
                    if (activeAxis == GizmoAxis.X) shapes.setColor(0.85f, 0.68f, 0.35f, 1f)
                    else shapes.setColor(0.82f, 0.34f, 0.34f, 1f)
                    shapes.line(x, y, x + handleLen, y)
                    shapes.rect(x + handleLen - tipSize * 0.5f, y - tipSize * 0.5f, tipSize, tipSize)

                    // Y axis handle (green)
                    if (activeAxis == GizmoAxis.Y) shapes.setColor(0.85f, 0.68f, 0.35f, 1f)
                    else shapes.setColor(0.34f, 0.74f, 0.45f, 1f)
                    shapes.line(x, y, x, y + handleLen)
                    shapes.rect(x - tipSize * 0.5f, y + handleLen - tipSize * 0.5f, tipSize, tipSize)

                    // Center free-drag box
                    if (activeAxis == GizmoAxis.CENTER) shapes.setColor(0.85f, 0.68f, 0.35f, 1f)
                    else shapes.setColor(0.29f, 0.48f, 0.71f, 1f)
                    shapes.rect(x - tipSize * 0.6f, y - tipSize * 0.6f, tipSize * 1.2f, tipSize * 1.2f)
                }
                ToolMode.ROTATE -> {
                    if (activeAxis == GizmoAxis.ROTATE_RING) shapes.setColor(0.85f, 0.68f, 0.35f, 1f)
                    else shapes.setColor(0.29f, 0.48f, 0.71f, 1f)
                    shapes.circle(x, y, handleLen, 40)
                }
                else -> Unit
            }
        }
        shapes.end()
        lastDrawCalls++
    }

    override fun dispose() {
        batch.dispose()
        shapes.dispose()
        particlePools.clear()
        emissionAccumulators.clear()
    }
}
