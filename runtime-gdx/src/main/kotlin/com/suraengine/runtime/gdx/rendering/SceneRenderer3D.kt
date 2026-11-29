package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.g3d.environment.PointLight
import com.badlogic.gdx.graphics.g3d.environment.SpotLight
import com.badlogic.gdx.graphics.g3d.utils.AnimationController
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.LightType
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.components.TextureWrapMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.scene.Scene
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Real libGDX G3D 3D Scene Renderer supporting:
 * - Procedural primitives & imported OBJ / G3DJ / G3DB 3D models
 * - Textured Diffuse/Specular/Shininess/Opacity materials with Filter/Wrap control
 * - Ambient, Directional, Point, and Spot lighting
 * - Full 3D Move (X/Y/Z arrows), Rotate (3 orthogonal 3D rings X/Y/Z), and Scale (X/Y/Z cube tips) gizmos
 */
class SceneRenderer3D(
    private val assetCache: GdxAssetCache,
) : Disposable {
    private val modelBatch = ModelBatch()
    private val shapes = ShapeRenderer()
    private val environment = Environment()

    private data class CachedInstance(
        val key: String,
        val instance: ModelInstance,
        val animController: AnimationController?,
    )

    private val instanceCache = LinkedHashMap<String, CachedInstance>()

    var lastDrawCalls: Int = 0
        private set

    fun render(
        scene: Scene,
        camera: Camera,
        mode: EngineMode,
        showEditorOverlays: Boolean,
        selectedIds: Set<String>,
        activeTool: ToolMode,
        activeGizmoAxis: GizmoAxis,
        showGrid: Boolean,
        debugBounds: Boolean,
        deltaSeconds: Float,
    ) {
        lastDrawCalls = 0
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)

        rebuildEnvironment(scene)

        if (mode == EngineMode.EDIT && showEditorOverlays && showGrid) {
            renderGrid3D(camera)
        }

        modelBatch.begin(camera)
        val activeIds = HashSet<String>()
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val mesh = go.getComponent<MeshRendererComponent>()?.takeIf { it.enabled } ?: continue
            activeIds.add(go.id)

            val modelKey = if (mesh.primitiveType == PrimitiveMeshType.CUSTOM_MODEL && mesh.modelAssetPath.isNotBlank()) {
                "model:${mesh.modelAssetPath}"
            } else {
                "prim:${mesh.primitiveType.name}"
            }

            val cached = instanceCache[go.id]?.takeIf { it.key == modelKey } ?: run {
                val model = if (mesh.primitiveType == PrimitiveMeshType.CUSTOM_MODEL && mesh.modelAssetPath.isNotBlank()) {
                    assetCache.getModel(mesh.modelAssetPath) ?: assetCache.getPrimitiveModel(PrimitiveMeshType.BOX)
                } else {
                    assetCache.getPrimitiveModel(mesh.primitiveType)
                }
                val inst = ModelInstance(model)
                val anim = if (inst.animations.size > 0) {
                    AnimationController(inst).apply {
                        val animId = mesh.animationName.takeIf { it.isNotBlank() } ?: inst.animations.first().id
                        runCatching { setAnimation(animId, -1) }
                    }
                } else {
                    null
                }
                CachedInstance(modelKey, inst, anim).also { instanceCache[go.id] = it }
            }

            val wt = scene.getWorldTransform(go.id)
            cached.instance.transform.idt()
                .translate(wt.position.x, wt.position.y, wt.position.z)
                .rotate(Vector3.Y, wt.rotationEuler.y)
                .rotate(Vector3.X, wt.rotationEuler.x)
                .rotate(Vector3.Z, wt.rotationEuler.z)
                .scale(wt.scale.x, wt.scale.y, wt.scale.z)

            applyMaterial(cached.instance, mesh)

            if (mode == EngineMode.PLAY) {
                cached.animController?.update(deltaSeconds)
            }

            modelBatch.render(cached.instance, environment)
            lastDrawCalls++
        }
        modelBatch.end()

        instanceCache.keys.retainAll(activeIds)

        if ((mode == EngineMode.EDIT && showEditorOverlays) || debugBounds) {
            render3DOverlays(scene, camera, selectedIds, activeTool, activeGizmoAxis, debugBounds)
        }
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
    }

    private fun rebuildEnvironment(scene: Scene) {
        environment.clear()
        environment.set(
            ColorAttribute(
                ColorAttribute.AmbientLight,
                scene.ambientLight.r,
                scene.ambientLight.g,
                scene.ambientLight.b,
                1f,
            ),
        )
        var addedAnyLight = false
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val lc = go.getComponent<LightComponent>()?.takeIf { it.enabled } ?: continue
            val wt = scene.getWorldTransform(go.id)
            val c = Color(lc.color.r, lc.color.g, lc.color.b, 1f)
            when (lc.lightType) {
                LightType.DIRECTIONAL -> {
                    environment.add(
                        DirectionalLight().set(
                            c.r * lc.intensity,
                            c.g * lc.intensity,
                            c.b * lc.intensity,
                            lc.direction.x,
                            lc.direction.y,
                            lc.direction.z,
                        ),
                    )
                    addedAnyLight = true
                }
                LightType.POINT -> {
                    environment.add(
                        PointLight().set(
                            c.r,
                            c.g,
                            c.b,
                            wt.position.x,
                            wt.position.y,
                            wt.position.z,
                            lc.intensity * lc.range,
                        ),
                    )
                    addedAnyLight = true
                }
                LightType.SPOT -> {
                    environment.add(
                        SpotLight().set(
                            c.r,
                            c.g,
                            c.b,
                            wt.position.x,
                            wt.position.y,
                            wt.position.z,
                            lc.direction.x,
                            lc.direction.y,
                            lc.direction.z,
                            lc.intensity * lc.range,
                            lc.spotAngle,
                            1f,
                        ),
                    )
                    addedAnyLight = true
                }
                LightType.LIGHT_2D_RADIAL -> Unit
            }
        }
        if (!addedAnyLight) {
            environment.add(DirectionalLight().set(0.88f, 0.88f, 0.92f, -0.5f, -0.9f, -0.4f))
        }
    }

    private fun applyMaterial(instance: ModelInstance, mesh: MeshRendererComponent) {
        val tex = if (mesh.diffuseTexturePath.isNotBlank()) {
            assetCache.getTexture(mesh.diffuseTexturePath, mesh.filterMode, TextureWrapMode.REPEAT)
        } else {
            null
        }
        for (mat in instance.materials) {
            mat.set(ColorAttribute.createDiffuse(mesh.diffuseColor.r, mesh.diffuseColor.g, mesh.diffuseColor.b, 1f))
            mat.set(ColorAttribute.createSpecular(mesh.specularColor.r, mesh.specularColor.g, mesh.specularColor.b, 1f))
            mat.set(FloatAttribute.createShininess(mesh.shininess.coerceIn(1f, 128f)))
            if (tex != null) {
                val ta = TextureAttribute.createDiffuse(tex).apply {
                    scaleU = mesh.tilingX.coerceAtLeast(0.05f)
                    scaleV = mesh.tilingY.coerceAtLeast(0.05f)
                }
                mat.set(ta)
            } else {
                mat.remove(TextureAttribute.Diffuse)
            }
            if (mesh.opacity < 0.99f) {
                mat.set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, mesh.opacity.coerceIn(0f, 1f)))
            } else {
                mat.remove(BlendingAttribute.Type)
            }
        }
    }

    private fun renderGrid3D(camera: Camera) {
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        val half = 16
        for (i in -half..half) {
            val f = i.toFloat()
            val major = i % 4 == 0
            shapes.setColor(if (major) 0.30f else 0.20f, if (major) 0.34f else 0.22f, if (major) 0.40f else 0.27f, 1f)
            shapes.line(f, 0f, -half.toFloat(), f, 0f, half.toFloat())
            shapes.line(-half.toFloat(), 0f, f, half.toFloat(), 0f, f)
        }
        shapes.setColor(0.85f, 0.32f, 0.32f, 1f); shapes.line(0f, 0.01f, 0f, 4f, 0.01f, 0f)
        shapes.setColor(0.32f, 0.78f, 0.44f, 1f); shapes.line(0f, 0f, 0f, 0f, 4f, 0f)
        shapes.setColor(0.32f, 0.56f, 0.88f, 1f); shapes.line(0f, 0.01f, 0f, 0f, 0.01f, 4f)
        shapes.end()
        lastDrawCalls++
    }

    private fun render3DOverlays(
        scene: Scene,
        camera: Camera,
        selectedIds: Set<String>,
        tool: ToolMode,
        activeAxis: GizmoAxis,
        debugBounds: Boolean,
    ) {
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val isSelected = selectedIds.contains(go.id)
            if (!isSelected && !debugBounds) continue
            val bounds = Collision3DSystem.computeWorldBounds(scene, go)
            if (isSelected) shapes.setColor(0.32f, 0.72f, 1.0f, 1f)
            else shapes.setColor(0.31f, 0.65f, 0.42f, 0.7f)
            shapes.box(
                bounds.min.x,
                bounds.min.y,
                bounds.max.z,
                bounds.max.x - bounds.min.x,
                bounds.max.y - bounds.min.y,
                bounds.max.z - bounds.min.z,
            )
        }
        shapes.end()

        val primary = selectedIds.lastOrNull()?.let { scene.getObject(it) } ?: return
        if (tool == ToolMode.SELECT || tool == ToolMode.TILE_PAINT || tool == ToolMode.TILE_ERASE) {
            lastDrawCalls++
            return
        }

        // Draw 3D gizmos on top of geometry so handles are always visible
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        val wt = scene.getWorldTransform(primary.id)
        val p = wt.position
        val distToCam = camera.position.dst(p.x, p.y, p.z).coerceIn(3f, 60f)
        val len = distToCam * 0.19f
        val tip = len * 0.14f

        shapes.begin(ShapeRenderer.ShapeType.Line)
        when (tool) {
            ToolMode.MOVE, ToolMode.SCALE -> {
                // X axis (Red)
                if (activeAxis == GizmoAxis.X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                shapes.line(p.x, p.y, p.z, p.x + len, p.y, p.z)
                shapes.box(p.x + len - tip * 0.5f, p.y - tip * 0.5f, p.z + tip * 0.5f, tip, tip, tip)

                // Y axis (Green)
                if (activeAxis == GizmoAxis.Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                shapes.line(p.x, p.y, p.z, p.x, p.y + len, p.z)
                shapes.box(p.x - tip * 0.5f, p.y + len - tip * 0.5f, p.z + tip * 0.5f, tip, tip, tip)

                // Z axis (Blue)
                if (activeAxis == GizmoAxis.Z) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.31f, 0.62f, 0.98f, 1f)
                shapes.line(p.x, p.y, p.z, p.x, p.y, p.z + len)
                shapes.box(p.x - tip * 0.5f, p.y - tip * 0.5f, p.z + len + tip * 0.5f, tip, tip, tip)

                // Center cube
                if (activeAxis == GizmoAxis.CENTER) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.97f, 1.0f, 1f)
                shapes.box(p.x - tip * 0.55f, p.y - tip * 0.55f, p.z + tip * 0.55f, tip * 1.1f, tip * 1.1f, tip * 1.1f)
            }
            ToolMode.ROTATE -> {
                val segs = 48
                // X-axis ring (in YZ plane - Red)
                if (activeAxis == GizmoAxis.ROTATE_X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                drawRing3D(p.x, p.y, p.z, len, segs, plane = 0)

                // Y-axis ring (in XZ plane - Green)
                if (activeAxis == GizmoAxis.ROTATE_Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                drawRing3D(p.x, p.y, p.z, len, segs, plane = 1)

                // Z-axis ring (in XY plane - Blue)
                if (activeAxis == GizmoAxis.ROTATE_Z) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.31f, 0.62f, 0.98f, 1f)
                drawRing3D(p.x, p.y, p.z, len, segs, plane = 2)
            }
            else -> Unit
        }
        shapes.end()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        lastDrawCalls++
    }

    private fun drawRing3D(cx: Float, cy: Float, cz: Float, r: Float, segs: Int, plane: Int) {
        var prevX = 0f; var prevY = 0f; var prevZ = 0f
        for (i in 0..segs) {
            val a = (i.toDouble() / segs) * 2.0 * PI
            val ca = cos(a).toFloat() * r
            val sa = sin(a).toFloat() * r
            val x = when (plane) { 0 -> cx; 1 -> cx + ca; else -> cx + ca }
            val y = when (plane) { 0 -> cy + ca; 1 -> cy; else -> cy + sa }
            val z = when (plane) { 0 -> cz + sa; 1 -> cz + sa; else -> cz }
            if (i > 0) shapes.line(prevX, prevY, prevZ, x, y, z)
            prevX = x; prevY = y; prevZ = z
        }
    }

    override fun dispose() {
        modelBatch.dispose()
        shapes.dispose()
        instanceCache.clear()
    }
}
