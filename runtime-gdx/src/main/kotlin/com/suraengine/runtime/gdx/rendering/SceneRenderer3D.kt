package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.graphics.g3d.environment.DirectionalShadowLight
import com.badlogic.gdx.graphics.g3d.environment.PointLight
import com.badlogic.gdx.graphics.g3d.environment.SpotLight
import com.badlogic.gdx.graphics.g3d.utils.AnimationController
import com.badlogic.gdx.graphics.g3d.utils.DepthShaderProvider
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.utils.Disposable
import com.suraengine.core.components.CameraComponent
import com.suraengine.core.components.CameraProjection
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.LightType
import com.suraengine.core.components.MaterialShadingMode
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.components.TextureWrapMode
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.Vec3
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.ViewportShadingMode
import com.suraengine.runtime.gdx.assets.CpuSkinner
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import com.suraengine.runtime.gdx.assets.Animation3DPlayer
import com.suraengine.runtime.gdx.assets.GlbAnimationPlayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * SURA STUDIO v3.0 libGDX G3D renderer.
 *
 *  - Procedural gradient sky dome driven by the scene SkyPreset (top / horizon / ground + sun disc)
 *  - Real `DirectionalShadowLight` shadow mapping with automatic GLES fallback
 *  - Ambient + directional + point + spot lighting, materials derived from PBR metallic/roughness
 *  - Distance fog approximation with per-object atmospheric blending
 *  - Unity-style viewport shading modes (Shaded / Unlit / Flat / Clay / Wireframe)
 *  - Editor gizmos: transform handles, selection bounds, light icons, camera frustums
 */
class SceneRenderer3D(
    private val assetCache: GdxAssetCache,
) : Disposable {
    private val modelBatch = ModelBatch()
    private val shadowBatch = ModelBatch(DepthShaderProvider())
    private val shapes = ShapeRenderer()
    private val environment = Environment()

    private var shadowLight: DirectionalShadowLight? = null
    private var shadowSupported = false

    private data class CachedInstance(
        val key: String,
        val instance: ModelInstance,
        val animController: AnimationController?,
        val glbPlayer: GlbAnimationPlayer? = null,
        val glbSkinner: CpuSkinner? = null,
        /** Engine-driven skeletal player (AnimatorComponent + .suraanim3d clips). */
        val anim3D: Animation3DPlayer? = null,
        /** Clip name last known to be requested by the AnimatorComponent. */
        var requestedClip: String? = null,
        /** Previous frame world position, used to derive locomotion speed for state machines. */
        var lastPosition: Vector3? = null,
    )

    private val instanceCache = LinkedHashMap<String, CachedInstance>()

    private var currentScene: Scene? = null
    private var cameraPosition: Vector3? = null

    private val tmpVec = Vector3()
    private val tmpDir = Vector3()
    private val shadowCenter = Vector3()
    private val tmpBounds = BoundingBox()
    /** Cached local-space bounds per shared [Model] so culling never re-scans meshes each frame. */
    private val modelBoundsCache = java.util.IdentityHashMap<Model, BoundingBox>()
    private val materialColor = Color()
    private val fogTint = Color()
    private companion object {
        /** `MeshRendererComponent.diffuseColor` default — means "no tint" once a texture is set. */
        const val DEFAULT_MESH_ALBEDO_HEX = "#7D8DA3"
    }
    private val sunCore = Color()

    var lastDrawCalls: Int = 0
        private set

    /** Number of scene lights submitted to the shader this frame (debug stats). */
    var activeLightCount: Int = 0
        private set

    /** True when the last frame actually rendered a shadow map pass. */
    var shadowsActive: Boolean = false
        private set

    /** Objects skipped this frame by frustum / draw-distance culling (debug stats). */
    var culledInstanceCount: Int = 0
        private set

    /** Objects actually submitted to the 3D batch this frame. */
    var renderedInstanceCount: Int = 0
        private set

    /** Triangles submitted this frame (profiler). */
    var lastTriangleCount: Int = 0
        private set

    /** Shadow map edge size currently bound (256..4096). */
    var shadowMapResolution: Int = 1024
        private set

    /**
     * Rebuilds the directional shadow map at a new resolution. Called from the graphics preset and
     * the Settings dialog; a no-op when the GPU cannot do shadow mapping at all.
     */
    fun setShadowResolution(resolution: Int) {
        val size = resolution.coerceIn(256, 4096)
        if (size == shadowMapResolution && shadowLight != null) return
        shadowMapResolution = size
        if (!shadowSupported) return
        runCatching {
            shadowLight?.dispose()
            val light = DirectionalShadowLight(size, size, 70f, 70f, 1f, 220f)
            shadowLight = light
            environment.shadowMap = light
        }.onFailure { shadowSupported = false }
    }

    /** Drops cached local bounds after a model is edited / reloaded (3D Model Editor writes). */
    fun clearBoundsCache() = modelBoundsCache.clear()

    /** Effective renderer path: "GLES 3.0" when a core-profile context is active. */
    val glesLevel: String
        get() = if (shadowSupported) "GLES 3.0" else "GLES 2.0"

    init {
        val candidate = if (runCatching { Gdx.graphics.isGL30Available() }.getOrDefault(false)) {
            runCatching {
                DirectionalShadowLight(1024, 1024, 70f, 70f, 1f, 220f)
            }.getOrNull()
        } else {
            null
        }
        shadowLight = candidate
        shadowSupported = candidate != null
        if (candidate != null) {
            // Keep the shadow map bound for the whole session so the shader variant never changes.
            runCatching { environment.shadowMap = candidate }.onFailure { shadowSupported = false }
        }
    }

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
        shadingMode: ViewportShadingMode = ViewportShadingMode.SHADED,
        frustumCulling: Boolean = true,
        drawDistance: Float = 260f,
        shadowDistance: Float = 96f,
        shadowResolution: Int = 0,
    ) {
        lastDrawCalls = 0
        culledInstanceCount = 0
        renderedInstanceCount = 0
        lastTriangleCount = 0
        if (shadowResolution > 0) setShadowResolution(shadowResolution)
        currentScene = scene
        cameraPosition = camera.position
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)

        val unlitViewport = shadingMode == ViewportShadingMode.UNLIT || shadingMode == ViewportShadingMode.CLAY
        rebuildEnvironment(scene, unlitViewport)
        renderSky(scene, camera)

        if (mode == EngineMode.EDIT && showEditorOverlays && showGrid) {
            renderGrid3D(camera, scene)
        }

        val wireframeViewport = shadingMode == ViewportShadingMode.WIREFRAME
        val instances = LinkedHashMap<String, Pair<ModelInstance, MeshRendererComponent>>()
        if (!wireframeViewport) {
            collectInstances(scene, camera, mode, deltaSeconds, shadingMode, frustumCulling, drawDistance, instances)
        }
        renderWireframeObjects(scene, camera, wireframeViewport)

        if (!wireframeViewport) {
            // ---- Directional shadow pass ----
            val light = shadowLight
            if (shadowSupported && light != null) {
                shadowCenter.set(camera.position).add(tmpDir.set(camera.direction).scl(24f))
                shadowCenter.x = Math.round(shadowCenter.x / 2f) * 2f
                shadowCenter.z = Math.round(shadowCenter.z / 2f) * 2f
                runCatching {
                    light.begin(shadowCenter, camera.direction)
                    shadowBatch.begin(light.camera)
                    if (scene.shadowsEnabled) {
                        val maxShadowDist = shadowDistance.coerceIn(10f, 600f)
                        for ((_, pair) in instances) {
                            if (!pair.second.castShadows) continue
                            val inst = pair.first
                            val dx = inst.transform.getTranslation(tmpVec).x - shadowCenter.x
                            val dz = tmpVec.z - shadowCenter.z
                            if (dx * dx + dz * dz > maxShadowDist * maxShadowDist) continue
                            shadowBatch.render(inst)
                        }
                    }
                    shadowBatch.end()
                    light.end()
                }.onFailure { shadowSupported = false }
                shadowsActive = shadowSupported && scene.shadowsEnabled
            }

            modelBatch.begin(camera)
            for ((_, pair) in instances) {
                modelBatch.render(pair.first, environment)
                lastDrawCalls++
            }
            modelBatch.end()

            instanceCache.keys.retainAll(instances.keys)
        }

        if ((mode == EngineMode.EDIT && showEditorOverlays) || debugBounds) {
            render3DOverlays(scene, camera, selectedIds, activeTool, activeGizmoAxis, debugBounds)
        }
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
    }

    // =========================================================================
    // Instance collection & material derivation
    // =========================================================================

    private fun collectInstances(
        scene: Scene,
        camera: Camera,
        mode: EngineMode,
        deltaSeconds: Float,
        shadingMode: ViewportShadingMode,
        frustumCulling: Boolean,
        drawDistance: Float,
        out: LinkedHashMap<String, Pair<ModelInstance, MeshRendererComponent>>,
    ) {
        val maxDistance = drawDistance.coerceIn(40f, 4000f)
        val maxDistanceSq = maxDistance * maxDistance
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val mesh = go.getComponent<MeshRendererComponent>()?.takeIf { it.enabled } ?: continue
            if (mesh.shadingMode == MaterialShadingMode.WIREFRAME || mesh.wireframe) continue

            // A SkeletalAnimatorComponent added/removed after the instance was cached must rebuild the
            // cached entry so the rig starts (or stops) animating without a scene reload.
            instanceCache[go.id]?.let { existing ->
                val hasSkeletal = go.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()
                    ?.takeIf { it.enabled && it.hasClips } != null
                if (hasSkeletal != (existing.anim3D != null)) instanceCache.remove(go.id)
            }

            val usesCustomModel = mesh.primitiveType == PrimitiveMeshType.CUSTOM_MODEL && mesh.modelAssetPath.isNotBlank()
            val modelKey = if (usesCustomModel) "model:${mesh.modelAssetPath}" else "prim:${mesh.primitiveType.name}"

            val cached = instanceCache[go.id]?.takeIf { it.key == modelKey } ?: run {
                // GLB models are built by the native importer and carry their own clip player/skinner.
                val glb = if (usesCustomModel) assetCache.getGlbModel(mesh.modelAssetPath) else null
                val model = when {
                    glb != null -> glb.model
                    usesCustomModel -> assetCache.getModel(mesh.modelAssetPath) ?: assetCache.getPrimitiveModel(PrimitiveMeshType.BOX)
                    else -> assetCache.getPrimitiveModel(mesh.primitiveType)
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
                val glbPlayer = glb?.takeIf { it.asset.animations.isNotEmpty() }?.let { built ->
                    GlbAnimationPlayer(built).apply {
                        val requested = mesh.animationName.takeIf { it.isNotBlank() }
                        if (requested != null) play(requested) else play(0)
                        loop = true
                    }
                }
                val glbSkinner = glb?.takeIf { it.skinned.isNotEmpty() }?.let { CpuSkinner(it) }
                // Engine animation system: takes over from the raw glTF player when the object owns
                // AnimatorComponent clip assets (cross-fades, state machine, root motion).
                val animator = go.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()
                    ?.takeIf { it.enabled && it.hasClips }
                val anim3D = if (animator != null) {
                    val clips = assetCache.getAnimationClips3D(animator.validClipPaths())
                    if (clips.isEmpty()) {
                        null
                    } else {
                        Animation3DPlayer(clips, inst).apply {
                            speed = animator.speed
                            loop = animator.loop
                            setRootMotionBone(animator.rootMotionBone)
                            val machine = if (animator.stateMachinePath.isNotBlank()) {
                                com.suraengine.core.animation3d.AnimationStateMachineStore.load(
                                    assetCache.projectDirectory()?.resolve(animator.stateMachinePath),
                                    clips,
                                )
                            } else {
                                Animation3DPlayer.locomotionMachine(clips)
                            }
                            if (machine != null) useStateMachine(machine)
                            val requested = animator.defaultClip.takeIf { it.isNotBlank() }
                            if (requested != null && machine == null) play(requested)
                            if (animator.playOnAwake) resume() else pause()
                        }
                    }
                } else {
                    null
                }
                CachedInstance(
                    key = modelKey,
                    instance = inst,
                    animController = anim,
                    glbPlayer = if (anim3D != null) null else glbPlayer,
                    glbSkinner = if (anim3D != null) null else glbSkinner,
                    anim3D = anim3D,
                ).also { instanceCache[go.id] = it }
            }

            val wt = scene.getWorldTransform(go.id)
            cached.instance.transform.idt()
                .translate(wt.position.x, wt.position.y, wt.position.z)
                .rotate(Vector3.Y, wt.rotationEuler.y)
                .rotate(Vector3.X, wt.rotationEuler.x)
                .rotate(Vector3.Z, wt.rotationEuler.z)
                .scale(wt.scale.x, wt.scale.y, wt.scale.z)

            // ---- Culling: draw distance first (cheap), then frustum (Unity-style) ----
            if (cameraPosition != null) {
                val cdx = wt.position.x - cameraPosition!!.x
                val cdy = wt.position.y - cameraPosition!!.y
                val cdz = wt.position.z - cameraPosition!!.z
                if (cdx * cdx + cdy * cdy + cdz * cdz > maxDistanceSq) {
                    culledInstanceCount++
                    continue
                }
            }
            if (frustumCulling) {
                val visible = try {
                    val local = modelBoundsCache[cached.instance.model]
                        ?: cached.instance.model.calculateBoundingBox(BoundingBox())
                            .also { modelBoundsCache[cached.instance.model] = it }
                    tmpBounds.set(local).mul(cached.instance.transform)
                    camera.frustum.boundsInFrustum(tmpBounds)
                } catch (ignored: Exception) {
                    true
                }
                if (!visible) {
                    culledInstanceCount++
                    continue
                }
            }
            renderedInstanceCount++
            lastTriangleCount += triangleCountOf(cached.instance)

            applyMaterial(cached.instance, mesh, shadingMode, wt.position)

            if (mode == EngineMode.PLAY) {
                cached.animController?.update(deltaSeconds)
            }
            // glTF clips + CPU skinning run in edit and play mode so the viewport previews the rig.
            cached.glbPlayer?.let { player ->
                player.update(deltaSeconds, cached.instance)
                cached.glbSkinner?.update(cached.instance)
            }

            // Engine animation system (AnimatorComponent) — edit-mode preview and PLAY playback.
            cached.anim3D?.let { player ->
                val animator = go.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()
                if (animator != null) {
                    player.speed = animator.speed
                    player.loop = animator.loop
                    if (animator.isPlaying && !player.playing) player.resume()
                    val requested = animator.defaultClip.takeIf { it.isNotBlank() }
                    if (requested != null && requested != cached.requestedClip && player.hasClip(requested) && player.machine == null) {
                        player.play(requested, animator.crossFadeSeconds)
                        cached.requestedClip = requested
                    }
                    if (player.machine != null) {
                        // Locomotion hook: measured horizontal speed feeds the state machine's
                        // `speed` parameter, so idle → walk → run happens automatically.
                        val previous = cached.lastPosition
                        val speed = if (previous != null && deltaSeconds > 0.0001f) {
                            kotlin.math.hypot(wt.position.x - previous.x, wt.position.z - previous.z) / deltaSeconds
                        } else {
                            0f
                        }
                        player.setStateMachineParameter("speed", speed * animator.locomotionSpeedScale)
                        cached.lastPosition = Vector3(wt.position.x, wt.position.y, wt.position.z)
                    }
                }
                player.update(deltaSeconds)
                if (animator != null && animator.applyRootMotion) {
                    val (dx, dz) = player.consumeRootMotion()
                    if (dx != 0f || dz != 0f) {
                        val t = go.transform
                        t.position = com.suraengine.core.math.Vec3(
                            t.position.x + dx * t.scale.x,
                            t.position.y,
                            t.position.z + dz * t.scale.z,
                        )
                    }
                }
            }

            out[go.id] = cached.instance to mesh
        }
    }

    private fun triangleCountOf(instance: ModelInstance): Int = runCatching {
        var indices = 0
        val nodes = instance.model.nodes
        for (i in 0 until nodes.size) {
            val node = nodes.get(i)
            for (p in 0 until node.parts.size) {
                indices += node.parts.get(p).meshPart.size
            }
        }
        indices / 3
    }.getOrDefault(0)

    private fun isImportedGlb(mesh: MeshRendererComponent): Boolean {
        if (mesh.primitiveType != PrimitiveMeshType.CUSTOM_MODEL) return false
        val path = mesh.modelAssetPath.lowercase()
        return path.endsWith(".glb") || path.endsWith(".gltf")
    }

    /** 0 = crisp, 1 = fully swallowed by fog. */
    private fun fogFactor(scene: Scene, worldPos: Vec3): Float {
        if (!scene.fogEnabled) return 0f
        val cam = cameraPosition ?: return 0f
        val dx = worldPos.x - cam.x
        val dy = worldPos.y - cam.y
        val dz = worldPos.z - cam.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val start = scene.fogStart.coerceAtLeast(0f)
        val end = max(scene.fogEnd, start + 1f)
        return ((dist - start) / (end - start)).coerceIn(0f, 0.88f)
    }

    private fun applyMaterial(
        instance: ModelInstance,
        mesh: MeshRendererComponent,
        shadingMode: ViewportShadingMode,
        worldPosition: Vec3,
    ) {
        // Imported glTF models bring their own materials (base colour, textures, alpha mode).
        // Overwriting them here used to strip the diffuse texture every frame, which is exactly
        // why imported models rendered untextured.
        if (isImportedGlb(mesh)) return

        val scene = currentScene
        val fog = if (scene != null) fogFactor(scene, worldPosition) else 0f
        val fogColor = scene?.fogColor

        val unlitMaterial = mesh.shadingMode == MaterialShadingMode.UNLIT ||
            shadingMode == ViewportShadingMode.UNLIT ||
            shadingMode == ViewportShadingMode.CLAY
        val flatMaterial = mesh.shadingMode == MaterialShadingMode.FLAT || shadingMode == ViewportShadingMode.FLAT
        val clay = shadingMode == ViewportShadingMode.CLAY

        if (clay) {
            materialColor.set(0.82f, 0.82f, 0.84f, 1f)
        } else {
            materialColor.set(mesh.diffuseColor.r, mesh.diffuseColor.g, mesh.diffuseColor.b, 1f)
        }
        if (fog > 0f && fogColor != null) {
            fogTint.set(fogColor.r, fogColor.g, fogColor.b, 1f)
            materialColor.lerp(fogTint, fog)
        }

        val tex = if (mesh.diffuseTexturePath.isNotBlank() && !flatMaterial && !clay) {
            assetCache.getTexture(mesh.diffuseTexturePath, mesh.filterMode, TextureWrapMode.REPEAT)
        } else {
            null
        }

        // PBR metallic/roughness -> GLES-safe specular + shininess.
        val shininess = (4f + (1f - mesh.roughness.coerceIn(0f, 1f)) * 124f).coerceIn(2f, 128f)
        val specScale = 0.08f + mesh.metallic.coerceIn(0f, 1f) * 0.92f

        for (mat in instance.materials) {
            if (unlitMaterial) {
                // Fake unlit shading: route the albedo through the emissive term.
                mat.set(ColorAttribute.createDiffuse(0f, 0f, 0f, 1f))
                mat.set(ColorAttribute.createEmissive(materialColor.r, materialColor.g, materialColor.b, 1f))
                mat.set(ColorAttribute.createSpecular(0f, 0f, 0f, 1f))
                mat.set(FloatAttribute.createShininess(1f))
            } else {
                mat.set(ColorAttribute.createDiffuse(materialColor.r, materialColor.g, materialColor.b, 1f))
                mat.set(
                    ColorAttribute.createSpecular(
                        (mesh.specularColor.r * specScale).coerceIn(0f, 1f),
                        (mesh.specularColor.g * specScale).coerceIn(0f, 1f),
                        (mesh.specularColor.b * specScale).coerceIn(0f, 1f),
                        1f,
                    ),
                )
                mat.set(FloatAttribute.createShininess(shininess))
                if (mesh.emissiveIntensity > 0.001f) {
                    mat.set(
                        ColorAttribute.createEmissive(
                            (mesh.emissiveColor.r * mesh.emissiveIntensity).coerceAtMost(1f),
                            (mesh.emissiveColor.g * mesh.emissiveIntensity).coerceAtMost(1f),
                            (mesh.emissiveColor.b * mesh.emissiveIntensity).coerceAtMost(1f),
                            1f,
                        ),
                    )
                } else {
                    mat.remove(ColorAttribute.Emissive)
                }
            }

            if (tex != null) {
                // Unity semantics: the texture provides albedo, the colour is a tint. The old
                // blue-grey default (#7D8DA3) used to darken every textured surface, so treat
                // that exact default as "no tint".
                if (mesh.diffuseColor.toHexRgb().equals(DEFAULT_MESH_ALBEDO_HEX, ignoreCase = true)) {
                    mat.set(ColorAttribute.createDiffuse(1f, 1f, 1f, 1f))
                }
                val ta = TextureAttribute.createDiffuse(tex).apply {
                    scaleU = mesh.tilingX.coerceAtLeast(0.05f)
                    scaleV = mesh.tilingY.coerceAtLeast(0.05f)
                    offsetU = mesh.uvOffsetX
                    offsetV = mesh.uvOffsetY
                }
                mat.set(ta)
            } else {
                // The model (OBJ / G3DJ / G3DB) may ship its own texture: keep it instead of
                // deleting it just because the component has no explicit texture path.
                val existing = mat.get(TextureAttribute.Diffuse) as? TextureAttribute
                if (existing != null) {
                    existing.scaleU = mesh.tilingX.coerceAtLeast(0.05f)
                    existing.scaleV = mesh.tilingY.coerceAtLeast(0.05f)
                } else {
                    mat.remove(TextureAttribute.Diffuse)
                }
            }

            val alpha = mesh.opacity.coerceIn(0f, 1f) * (1f - fog * 0.55f)
            if (alpha < 0.995f) {
                mat.set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, alpha))
            } else {
                mat.remove(BlendingAttribute.Type)
            }
        }
    }

    // =========================================================================
    // Environment / lighting
    // =========================================================================

    private fun rebuildEnvironment(scene: Scene, unlit: Boolean) {
        environment.clear()
        activeLightCount = 0
        if (shadowSupported) {
            shadowLight?.let { environment.shadowMap = it }
        }

        if (unlit) {
            environment.set(ColorAttribute(ColorAttribute.AmbientLight, 1f, 1f, 1f, 1f))
            return
        }

        environment.set(
            ColorAttribute(
                ColorAttribute.AmbientLight,
                scene.ambientLight.r,
                scene.ambientLight.g,
                scene.ambientLight.b,
                1f,
            ),
        )

        var addedDirectional = false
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
                    addedDirectional = true
                    activeLightCount++
                }
                LightType.POINT -> {
                    environment.add(
                        PointLight().set(
                            c.r * lc.intensity,
                            c.g * lc.intensity,
                            c.b * lc.intensity,
                            wt.position.x,
                            wt.position.y,
                            wt.position.z,
                            lc.range.coerceAtLeast(0.5f),
                        ),
                    )
                    activeLightCount++
                }
                LightType.SPOT -> {
                    val dir = if (lc.direction.length() < 0.001f) Vector3(0f, -0.2f, -1f)
                    else Vector3(lc.direction.x, lc.direction.y, lc.direction.z)
                    environment.add(
                        SpotLight().set(
                            c.r * lc.intensity,
                            c.g * lc.intensity,
                            c.b * lc.intensity,
                            wt.position.x,
                            wt.position.y,
                            wt.position.z,
                            dir.x,
                            dir.y,
                            dir.z,
                            lc.range.coerceAtLeast(1f),
                            lc.spotAngle.coerceIn(1f, 120f),
                            1f,
                        ),
                    )
                    activeLightCount++
                }
                LightType.LIGHT_2D_RADIAL -> Unit
            }
        }
        if (!addedDirectional) {
            environment.add(DirectionalLight().set(0.88f, 0.88f, 0.92f, -0.5f, -0.9f, -0.4f))
        }
        shadowLight?.set(1f, 1f, 1f, -0.55f, -0.9f, -0.45f)
    }

    // =========================================================================
    // Procedural sky dome
    // =========================================================================

    private fun renderSky(scene: Scene, camera: Camera) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        if (w <= 0f || h <= 0f) return

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        shapes.projectionMatrix = Matrix4().setToOrtho2D(0f, 0f, w, h)
        shapes.begin(ShapeRenderer.ShapeType.Filled)

        val top = scene.skyTopColor
        val horizon = scene.skyHorizonColor
        val ground = scene.skyGroundColor
        val horizonY = (h * 0.5f - camera.direction.y * h * 1.15f).coerceIn(-h * 3f, h * 4f)

        val bands = 40
        val skyHeight = max(1f, h - horizonY)
        for (i in 0 until bands) {
            val t0 = i.toFloat() / bands
            val t1 = (i + 1).toFloat() / bands
            val y0 = h - t0 * skyHeight
            val y1 = h - t1 * skyHeight
            shapes.setColor(
                top.r + (horizon.r - top.r) * t0,
                top.g + (horizon.g - top.g) * t0,
                top.b + (horizon.b - top.b) * t0,
                1f,
            )
            shapes.rect(0f, y1, w, y0 - y1 + 0.6f)
        }
        val groundHeight = max(1f, horizonY)
        for (i in 0 until bands) {
            val t0 = i.toFloat() / bands
            val t1 = (i + 1).toFloat() / bands
            val y0 = horizonY - t0 * groundHeight
            val y1 = horizonY - t1 * groundHeight
            shapes.setColor(
                horizon.r + (ground.r - horizon.r) * t0,
                horizon.g + (ground.g - horizon.g) * t0,
                horizon.b + (ground.b - horizon.b) * t0,
                1f,
            )
            shapes.rect(0f, y1, w, y0 - y1 + 0.6f)
        }

        // ---- Sun / moon disc with bloom ----
        val sunAz = Math.toRadians(scene.sunAzimuthDeg.toDouble())
        val sunEl = Math.toRadians(scene.sunElevationDeg.toDouble())
        tmpDir.set(
            (cos(sunEl) * sin(sunAz)).toFloat(),
            sin(sunEl).toFloat(),
            (cos(sunEl) * cos(sunAz)).toFloat(),
        )
        tmpVec.set(camera.position).add(tmpDir.scl(900f))
        camera.project(tmpVec, 0f, 0f, w, h)
        if (tmpVec.z in 0f..1f && tmpVec.x > -w * 0.4f && tmpVec.x < w * 1.4f) {
            val sx = tmpVec.x
            val sy = tmpVec.y
            sunCore.set(
                (horizon.r * 0.45f + 0.55f).coerceIn(0f, 1f),
                (horizon.g * 0.45f + 0.50f).coerceIn(0f, 1f),
                (horizon.b * 0.45f + 0.42f).coerceIn(0f, 1f),
                1f,
            )
            val radius = 44f
            for (ring in 5 downTo 1) {
                val a = 0.05f * ring
                shapes.setColor(sunCore.r, sunCore.g, sunCore.b, a)
                shapes.circle(sx, sy, radius * (1f + ring * 0.6f), 32)
            }
            shapes.setColor(sunCore.r, sunCore.g, sunCore.b, 1f)
            shapes.circle(sx, sy, radius, 36)
        }

        shapes.end()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glClear(GL20.GL_DEPTH_BUFFER_BIT)
        lastDrawCalls++
    }

    // =========================================================================
    // Wireframe & grid helpers
    // =========================================================================

    private fun renderWireframeObjects(scene: Scene, camera: Camera, viewportWireframe: Boolean) {
        var any = false
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val mesh = go.getComponent<MeshRendererComponent>()?.takeIf { it.enabled } ?: continue
            val isWireMaterial = mesh.shadingMode == MaterialShadingMode.WIREFRAME || mesh.wireframe
            if (!viewportWireframe && !isWireMaterial) continue
            shapes.setColor(0.36f, 0.82f, 1f, 0.9f)
            drawBoundsWire(scene, go)
            any = true
        }
        shapes.end()
        if (any) lastDrawCalls++
    }

    private fun renderGrid3D(camera: Camera, scene: Scene) {
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        val half = if (scene.dimensionMode == DimensionMode.MODE_3D) 20 else 16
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

    private fun drawBoundsWire(scene: Scene, go: GameObject) {
        val b = Collision3DSystem.computeWorldBounds(scene, go)
        shapes.box(
            b.min.x,
            b.min.y,
            b.max.z,
            b.max.x - b.min.x,
            b.max.y - b.min.y,
            b.max.z - b.min.z,
        )
    }

    // =========================================================================
    // Editor overlays (selection, gizmos, lights, cameras)
    // =========================================================================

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
            if (isSelected) shapes.setColor(0.32f, 0.72f, 1.0f, 1f)
            else shapes.setColor(0.31f, 0.65f, 0.42f, 0.7f)
            drawBoundsWire(scene, go)
        }

        // ---- Light gizmos ----
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val lc = go.getComponent<LightComponent>()?.takeIf { it.enabled } ?: continue
            val p = scene.getWorldTransform(go.id).position
            when (lc.lightType) {
                LightType.POINT -> {
                    shapes.setColor(1f, 0.86f, 0.42f, 0.95f)
                    ringXZ(p, 0.34f, 16)
                    ringXY(p, 0.24f, 12)
                    for (k in 0 until 6) {
                        val a = k * PI.toFloat() / 3f
                        shapes.line(p.x, p.y, p.z, p.x + cos(a) * 0.85f, p.y, p.z + sin(a) * 0.85f)
                    }
                }
                LightType.SPOT -> {
                    shapes.setColor(1f, 0.78f, 0.36f, 0.95f)
                    val dir = Vector3(lc.direction.x, lc.direction.y, lc.direction.z)
                    if (dir.len() < 0.001f) dir.set(0f, -1f, 0f)
                    dir.nor()
                    val len = lc.range.coerceIn(1f, 40f)
                    val spread = (len * tan(Math.toRadians(lc.spotAngle.toDouble() / 2.0))).toFloat()
                    val tipX = p.x + dir.x * len
                    val tipY = p.y + dir.y * len
                    val tipZ = p.z + dir.z * len
                    shapes.line(p.x, p.y, p.z, tipX, tipY, tipZ)
                    for (k in 0 until 4) {
                        val ang = k * PI.toFloat() / 2f
                        shapes.line(tipX, tipY, tipZ, tipX + cos(ang) * spread, tipY, tipZ + sin(ang) * spread)
                    }
                }
                LightType.DIRECTIONAL -> {
                    shapes.setColor(1f, 0.92f, 0.55f, 0.9f)
                    val d = Vector3(lc.direction.x, lc.direction.y, lc.direction.z)
                    if (d.len() < 0.001f) d.set(0f, -1f, 0f)
                    d.nor().scl(2.4f)
                    shapes.line(p.x, p.y, p.z, p.x + d.x, p.y + d.y, p.z + d.z)
                    ringXZ(p, 0.55f, 18)
                }
                LightType.LIGHT_2D_RADIAL -> {
                    shapes.setColor(0.55f, 0.9f, 1f, 0.9f)
                    ringXZ(p, 0.28f, 14)
                }
            }
        }

        // ---- Camera frustum gizmos ----
        for (go in scene.objects.values) {
            if (!scene.isActiveInHierarchy(go.id)) continue
            val camComp = go.getComponent<CameraComponent>()?.takeIf { it.enabled } ?: continue
            val p = scene.getWorldTransform(go.id).position
            val size = if (camComp.projection == CameraProjection.PERSPECTIVE) 1.4f else (camComp.orthographicSize * 0.35f)
            shapes.setColor(0.62f, 0.78f, 1f, 0.85f)
            shapes.box(p.x - size * 0.3f, p.y - size * 0.22f, p.z + size * 0.22f, size * 0.6f, size * 0.44f, size * 0.6f)
            shapes.line(p.x - size * 0.42f, p.y - size * 0.3f, p.z + size * 1.5f, p.x + size * 0.42f, p.y - size * 0.3f, p.z + size * 1.5f)
            shapes.line(p.x - size * 0.42f, p.y + size * 0.3f, p.z + size * 1.5f, p.x + size * 0.42f, p.y + size * 0.3f, p.z + size * 1.5f)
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
                if (activeAxis == GizmoAxis.X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                shapes.line(p.x, p.y, p.z, p.x + len, p.y, p.z)
                shapes.box(p.x + len - tip * 0.5f, p.y - tip * 0.5f, p.z + tip * 0.5f, tip, tip, tip)

                if (activeAxis == GizmoAxis.Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                shapes.line(p.x, p.y, p.z, p.x, p.y + len, p.z)
                shapes.box(p.x - tip * 0.5f, p.y + len - tip * 0.5f, p.z + tip * 0.5f, tip, tip, tip)

                if (activeAxis == GizmoAxis.Z) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.31f, 0.62f, 0.98f, 1f)
                shapes.line(p.x, p.y, p.z, p.x, p.y, p.z + len)
                shapes.box(p.x - tip * 0.5f, p.y - tip * 0.5f, p.z + len + tip * 0.5f, tip, tip, tip)

                if (activeAxis == GizmoAxis.CENTER) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.97f, 1.0f, 1f)
                shapes.box(p.x - tip * 0.55f, p.y - tip * 0.55f, p.z + tip * 0.55f, tip * 1.1f, tip * 1.1f, tip * 1.1f)
            }
            ToolMode.ROTATE -> {
                val segs = 48
                if (activeAxis == GizmoAxis.ROTATE_X) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.95f, 0.31f, 0.31f, 1f)
                drawRing3D(p.x, p.y, p.z, len, segs, plane = 0)

                if (activeAxis == GizmoAxis.ROTATE_Y) shapes.setColor(1.0f, 0.84f, 0.25f, 1f)
                else shapes.setColor(0.28f, 0.85f, 0.44f, 1f)
                drawRing3D(p.x, p.y, p.z, len, segs, plane = 1)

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

    private fun ringXZ(center: Vec3, radius: Float, segments: Int) {
        var prevX = center.x + radius
        var prevZ = center.z
        for (i in 1..segments) {
            val a = (i.toDouble() / segments) * 2.0 * PI
            val x = center.x + (cos(a) * radius).toFloat()
            val z = center.z + (sin(a) * radius).toFloat()
            shapes.line(prevX, center.y, prevZ, x, center.y, z)
            prevX = x
            prevZ = z
        }
    }

    private fun ringXY(center: Vec3, radius: Float, segments: Int) {
        var prevX = center.x + radius
        var prevY = center.y
        for (i in 1..segments) {
            val a = (i.toDouble() / segments) * 2.0 * PI
            val x = center.x + (cos(a) * radius).toFloat()
            val y = center.y + (sin(a) * radius).toFloat()
            shapes.line(prevX, prevY, center.z, x, y, center.z)
            prevX = x
            prevY = y
        }
    }

    private fun drawRing3D(cx: Float, cy: Float, cz: Float, r: Float, segs: Int, plane: Int) {
        var prevX = 0f; var prevY = 0f; var prevZ = 0f
        for (i in 0..segs) {
            val a = (i.toDouble() / segs) * 2.0 * PI
            val ca = cos(a).toFloat() * r
            val sa = sin(a).toFloat() * r
            val x = if (plane == 0) cx else cx + ca
            val y = if (plane == 0) cy + ca else if (plane == 1) cy else cy + sa
            val z = if (plane == 2) cz else cz + sa
            if (i > 0) shapes.line(prevX, prevY, prevZ, x, y, z)
            prevX = x; prevY = y; prevZ = z
        }
    }

    /** Hot-reloads an edited 3D model (.obj) after the Model Editor saves. */
    fun invalidateModel(relativePath: String) {
        assetCache.invalidateModel(relativePath)
        instanceCache.entries.filter { it.value.key == "model:$relativePath" }
            .map { it.key }
            .forEach { instanceCache.remove(it) }
        modelBoundsCache.clear()
    }

    /** Drops every cached 3D instance (used after bulk asset regeneration). */
    fun invalidateAllModels() {
        assetCache.invalidateModel("")
        instanceCache.clear()
    }

    override fun dispose() {
        modelBatch.dispose()
        shadowBatch.dispose()
        shapes.dispose()
        instanceCache.clear()
    }
}
