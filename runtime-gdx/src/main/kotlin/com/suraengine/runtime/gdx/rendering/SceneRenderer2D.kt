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
import com.suraengine.core.math.MathUtil
import com.suraengine.core.scene.Scene
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pro libGDX 2D Scene Renderer supporting:
 * - Parallax sky/mountain layers
 * - Multi-layer TileMaps with tileset slicing
 * - Sprites with FilterMode (Nearest/Linear/MipMap), WrapMode (Repeat/Clamp), UV Tiling/Offset, Sprite Sheets & Atlases
 * - Live 2D particle pools & additive 2D radial lighting
 * - Subtle Unity/Godot-style viewport grid overlay
 * - Full studio-grade 2D Move, Rotate (with live angle wedge), Scale, and Rect resize gizmos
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
        showEditorOverlays: Boolean,
        selectedIds: Set<String>,
        activeTool: ToolMode,
        activeGizmoAxis: GizmoAxis,
        rotateStartAngleDeg: Float = 0f,
        rotateDeltaDeg: Float = 0f,
        showGrid: Boolean,
        gridSpacing: Float,
        showCameraPreview: Boolean,
        deltaSeconds: Float,
    ) {
        lastDrawCalls = 0

        // 1. Parallax + TileMap + Sprites + Particles via SpriteBatch
        batch.projectionMatrix = camera.combined
        batch.begin()
        renderParallaxLayers(scene, camera)
        renderTileMaps(scene)
        renderSprites(scene)
        updateAndRenderParticles(scene, deltaSeconds)
        batch.end()
        lastDrawCalls += batch.renderCalls

        // 2. Additive 2D Radial Lights
        renderLights2D(scene, camera)

        // 3. Editor Overlays (only in SCENE tab during EDIT mode)
        if (mode == EngineMode.EDIT && showEditorOverlays) {
            if (showGrid) {
                renderGrid(camera, gridSpacing.coerceAtLeast(0.25f))
            }
            if (showCameraPreview) {
                renderCameraFrustums(scene, camera)
            }
            renderSelectionAndGizmos(
                scene = scene,
                camera = camera,
                selectedIds = selectedIds,
                tool = activeTool,
                activeAxis = activeGizmoAxis,
                rotateStartAngleDeg = rotateStartAngleDeg,
                rotateDeltaDeg = rotateDeltaDeg,
            )
        }
    }

    private fun renderGrid(camera: OrthographicCamera, spacing: Float) {
        val halfW = camera.viewportWidth * camera.zoom * 0.5f
        val halfH = camera.viewportHeight * camera.zoom * 0.5f
        val minX = camera.position.x - halfW
        val maxX = camera.position.x + halfW
        val minY = camera.position.y - halfH
        val maxY = camera.position.y + halfH

        var step = spacing
        while ((maxX - minX) / step > 64f) step *= 2f

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)

        val startX = floor(minX / step) * step
        var x = startX
        while (x <= maxX) {
            val isMajor = abs((x / (step * 4f)) - kotlin.math.round(x / (step * 4f))) < 0.01f
            shapes.setColor(0.92f, 0.96f, 1.0f, if (isMajor) 0.24f else 0.11f)
            shapes.line(x, minY, x, maxY)
            x += step
        }

        val startY = floor(minY / step) * step
        var y = startY
        while (y <= maxY) {
            val isMajor = abs((y / (step * 4f)) - kotlin.math.round(y / (step * 4f))) < 0.01f
            shapes.setColor(0.92f, 0.96f, 1.0f, if (isMajor) 0.24f else 0.11f)
            shapes.line(minX, y, maxX, y)
            y += step
        }

        // Subtle origin crosshair axes
        shapes.setColor(0.92f, 0.36f, 0.36f, 0.42f)
        shapes.line(minX, 0f, maxX, 0f)
        shapes.setColor(0.36f, 0.85f, 0.46f, 0.42f)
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
            val tex = assetCache.getTexture(p.textureAssetPath, TextureFilterMode.LINEAR, TextureWrapMode.REPEAT) ?: white
            val wt = scene.getWorldTransform(go.id)
            val offsetX = camera.position.x * (1f - p.scrollFactorX)
            val offsetY = camera.position.y * (1f - p.scrollFactorY)
            val w = 22f * wt.scale.x
            val h = 11f * wt.scale.y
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
            val tileset = assetCache.getTexture(tm.tilesetAssetPath, TextureFilterMode.NEAREST, TextureWrapMode.CLAMP)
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

            val region = resolveSpriteRegion(sr, white)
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
        val effectiveWrap = if (sr.tilingX > 1.01f || sr.tilingY > 1.01f) TextureWrapMode.REPEAT else sr.wrapMode
        val tex = assetCache.getTexture(sr.textureAssetPath, sr.filterMode, effectiveWrap) ?: fallback
        val cols = sr.spriteSheetCols.coerceAtLeast(1)
        val rows = sr.spriteSheetRows.coerceAtLeast(1)
        if (cols > 1 || rows > 1) {
            val frameW = (tex.width / cols).coerceAtLeast(1)
            val frameH = (tex.height / rows).coerceAtLeast(1)
            val col = sr.frameIndex % cols
            val row = (sr.frameIndex / cols) % rows
            return TextureRegion(tex, col * frameW, row * frameH, frameW, frameH)
        }
        val region = TextureRegion(tex)
        if (abs(sr.tilingX - 1f) > 0.001f || abs(sr.tilingY - 1f) > 0.001f || abs(sr.offsetX) > 0.001f || abs(sr.offsetY) > 0.001f) {
            region.setRegion(
                sr.offsetX,
                sr.offsetY,
                sr.offsetX + sr.tilingX.coerceAtLeast(0.05f),
                sr.offsetY + sr.tilingY.coerceAtLeast(0.05f),
            )
        }
        return region
    }

    private fun updateAndRenderParticles(scene: Scene, dt: Float) {
        val white = assetCache.getWhitePixel()
        val safeDt = dt.coerceIn(0f, 0.05f)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val emitter = go.getComponent<ParticleEmitterComponent>()?.takeIf { it.enabled && it.playing } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val pool = particlePools.getOrPut(go.id) { mutableListOf() }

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

            val tex = assetCache.getTexture(emitter.textureAssetPath, TextureFilterMode.LINEAR) ?: white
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

    /**
     * v3.0 2D lighting pass.
     *
     * 1. Darkens the visible area with a scene-ambient-derived night mask (only when the scene
     *    ambient is dim, so bright daytime scenes are unaffected).
     * 2. Paints soft, multi-ring additive radial lights on top, honoring range + intensity.
     * 3. Adds a short additive bloom core so lights read like Unity's 2D Global Light pipeline.
     */
    private fun renderLights2D(scene: Scene, camera: OrthographicCamera) {
        val lights = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .mapNotNull { go ->
                go.getComponent<LightComponent>()?.takeIf { it.enabled && it.lightType == LightType.LIGHT_2D_RADIAL }
                    ?.let { go to it }
            }

        val ambientLum = scene.ambientLight.r * 0.2126f + scene.ambientLight.g * 0.7152f + scene.ambientLight.b * 0.0722f
        val darkness = ((0.92f - ambientLum) * 0.86f).coerceIn(0f, 0.72f)

        Gdx.gl.glEnable(GL20.GL_BLEND)
        shapes.projectionMatrix = camera.combined

        if (darkness > 0.02f) {
            val halfW = camera.viewportWidth * camera.zoom * 0.5f
            val halfH = camera.viewportHeight * camera.zoom * 0.5f
            Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            shapes.begin(ShapeRenderer.ShapeType.Filled)
            shapes.setColor(0.02f, 0.03f, 0.05f, darkness)
            shapes.rect(
                camera.position.x - halfW,
                camera.position.y - halfH,
                halfW * 2f,
                halfH * 2f,
            )
            shapes.end()
            lastDrawCalls++
        }

        if (lights.isEmpty()) return

        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        for ((go, light) in lights) {
            val wt = scene.getWorldTransform(go.id)
            val range = light.range.coerceAtLeast(0.1f)
            val rings = 10
            // Outer falloff shells (additive, low alpha each so they build smoothly)
            for (i in rings downTo 1) {
                val ratio = i.toFloat() / rings
                val radius = range * ratio
                val falloff = (1f - ratio).pow(1.35f)
                val alpha = (0.115f * light.intensity * (falloff + 0.06f)).coerceIn(0f, 0.30f)
                if (alpha <= 0.001f) continue
                shapes.setColor(light.color.r, light.color.g, light.color.b, alpha)
                shapes.circle(wt.position.x, wt.position.y, radius, 48)
            }
            // Hot core bloom around the source
            shapes.setColor(
                (light.color.r * 0.4f + 0.6f).coerceIn(0f, 1f),
                (light.color.g * 0.4f + 0.6f).coerceIn(0f, 1f),
                (light.color.b * 0.4f + 0.6f).coerceIn(0f, 1f),
                (0.22f * light.intensity).coerceIn(0f, 0.35f),
            )
            shapes.circle(wt.position.x, wt.position.y, range * 0.16f, 24)
        }
        shapes.end()
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        lastDrawCalls++
    }

    private fun renderCameraFrustums(scene: Scene, viewportCam: OrthographicCamera) {
        Gdx.gl.glEnable(GL20.GL_BLEND)
        shapes.projectionMatrix = viewportCam.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val cam = go.getComponent<CameraComponent>()?.takeIf { it.enabled } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val aspect = if (viewportCam.viewportHeight > 0f) viewportCam.viewportWidth / viewportCam.viewportHeight else 16f / 9f
            val h = cam.orthographicSize
            val w = h * aspect
            shapes.setColor(1.0f, 1.0f, 1.0f, 0.52f)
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
        rotateStartAngleDeg: Float,
        rotateDeltaDeg: Float,
    ) {
        if (selectedIds.isEmpty()) return
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        shapes.projectionMatrix = camera.combined

        val handleLen = 1.65f * camera.zoom
        val shaftThick = 0.065f * camera.zoom
        val tipSize = 0.28f * camera.zoom

        // 1. Crisp rotated selection bounds for all selected objects
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (id in selectedIds) {
            val go = scene.getObject(id) ?: continue
            val wt = scene.getWorldTransform(id)
            val sr = go.getComponent<SpriteRendererComponent>()
            val hw = (sr?.width ?: 1f) * abs(wt.scale.x) * 0.5f
            val hh = (sr?.height ?: 1f) * abs(wt.scale.y) * 0.5f
            val rad = wt.rotationEuler.z * MathUtil.DEG_TO_RAD
            val c = cos(rad.toDouble()).toFloat()
            val s = sin(rad.toDouble()).toFloat()
            fun corner(lx: Float, ly: Float): Pair<Float, Float> =
                (wt.position.x + lx * c - ly * s) to (wt.position.y + lx * s + ly * c)
            val (x1, y1) = corner(-hw, -hh)
            val (x2, y2) = corner(hw, -hh)
            val (x3, y3) = corner(hw, hh)
            val (x4, y4) = corner(-hw, hh)
            shapes.setColor(0.32f, 0.72f, 1.0f, 0.95f)
            shapes.line(x1, y1, x2, y2)
            shapes.line(x2, y2, x3, y3)
            shapes.line(x3, y3, x4, y4)
            shapes.line(x4, y4, x1, y1)
        }
        shapes.end()

        val primary = selectedIds.lastOrNull()?.let { scene.getObject(it) } ?: return
        if (tool == ToolMode.SELECT || tool == ToolMode.TILE_PAINT || tool == ToolMode.TILE_ERASE) {
            lastDrawCalls++
            return
        }

        val wt = scene.getWorldTransform(primary.id)
        val x = wt.position.x
        val y = wt.position.y
        val sr = primary.getComponent<SpriteRendererComponent>()
        val hw = (sr?.width ?: 1f) * abs(wt.scale.x) * 0.5f
        val hh = (sr?.height ?: 1f) * abs(wt.scale.y) * 0.5f

        when (tool) {
            ToolMode.MOVE -> {
                // Filled shafts, arrowheads, XY free-plane square, and center handle
                shapes.begin(ShapeRenderer.ShapeType.Filled)

                // Translucent XY free-drag plane square in +X/+Y quadrant
                val ps = handleLen * 0.34f
                if (activeAxis == GizmoAxis.XY_PLANE || activeAxis == GizmoAxis.CENTER) {
                    shapes.setColor(1.0f, 0.82f, 0.25f, 0.52f)
                } else {
                    shapes.setColor(0.30f, 0.76f, 1.0f, 0.28f)
                }
                shapes.rect(x + 0.08f * camera.zoom, y + 0.08f * camera.zoom, ps, ps)

                // X-axis red shaft + filled triangular arrowhead
                if (activeAxis == GizmoAxis.X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                shapes.rectLine(x, y, x + handleLen, y, shaftThick)
                shapes.triangle(
                    x + handleLen + tipSize * 1.15f, y,
                    x + handleLen - tipSize * 0.15f, y + tipSize * 0.55f,
                    x + handleLen - tipSize * 0.15f, y - tipSize * 0.55f,
                )

                // Y-axis green shaft + filled triangular arrowhead
                if (activeAxis == GizmoAxis.Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                shapes.rectLine(x, y, x, y + handleLen, shaftThick)
                shapes.triangle(
                    x, y + handleLen + tipSize * 1.15f,
                    x - tipSize * 0.55f, y + handleLen - tipSize * 0.15f,
                    x + tipSize * 0.55f, y + handleLen - tipSize * 0.15f,
                )

                // Center pivot circle
                if (activeAxis == GizmoAxis.CENTER) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.97f, 1.0f, 0.95f)
                shapes.circle(x, y, tipSize * 0.45f, 20)
                shapes.end()

                // Crisp border around XY plane square
                shapes.begin(ShapeRenderer.ShapeType.Line)
                shapes.setColor(0.38f, 0.82f, 1.0f, 0.9f)
                shapes.rect(x + 0.08f * camera.zoom, y + 0.08f * camera.zoom, ps, ps)
                shapes.end()
            }

            ToolMode.SCALE -> {
                shapes.begin(ShapeRenderer.ShapeType.Filled)

                // X-axis red scale bar + filled square end-cap
                if (activeAxis == GizmoAxis.X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                shapes.rectLine(x, y, x + handleLen, y, shaftThick)
                shapes.rect(x + handleLen - tipSize * 0.55f, y - tipSize * 0.55f, tipSize * 1.1f, tipSize * 1.1f)

                // Y-axis green scale bar + filled square end-cap
                if (activeAxis == GizmoAxis.Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                shapes.rectLine(x, y, x, y + handleLen, shaftThick)
                shapes.rect(x - tipSize * 0.55f, y + handleLen - tipSize * 0.55f, tipSize * 1.1f, tipSize * 1.1f)

                // Center uniform-scale cube handle
                if (activeAxis == GizmoAxis.CENTER) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.32f, 0.72f, 1.0f, 0.96f)
                shapes.rect(x - tipSize * 0.6f, y - tipSize * 0.6f, tipSize * 1.2f, tipSize * 1.2f)
                shapes.end()
            }

            ToolMode.ROTATE -> {
                // Live translucent gold wedge arc while dragging rotation ring
                if (activeAxis == GizmoAxis.ROTATE_RING && abs(rotateDeltaDeg) > 0.1f) {
                    shapes.begin(ShapeRenderer.ShapeType.Filled)
                    shapes.setColor(1.0f, 0.82f, 0.25f, 0.32f)
                    shapes.arc(x, y, handleLen, rotateStartAngleDeg, rotateDeltaDeg, 36)
                    shapes.end()
                }

                // Crisp circular ring + 15-degree tick marks + current rotation pointer
                shapes.begin(ShapeRenderer.ShapeType.Line)
                if (activeAxis == GizmoAxis.ROTATE_RING) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.32f, 0.75f, 1.0f, 0.96f)
                shapes.circle(x, y, handleLen, 56)
                shapes.circle(x, y, handleLen * 0.96f, 56)

                // 24 tick marks around ring (15° increments)
                for (i in 0 until 24) {
                    val a = i * (PI / 12.0)
                    val inner = if (i % 6 == 0) handleLen * 0.84f else handleLen * 0.91f
                    shapes.setColor(0.85f, 0.92f, 1.0f, if (i % 6 == 0) 0.75f else 0.35f)
                    shapes.line(
                        x + cos(a).toFloat() * inner,
                        y + sin(a).toFloat() * inner,
                        x + cos(a).toFloat() * handleLen,
                        y + sin(a).toFloat() * handleLen,
                    )
                }

                // Orientation spoke showing current Z rotation
                val rotRad = wt.rotationEuler.z * MathUtil.DEG_TO_RAD
                shapes.setColor(1.0f, 0.84f, 0.25f, 0.95f)
                shapes.line(
                    x,
                    y,
                    x + cos(rotRad.toDouble()).toFloat() * handleLen,
                    y + sin(rotRad.toDouble()).toFloat() * handleLen,
                )
                shapes.end()

                // Grab knob on ring
                shapes.begin(ShapeRenderer.ShapeType.Filled)
                shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                shapes.circle(
                    x + cos(rotRad.toDouble()).toFloat() * handleLen,
                    y + sin(rotRad.toDouble()).toFloat() * handleLen,
                    tipSize * 0.42f,
                    16,
                )
                shapes.setColor(0.95f, 0.97f, 1.0f, 0.95f)
                shapes.circle(x, y, tipSize * 0.26f, 14)
                shapes.end()
            }

            ToolMode.RECT -> {
                // Interactive 4-corner + 4-edge resize handles
                val rad = wt.rotationEuler.z * MathUtil.DEG_TO_RAD
                val c = cos(rad.toDouble()).toFloat()
                val s = sin(rad.toDouble()).toFloat()
                fun pt(lx: Float, ly: Float): Pair<Float, Float> =
                    (x + lx * c - ly * s) to (y + lx * s + ly * c)

                val handles = listOf(
                    GizmoAxis.RECT_TL to pt(-hw, hh),
                    GizmoAxis.RECT_TR to pt(hw, hh),
                    GizmoAxis.RECT_BL to pt(-hw, -hh),
                    GizmoAxis.RECT_BR to pt(hw, -hh),
                    GizmoAxis.RECT_L to pt(-hw, 0f),
                    GizmoAxis.RECT_R to pt(hw, 0f),
                    GizmoAxis.RECT_T to pt(0f, hh),
                    GizmoAxis.RECT_B to pt(0f, -hh),
                )
                val hs = tipSize * 0.72f
                shapes.begin(ShapeRenderer.ShapeType.Filled)
                for ((axis, pos) in handles) {
                    if (activeAxis == axis) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                    else shapes.setColor(0.32f, 0.76f, 1.0f, 1f)
                    shapes.rect(pos.first - hs * 0.5f, pos.second - hs * 0.5f, hs, hs)
                }
                // Center pivot circle
                shapes.setColor(1f, 1f, 1f, 0.9f)
                shapes.circle(x, y, hs * 0.35f, 16)
                shapes.end()
            }

            else -> Unit
        }
        lastDrawCalls++
    }

    override fun dispose() {
        batch.dispose()
        shapes.dispose()
        particlePools.clear()
        emissionAccumulators.clear()
    }
}
