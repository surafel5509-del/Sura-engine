package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.ModelBatch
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
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.scene.Scene
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.runtime.gdx.assets.GdxAssetCache

/**
 * Real libGDX G3D 3D Scene Renderer.
 * Supported verified features:
 * - Procedural primitives (Box, Sphere, Cylinder, Cone, Plane)
 * - Imported .obj, .g3dj, and .g3db 3D models via GdxAssetCache
 * - Diffuse/Specular/Shininess/Texture/Opacity materials
 * - Ambient, Directional, Point, and Spot lighting (libGDX G3D Environment)
 * - Skeletal/Node animations for G3DJ/G3DB models via AnimationController
 * - XZ ground grid, 3D selection bounds, and 3D XYZ gizmo handles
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
        selectedIds: Set<String>,
        activeTool: ToolMode,
        showGrid: Boolean,
        debugBounds: Boolean,
        deltaSeconds: Float,
    ) {
        lastDrawCalls = 0
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)

        // 1. Rebuild Environment lighting from Scene lights
        rebuildEnvironment(scene)

        // 2. Render 3D Ground Grid & World Axes in Edit mode
        if (mode == EngineMode.EDIT && showGrid) {
            renderGrid3D(camera)
        }

        // 3. Render MeshRenderer3D instances via ModelBatch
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

            // Apply World Transform
            val wt = scene.getWorldTransform(go.id)
            cached.instance.transform.idt()
                .translate(wt.position.x, wt.position.y, wt.position.z)
                .rotate(Vector3.Y, wt.rotationEuler.y)
                .rotate(Vector3.X, wt.rotationEuler.x)
                .rotate(Vector3.Z, wt.rotationEuler.z)
                .scale(wt.scale.x, wt.scale.y, wt.scale.z)

            // Apply Material attributes
            applyMaterial(cached.instance, mesh)

            // Update G3D AnimationController if model contains skeletal/node animation
            if (mode == EngineMode.PLAY) {
                cached.animController?.update(deltaSeconds)
            }

            modelBatch.render(cached.instance, environment)
            lastDrawCalls++
        }
        modelBatch.end()

        // Evict deleted object instances
        instanceCache.keys.retainAll(activeIds)

        // 4. Selection bounding boxes & 3D Transform Gizmos
        if (mode == EngineMode.EDIT || debugBounds) {
            render3DOverlays(scene, camera, selectedIds, activeTool, debugBounds)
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
            environment.add(DirectionalLight().set(0.85f, 0.85f, 0.88f, -0.5f, -0.9f, -0.4f))
        }
    }

    private fun applyMaterial(instance: ModelInstance, mesh: MeshRendererComponent) {
        val tex = if (mesh.diffuseTexturePath.isNotBlank()) assetCache.getTexture(mesh.diffuseTexturePath) else null
        for (mat in instance.materials) {
            mat.set(ColorAttribute.createDiffuse(mesh.diffuseColor.r, mesh.diffuseColor.g, mesh.diffuseColor.b, 1f))
            mat.set(ColorAttribute.createSpecular(mesh.specularColor.r, mesh.specularColor.g, mesh.specularColor.b, 1f))
            mat.set(FloatAttribute.createShininess(mesh.shininess.coerceIn(1f, 128f)))
            if (tex != null) {
                mat.set(TextureAttribute.createDiffuse(tex))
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
            shapes.setColor(if (major) 0.27f else 0.19f, if (major) 0.30f else 0.21f, if (major) 0.35f else 0.25f, 1f)
            shapes.line(f, 0f, -half.toFloat(), f, 0f, half.toFloat())
            shapes.line(-half.toFloat(), 0f, f, half.toFloat(), 0f, f)
        }
        // World XYZ axes
        shapes.setColor(0.76f, 0.32f, 0.32f, 1f); shapes.line(0f, 0.01f, 0f, 4f, 0.01f, 0f)
        shapes.setColor(0.32f, 0.68f, 0.43f, 1f); shapes.line(0f, 0f, 0f, 0f, 4f, 0f)
        shapes.setColor(0.31f, 0.50f, 0.74f, 1f); shapes.line(0f, 0.01f, 0f, 0f, 0.01f, 4f)
        shapes.end()
        lastDrawCalls++
    }

    private fun render3DOverlays(
        scene: Scene,
        camera: Camera,
        selectedIds: Set<String>,
        tool: ToolMode,
        debugBounds: Boolean,
    ) {
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val isSelected = selectedIds.contains(go.id)
            if (!isSelected && !debugBounds) continue
            val bounds = Collision3DSystem.computeWorldBounds(scene, go)
            if (isSelected) shapes.setColor(0.29f, 0.48f, 0.71f, 1f)
            else shapes.setColor(0.31f, 0.55f, 0.38f, 0.7f)
            shapes.box(
                bounds.min.x,
                bounds.min.y,
                bounds.max.z,
                bounds.max.x - bounds.min.x,
                bounds.max.y - bounds.min.y,
                bounds.max.z - bounds.min.z,
            )
        }

        // Primary 3D XYZ gizmo
        val primary = selectedIds.lastOrNull()?.let { scene.getObject(it) }
        if (primary != null && tool != ToolMode.SELECT) {
            val wt = scene.getWorldTransform(primary.id)
            val p = wt.position
            val len = 1.8f
            shapes.setColor(0.84f, 0.32f, 0.32f, 1f); shapes.line(p.x, p.y, p.z, p.x + len, p.y, p.z)
            shapes.setColor(0.33f, 0.74f, 0.44f, 1f); shapes.line(p.x, p.y, p.z, p.x, p.y + len, p.z)
            shapes.setColor(0.31f, 0.52f, 0.78f, 1f); shapes.line(p.x, p.y, p.z, p.x, p.y, p.z + len)
        }
        shapes.end()
        lastDrawCalls++
    }

    override fun dispose() {
        modelBatch.dispose()
        shapes.dispose()
        instanceCache.clear()
    }
}
