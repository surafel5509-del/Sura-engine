package com.suraengine.runtime.gdx

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.input.GestureDetector
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.suraengine.core.components.CameraComponent
import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.components.TileMapComponent
import com.suraengine.core.assets.TextureImportSettings
import com.suraengine.core.assets.TextureImportSettingsStore
import com.suraengine.core.engine.*
import com.suraengine.core.input.InputSnapshot
import com.suraengine.runtime.gdx.game.RaceRuntime
import com.suraengine.runtime.gdx.input.GdxKeyboardInput
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.physics.PhysicsWorld3D
import com.suraengine.core.scene.Scene
import com.suraengine.core.undo.TransformObjectCommand
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.ViewportHitTester
import com.suraengine.editor.viewport.ViewportTab
import com.suraengine.editor.workspace.EditorWorkspace
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import com.suraengine.runtime.gdx.audio.GdxAudioEngine
import com.suraengine.runtime.gdx.ecs.AshleyEcsBridge
import com.suraengine.runtime.gdx.input.GdxControllerBridge
import com.suraengine.runtime.gdx.physics.Box2DPhysicsWorld
import com.suraengine.runtime.gdx.rendering.Scene2DHudOverlay
import com.suraengine.runtime.gdx.rendering.SceneRenderer2D
import com.suraengine.runtime.gdx.rendering.SceneRenderer3D
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Primary libGDX ApplicationAdapter running inside AndroidFragmentApplication.
 * Drives the interactive 2D/3D visual Scene Viewport (with full Move/Rotate/Scale/Rect gizmos),
 * Game Camera preview tab, and real Box2D + Ashley ECS + Scripted libGDX Play Mode runtime.
 */
class SuraGdxApplication(
    private val workspace: EditorWorkspace,
    private val onLongPressObject: (String, Float, Float) -> Unit = { _, _, _ -> },
    private val onStatsUpdated: (DebugStats) -> Unit = {},
    private val onTransformLiveUpdated: () -> Unit = {},
) : ApplicationAdapter() {

    private lateinit var assetCache: GdxAssetCache
    private lateinit var audioEngine: GdxAudioEngine
    private lateinit var renderer2D: SceneRenderer2D
    private lateinit var renderer3D: SceneRenderer3D
    private lateinit var hudOverlay: Scene2DHudOverlay
    private lateinit var physics2D: Box2DPhysicsWorld
    private lateinit var physics3D: PhysicsWorld3D
    private lateinit var ecsBridge: AshleyEcsBridge
    private lateinit var transitionShapes: ShapeRenderer

    private val controllerBridge = GdxControllerBridge()
    private val inputSnapshot = InputSnapshot()
    private val engineClock = EngineClock()
    private val raceRuntime = RaceRuntime()

    // Initialized inside create() AFTER GdxNativesLoader.load() loads libgdx.so
    private lateinit var camera2D: OrthographicCamera
    private lateinit var camera3D: PerspectiveCamera

    @Volatile
    private var created: Boolean = false

    // Active gizmo manipulation state
    private var activeGizmoAxis: GizmoAxis = GizmoAxis.NONE
    private var draggingObjectId: String? = null
    private var dragStartPos: Vec3 = Vec3.ZERO
    private var dragStartRot: Vec3 = Vec3.ZERO
    private var dragStartScale: Vec3 = Vec3.ONE
    private var dragStartWorld2D: Vec2 = Vec2.ZERO
    private var dragStartAngleDeg: Float = 0f
    private var dragLastAngleDeg: Float = 0f
    private var dragAccumRotDeg: Float = 0f
    private var dragStartDist2D: Float = 1f
    private var dragStartAxisT3D: Float = 0f
    private var dragStartPlane3D: Vec3 = Vec3.ZERO
    private var liveTransformReadout: String? = null
    private var liveInspectorSyncAccum: Float = 0f

    private var lastTouchScreen = Vec2.ZERO
    private var isPointerDragging = false
    private var lastZoomInitial = 1f
    private var lastDistance3DInitial = 12f
    private var transitionFadeAlpha = 0f
    private var lastMode: EngineMode = EngineMode.EDIT
    private var statsBroadcastAccum = 0f

    private var unsubscribeEvents: (() -> Unit)? = null

    private val tmpForward = Vector3()
    private val tmpRight = Vector3()

    // ---- v3.0 runtime 3D chase camera + script HUD ----
    private var scriptCameraActive = false
    private var scriptCameraTarget = Vector3(0f, 1f, 0f)
    private var scriptCameraPos = Vector3(0f, 4f, 12f)
    private var scriptHudText: String? = null
    private var scriptHudTextAge = 0f
    private var importSettingsRoot: java.nio.file.Path? = null
    private var importSettingsStore: TextureImportSettingsStore? = null

    override fun create() {
        camera2D = OrthographicCamera()
        camera3D = PerspectiveCamera(60f, 1280f, 720f).apply {
            near = 0.1f
            far = 400f
        }
        assetCache = GdxAssetCache()
        assetCache.setProjectRoot(workspace.activeProject?.rootDir)
        audioEngine = GdxAudioEngine(assetCache)
        renderer2D = SceneRenderer2D(assetCache)
        assetCache.importSettingsProvider = { path -> currentImportSettings(path) }
        assetCache.textureSizeBudget = workspace.settings.graphics.maxTextureSize
        renderer3D = SceneRenderer3D(assetCache)
        hudOverlay = Scene2DHudOverlay(assetCache, inputSnapshot)
        physics2D = Box2DPhysicsWorld()
        physics3D = PhysicsWorld3D()
        ecsBridge = AshleyEcsBridge(workspace.console)
        transitionShapes = ShapeRenderer()

        created = true
        configureInput()
        resize(Gdx.graphics.width.coerceAtLeast(1), Gdx.graphics.height.coerceAtLeast(1))

        unsubscribeEvents = workspace.eventBus.subscribe { event ->
            when (event) {
                is EngineEvent.ProjectOpened -> {
                    Gdx.app?.postRunnable {
                        if (created) assetCache.setProjectRoot(workspace.activeProject?.rootDir)
                    }
                }
                is EngineEvent.ModeChanged -> {
                    Gdx.app?.postRunnable {
                        if (created) handleModeTransition(event.previous, event.current)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun handleModeTransition(previous: EngineMode, current: EngineMode) {
        when {
            previous == EngineMode.EDIT && current == EngineMode.PLAY -> {
                val rtScene = workspace.runtimeScene ?: return
                physics2D.rebuildFromScene(rtScene)
                scriptCameraActive = false
                scriptHudText = null
                ecsBridge.startSession(
                    project = workspace.activeProject,
                    scene = rtScene,
                    physics = physics2D,
                    audio = audioEngine,
                    input = inputSnapshot,
                    onRequestSceneLoad = { relPath ->
                        workspace.projectManager.let { pm ->
                            val proj = workspace.activeProject ?: return@let
                            runCatching {
                                val next = pm.loadScene(proj, relPath)
                                transitionFadeAlpha = 1f
                                physics2D.rebuildFromScene(next)
                                ecsBridge.startSession(
                                    project = proj,
                                    scene = next,
                                    physics = physics2D,
                                    audio = audioEngine,
                                    input = inputSnapshot,
                                    onRequestSceneLoad = {},
                                    physics3d = physics3D,
                                    onSetCamera3D = ::applyScriptCamera3D,
                                    onHudText = ::applyScriptHudText,
                                )
                            }.onFailure {
                                workspace.console.error(LogCategory.SCENE, "Failed runtime scene transition '$relPath': ${it.message}")
                            }
                        }
                    },
                    physics3d = physics3D,
                    onSetCamera3D = ::applyScriptCamera3D,
                    onHudText = ::applyScriptHudText,
                )
                if (raceRuntime.start(rtScene, workspace.activeProject?.rootDir, audioEngine)) {
                    workspace.console.info(
                        LogCategory.SCENE,
                        "Apex Drift race started — ${raceRuntime.trackSource}",
                    )
                }
                engineClock.reset()
                transitionFadeAlpha = 0.45f
            }
            current == EngineMode.PAUSED -> {
                audioEngine.pauseAll()
            }
            previous == EngineMode.PAUSED && current == EngineMode.PLAY -> {
                audioEngine.resumeAll()
            }
            current == EngineMode.EDIT -> {
                audioEngine.stopAll()
                raceRuntime.stop()
                ecsBridge.clear()
                physics2D.dispose()
                physics3D.clear()
                scriptCameraActive = false
                scriptHudText = null
                inputSnapshot.clearAll()
            }
        }
        lastMode = current
    }

    override fun resize(width: Int, height: Int) {
        if (!created) return
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val aspect = safeW.toFloat() / safeH.toFloat()
        camera2D.viewportHeight = 8.8f
        camera2D.viewportWidth = 8.8f * aspect
        camera2D.update()

        camera3D.viewportWidth = safeW.toFloat()
        camera3D.viewportHeight = safeH.toFloat()
        camera3D.update()

        hudOverlay.resize(safeW, safeH)
    }

    override fun render() {
        if (!created) return
        val rawDelta = Gdx.graphics.deltaTime.coerceIn(0f, 0.1f)
        val scene = workspace.activeScene
        val mode = workspace.engineMode
        val dimMode = workspace.dimensionMode
        val showEditorOverlays = (mode == EngineMode.EDIT && workspace.viewportTab == ViewportTab.SCENE)

        if (mode != lastMode) {
            handleModeTransition(lastMode, mode)
        }

        // Fixed timestep runtime simulation in PLAY mode
        val dt = engineClock.tick(rawDelta) { fixedDt ->
            if (mode == EngineMode.PLAY) {
                GdxKeyboardInput.pollInto(inputSnapshot)
                controllerBridge.pollInto(inputSnapshot, workspace.settings.input.enableGamepadControllers)
                physics2D.step(scene, fixedDt)
                physics3D.step(scene, fixedDt)
                ecsBridge.update(fixedDt)
                if (raceRuntime.active) raceRuntime.update(fixedDt, scene, inputSnapshot)
            }
        }

        // Timeline preview evaluation in EDIT mode
        if (mode == EngineMode.EDIT && workspace.timeline.isPlaying) {
            workspace.timeline.tick(dt, workspace.primarySelectedObject)
        }

        // Clear background
        val bg = scene.clearColor
        Gdx.gl.glClearColor(bg.r, bg.g, bg.b, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        // Update viewport camera from editor camera (SCENE tab) or Main Camera (GAME tab / PLAY mode)
        if (raceRuntime.active && mode == EngineMode.PLAY) applyRaceCamera()
        syncCameras(scene, mode, showEditorOverlays)
        if (raceRuntime.active && mode == EngineMode.PLAY) {
            // Speed-sensitive lens, applied after syncCameras copies the scene camera settings.
            camera3D.fieldOfView = raceRuntime.fieldOfView.coerceIn(40f, 110f)
            camera3D.update()
        }

        // Push listener transform into the 3D audio mixer (distance attenuation + stereo pan)
        val fwd = tmpForward.set(camera3D.direction).nor()
        val right = tmpRight.set(fwd).crs(Vector3.Y).nor()
        audioEngine.updateSpatial3D(
            scene,
            Vec3(camera3D.position.x, camera3D.position.y, camera3D.position.z),
            Vec3(fwd.x, fwd.y, fwd.z),
            Vec3(right.x, right.y, right.z),
        )

        val drawCalls = if (dimMode == DimensionMode.MODE_2D) {
            renderer2D.render(
                scene = scene,
                camera = camera2D,
                mode = mode,
                showEditorOverlays = showEditorOverlays,
                selectedIds = workspace.selectedIds,
                activeTool = workspace.toolMode,
                activeGizmoAxis = activeGizmoAxis,
                rotateStartAngleDeg = dragStartAngleDeg,
                rotateDeltaDeg = dragAccumRotDeg,
                showGrid = workspace.settings.layout.showGrid,
                gridSpacing = workspace.settings.layout.gridSpacing,
                showCameraPreview = workspace.settings.layout.showCameraPreview,
                deltaSeconds = dt,
            )
            if (workspace.settings.graphics.debugPhysicsOverlay && mode != EngineMode.EDIT) {
                physics2D.renderDebug(camera2D.combined)
            }
            renderer2D.lastDrawCalls
        } else {
            renderer3D.render(
                scene = scene,
                camera = camera3D,
                mode = mode,
                showEditorOverlays = showEditorOverlays,
                selectedIds = workspace.selectedIds,
                activeTool = workspace.toolMode,
                activeGizmoAxis = activeGizmoAxis,
                showGrid = workspace.settings.layout.showGrid,
                debugBounds = workspace.settings.graphics.debugPhysicsOverlay,
                deltaSeconds = dt,
                shadingMode = workspace.viewportShading,
                frustumCulling = workspace.settings.graphics.frustumCulling,
                drawDistance = workspace.settings.graphics.drawDistance,
                shadowDistance = workspace.settings.graphics.shadowDistance,
                shadowResolution = workspace.settings.graphics.shadowResolution,
            )
            renderer3D.lastDrawCalls
        }

        // Scene transition fade pass
        if (transitionFadeAlpha > 0.01f) {
            transitionFadeAlpha = (transitionFadeAlpha - dt * 2.4f).coerceAtLeast(0f)
            Gdx.gl.glEnable(GL20.GL_BLEND)
            transitionShapes.projectionMatrix.setToOrtho2D(0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
            transitionShapes.begin(ShapeRenderer.ShapeType.Filled)
            transitionShapes.setColor(0f, 0f, 0f, transitionFadeAlpha)
            transitionShapes.rect(0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
            transitionShapes.end()
        }

        // Telemetry & Profiler stats
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
        val stats = DebugStats(
            fps = engineClock.currentFps,
            frameTimeMs = engineClock.smoothedFrameTimeMs,
            entityCount = scene.objects.size,
            activeComponentCount = scene.objects.values.sumOf { it.components.count { c -> c.enabled } },
            drawCalls = drawCalls,
            physicsBodies2D = physics2D.getBodyCount(),
            physicsBodies3D = physics3D.bodyCount,
            activeLights = renderer3D.activeLightCount,
            culledObjects = renderer3D.culledInstanceCount,
            triangleCount = renderer3D.lastTriangleCount,
            usedMemoryMb = usedMb,
            loadedTextures = assetCache.getLoadedTextureCount(),
            textureMemoryKb = assetCache.getEstimatedTextureMemoryKb(),
        )
        workspace.debugStats = stats
        statsBroadcastAccum += rawDelta
        if (statsBroadcastAccum >= 0.30f) {
            statsBroadcastAccum = 0f
            onStatsUpdated(stats)
        }

        if (activeGizmoAxis != GizmoAxis.NONE) {
            liveInspectorSyncAccum += rawDelta
            if (liveInspectorSyncAccum >= 0.12f) {
                liveInspectorSyncAccum = 0f
                onTransformLiveUpdated()
            }
        }

        // Render Scene2D HUD, Live Transform Readout, XYZ Compass & Play Controls
        hudOverlay.updateAndRender(
            deltaSeconds = rawDelta,
            mode = mode,
            dimensionMode = dimMode,
            showOrientationCompass = showEditorOverlays,
            yaw3DDeg = workspace.camera3D.yawDegrees,
            pitch3DDeg = workspace.camera3D.pitchDegrees,
            liveTransformText = liveTransformReadout,
            stats = stats,
            showFps = workspace.settings.graphics.showFpsOverlay,
            showVirtualControls = workspace.settings.input.showVirtualControlsInPlay,
            hudText = scriptHudText,
            raceHud = if (raceRuntime.active) raceRuntime.hud else null,
        )
    }

    /** Race camera: already smoothed by the vehicle runtime, so it is copied verbatim. */
    private fun applyRaceCamera() {
        scriptCameraActive = true
        val pos = raceRuntime.cameraPosition
        val target = raceRuntime.cameraTarget
        scriptCameraPos.set(pos.x, pos.y, pos.z)
        scriptCameraTarget.set(target.x, target.y, target.z)
    }

    /** Script hook: `scene.setCamera3D(...)` — smoothed third-person chase camera. */
    private fun applyScriptCamera3D(x: Float, y: Float, z: Float, tx: Float, ty: Float, tz: Float) {
        if (!scriptCameraActive) {
            scriptCameraPos.set(x, y, z)
        } else {
            // Exponential smoothing keeps the chase cam fluid without script-side damping.
            scriptCameraPos.lerp(Vector3(x, y, z), 0.28f)
        }
        scriptCameraTarget.set(tx, ty, tz)
        scriptCameraActive = true
    }

    /** Script hook: `scene.setHudText(...)` — gameplay HUD line rendered by the overlay. */
    private fun applyScriptHudText(text: String) {
        scriptHudText = text
        scriptHudTextAge = 0f
    }

    private fun syncCameras(scene: Scene, mode: EngineMode, useEditorCamera: Boolean) {
        val mainCamObj = if (!useEditorCamera) {
            scene.objects.values.firstOrNull {
                scene.isActiveInHierarchy(it.id) && it.getComponent<CameraComponent>()?.let { c -> c.enabled && c.isMainCamera } == true
            }
        } else {
            null
        }

        val aspect = if (Gdx.graphics.height > 0) Gdx.graphics.width.toFloat() / Gdx.graphics.height.toFloat() else 16f / 9f

        // Script-driven 3D camera (chase cam from scene.setCamera3D) wins in GAME / PLAY.
        if (!useEditorCamera && scriptCameraActive) {
            camera3D.near = 0.1f
            camera3D.far = 600f
            camera3D.position.set(scriptCameraPos)
            camera3D.up.set(Vector3.Y)
            camera3D.lookAt(scriptCameraTarget)
            camera3D.update()
            return
        }

        if (mainCamObj != null) {
            val wt = scene.getWorldTransform(mainCamObj.id)
            val camComp = mainCamObj.getComponent<CameraComponent>()!!
            camera2D.viewportHeight = camComp.orthographicSize.coerceAtLeast(1f)
            camera2D.viewportWidth = camera2D.viewportHeight * aspect
            camera2D.zoom = 1f
            camera2D.position.set(wt.position.x, wt.position.y, 0f)
            camera2D.update()

            camera3D.fieldOfView = camComp.fieldOfView.coerceIn(20f, 120f)
            camera3D.near = camComp.nearClip.coerceAtLeast(0.05f)
            camera3D.far = camComp.farClip.coerceAtLeast(10f)
            camera3D.position.set(wt.position.x, wt.position.y, wt.position.z)
            camera3D.lookAt(0f, 0f, 0f)
            camera3D.up.set(Vector3.Y)
            camera3D.update()
            return
        }

        // Editor 2D Camera
        camera2D.viewportHeight = 8.8f
        camera2D.viewportWidth = 8.8f * aspect
        camera2D.position.set(workspace.camera2D.centerX, workspace.camera2D.centerY, 0f)
        camera2D.zoom = workspace.camera2D.zoom.coerceIn(0.15f, 8f)
        camera2D.update()

        // Editor 3D Orbit Camera
        val c3 = workspace.camera3D
        val yawRad = c3.yawDegrees * MathUtil.DEG_TO_RAD
        val pitchRad = MathUtil.clamp(c3.pitchDegrees, -80f, 80f) * MathUtil.DEG_TO_RAD
        val horiz = c3.distance * cos(pitchRad.toDouble()).toFloat()
        val camX = c3.target.x + horiz * sin(yawRad.toDouble()).toFloat()
        val camY = c3.target.y + c3.distance * sin(pitchRad.toDouble()).toFloat()
        val camZ = c3.target.z + horiz * cos(yawRad.toDouble()).toFloat()
        camera3D.position.set(camX, camY, camZ)
        camera3D.lookAt(c3.target.x, c3.target.y, c3.target.z)
        camera3D.up.set(Vector3.Y)
        camera3D.update()
    }

    fun handleAssetDrop(relativePath: String, screenX: Float, screenY: Float) {
        if (!created) return
        Gdx.app?.postRunnable {
            if (!created) return@postRunnable
            val worldPos = if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
                Vec3(u.x, u.y, 0f)
            } else {
                val pickRay = camera3D.getPickRay(screenX, screenY)
                if (abs(pickRay.direction.y) > 1e-4f) {
                    val t = (-pickRay.origin.y / pickRay.direction.y).coerceIn(1f, 30f)
                    Vec3(
                        pickRay.origin.x + pickRay.direction.x * t,
                        0f,
                        pickRay.origin.z + pickRay.direction.z * t,
                    )
                } else {
                    workspace.camera3D.target.copyOf()
                }
            }
            workspace.instantiateAssetAt(relativePath, worldPos)
        }
    }

    fun focusOnSelected() {
        val obj = workspace.primarySelectedObject ?: return
        val wt = workspace.activeScene.getWorldTransform(obj.id)
        workspace.camera2D.centerX = wt.position.x
        workspace.camera2D.centerY = wt.position.y
        workspace.camera3D.target = wt.position.copyOf()
    }

    fun resetCamera() {
        workspace.camera2D.centerX = 0.5f
        workspace.camera2D.centerY = 0.2f
        workspace.camera2D.zoom = 1.0f
        workspace.camera3D.target = Vec3.ZERO
        workspace.camera3D.distance = 12f
        workspace.camera3D.yawDegrees = 38f
        workspace.camera3D.pitchDegrees = 26f
    }

    /** Hot-reloads an edited 3D model (.obj) in the live viewport after the Model Editor saves. */
    /** Resolves the project's per-asset import settings, rebuilding the store when the project changes. */
    private fun currentImportSettings(path: String): TextureImportSettings? {
        val root = workspace.activeProject?.rootDir ?: return null
        if (importSettingsStore == null || importSettingsRoot != root) {
            importSettingsRoot = root
            importSettingsStore = TextureImportSettingsStore(root)
        }
        return importSettingsStore?.get(path)
    }

    /** Called after the import-settings dialog saves so every texture reloads with new options. */
    fun reloadTextureImportSettings() {
        importSettingsRoot = null
        importSettingsStore = null
        invalidateTextureCache(null)
    }

    /** Reloads a GLB after the material editor saved overrides (keeps the scene intact). */
    fun reloadGlbModel(relativePath: String) {
        if (!created) return
        Gdx.app?.postRunnable {
            if (!created) return@postRunnable
            assetCache.reloadGlb(relativePath)
            renderer3D.invalidateModel(relativePath)
            renderer3D.clearBoundsCache()
        }
    }

    fun invalidateModelCache(relativePath: String) {
        if (!created) return
        Gdx.app?.postRunnable {
            if (created) {
                renderer3D.invalidateModel(relativePath)
                renderer3D.clearBoundsCache()
            }
        }
    }

    /** Drops every cached 3D mesh (used after regenerating the built-in model pack). */
    fun invalidateAllModels() {
        if (!created) return
        Gdx.app?.postRunnable {
            if (created) renderer3D.invalidateAllModels()
        }
    }

    fun invalidateTextureCache(relativePath: String? = null) {
        if (!created) return
        Gdx.app?.postRunnable {
            if (created) {
                if (relativePath.isNullOrBlank()) {
                    assetCache.clearProjectResources()
                } else {
                    assetCache.invalidateTexture(relativePath)
                }
            }
        }
    }

    // ---- Gesture & Full 2D/3D Move, Rotate, Scale & Rect Gizmo Interaction ----

    private fun configureInput() {
        val gestureListener = object : GestureDetector.GestureAdapter() {
            override fun tap(x: Float, y: Float, count: Int, button: Int): Boolean {
                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false

                // Tap on top-right XYZ orientation compass -> reset / focus camera
                val compX = Gdx.graphics.width - 54f
                val compY = 54f
                if (sqrt((x - compX) * (x - compX) + (y - compY) * (y - compY)) <= 44f) {
                    if (count >= 2) resetCamera() else focusOnSelected()
                    return true
                }

                if (workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE) {
                    paintTileAt(x, y, erase = workspace.toolMode == ToolMode.TILE_ERASE)
                    return true
                }
                val hit = pickObjectAtScreen(x, y)
                if (hit != null) {
                    workspace.selectSingle(hit.id)
                    if (count >= 2) focusOnSelected()
                } else {
                    workspace.clearSelection()
                }
                return true
            }

            override fun longPress(x: Float, y: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false
                if (activeGizmoAxis != GizmoAxis.NONE) return false
                val hit = pickObjectAtScreen(x, y) ?: return false
                workspace.selectSingle(hit.id)
                onLongPressObject(hit.id, x, y)
                return true
            }

            override fun zoom(initialDistance: Float, distance: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false
                if (activeGizmoAxis != GizmoAxis.NONE) return false
                if (initialDistance <= 1f || distance <= 1f) return false
                val ratio = initialDistance / distance
                val sens = workspace.settings.input.pinchZoomSensitivity
                if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                    workspace.camera2D.zoom = (lastZoomInitial * (1f + (ratio - 1f) * sens)).coerceIn(0.15f, 8f)
                } else {
                    workspace.camera3D.distance = (lastDistance3DInitial * (1f + (ratio - 1f) * sens)).coerceIn(2f, 80f)
                }
                return true
            }

            override fun pinch(
                initialPointer1: Vector2?,
                initialPointer2: Vector2?,
                pointer1: Vector2?,
                pointer2: Vector2?,
            ): Boolean = false
        }

        val gestureDetector = GestureDetector(gestureListener)

        val pointerAdapter = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (pointer == 1) {
                    // Two-finger pinch cancels single-finger gizmo drag cleanly
                    activeGizmoAxis = GizmoAxis.NONE
                    draggingObjectId = null
                    liveTransformReadout = null
                    lastZoomInitial = workspace.camera2D.zoom
                    lastDistance3DInitial = workspace.camera3D.distance
                    return false
                }
                if (pointer != 0) return false
                inputSnapshot.pointerDown = true
                inputSnapshot.pointerScreenPos = Vec2(screenX.toFloat(), screenY.toFloat())
                lastTouchScreen = Vec2(screenX.toFloat(), screenY.toFloat())
                isPointerDragging = false

                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false

                if (workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE) {
                    paintTileAt(screenX.toFloat(), screenY.toFloat(), erase = workspace.toolMode == ToolMode.TILE_ERASE)
                    return true
                }

                val selected = workspace.primarySelectedObject ?: return false
                if (workspace.toolMode == ToolMode.SELECT) return false

                val wt = workspace.editorScene.getWorldTransform(selected.id)

                if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                    val u = camera2D.unproject(Vector3(screenX.toFloat(), screenY.toFloat(), 0f))
                    val handleLen = 1.65f * camera2D.zoom
                    val hitRadius = 0.56f * camera2D.zoom
                    val sr = selected.getComponent<SpriteRendererComponent>()
                    val halfW = (sr?.width ?: 1f) * abs(wt.scale.x) * 0.5f
                    val halfH = (sr?.height ?: 1f) * abs(wt.scale.y) * 0.5f

                    var axis = ViewportHitTester.pickGizmo2D(
                        tool = workspace.toolMode,
                        worldX = u.x,
                        worldY = u.y,
                        anchorX = wt.position.x,
                        anchorY = wt.position.y,
                        handleLength = handleLen,
                        hitRadius = hitRadius,
                        boxHalfW = halfW,
                        boxHalfH = halfH,
                        rotationDeg = wt.rotationEuler.z,
                    )

                    // Direct touch-drag on selected object body in MOVE mode for effortless phone editing
                    if (axis == GizmoAxis.NONE && workspace.toolMode == ToolMode.MOVE) {
                        if (MathUtil.pointInRotatedBox2D(u.x, u.y, wt.position.x, wt.position.y, halfW * 2f, halfH * 2f, wt.rotationEuler.z)) {
                            axis = GizmoAxis.CENTER
                        }
                    }

                    if (axis != GizmoAxis.NONE) {
                        beginGizmoDrag(selected.id, axis, selected.transform)
                        dragStartWorld2D = Vec2(u.x, u.y)
                        dragStartAngleDeg = Math.toDegrees(atan2((u.y - wt.position.y).toDouble(), (u.x - wt.position.x).toDouble())).toFloat()
                        dragLastAngleDeg = dragStartAngleDeg
                        dragAccumRotDeg = 0f
                        dragStartDist2D = sqrt((u.x - wt.position.x) * (u.x - wt.position.x) + (u.y - wt.position.y) * (u.y - wt.position.y))
                            .coerceAtLeast(0.25f)
                        return true
                    }
                } else {
                    val ray = screenToRay3(screenX.toFloat(), screenY.toFloat())
                    val distToCam = camera3D.position.dst(wt.position.x, wt.position.y, wt.position.z).coerceIn(3f, 60f)
                    val handleLen = distToCam * 0.19f
                    val hitRadius = handleLen * 0.34f
                    val axis = ViewportHitTester.pickGizmo3D(workspace.toolMode, ray, wt.position, handleLen, hitRadius)
                    if (axis != GizmoAxis.NONE) {
                        beginGizmoDrag(selected.id, axis, selected.transform)
                        when (axis) {
                            GizmoAxis.X -> dragStartAxisT3D = ViewportHitTester.closestParameterOnAxis3D(ray, wt.position, Vec3(1f, 0f, 0f))
                            GizmoAxis.Y -> dragStartAxisT3D = ViewportHitTester.closestParameterOnAxis3D(ray, wt.position, Vec3(0f, 1f, 0f))
                            GizmoAxis.Z -> dragStartAxisT3D = ViewportHitTester.closestParameterOnAxis3D(ray, wt.position, Vec3(0f, 0f, 1f))
                            GizmoAxis.CENTER -> {
                                val camFwd = Vec3(camera3D.direction.x, camera3D.direction.y, camera3D.direction.z)
                                dragStartPlane3D = ViewportHitTester.intersectRayPlane(ray, wt.position, camFwd) ?: wt.position.copyOf()
                            }
                            GizmoAxis.ROTATE_X, GizmoAxis.ROTATE_Y, GizmoAxis.ROTATE_Z -> {
                                val normal = axisNormalForRing(axis)
                                val hit = ViewportHitTester.intersectRayPlane(ray, wt.position, normal) ?: wt.position.copyOf()
                                dragStartAngleDeg = ViewportHitTester.angleOnPlane3D(hit, wt.position, normal)
                                dragLastAngleDeg = dragStartAngleDeg
                                dragAccumRotDeg = 0f
                            }
                            else -> Unit
                        }
                        return true
                    }
                }
                return false
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                if (pointer != 0) return false
                inputSnapshot.pointerScreenPos = Vec2(screenX.toFloat(), screenY.toFloat())
                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false

                if (workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE) {
                    paintTileAt(screenX.toFloat(), screenY.toFloat(), erase = workspace.toolMode == ToolMode.TILE_ERASE)
                    return true
                }

                val dxPx = screenX - lastTouchScreen.x
                val dyPx = screenY - lastTouchScreen.y
                lastTouchScreen = Vec2(screenX.toFloat(), screenY.toFloat())
                isPointerDragging = true

                val targetId = draggingObjectId
                if (targetId != null && activeGizmoAxis != GizmoAxis.NONE) {
                    val obj = workspace.editorScene.getObject(targetId) ?: return false
                    if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                        applyDrag2D(obj, screenX.toFloat(), screenY.toFloat())
                    } else {
                        applyDrag3D(obj, screenX.toFloat(), screenY.toFloat())
                    }
                    return true
                }

                // Pan 2D or Orbit 3D camera
                if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                    val unitsPerPx = (camera2D.viewportHeight * camera2D.zoom) / Gdx.graphics.height.coerceAtLeast(1)
                    val sens = workspace.settings.input.panSensitivity
                    workspace.camera2D.centerX -= dxPx * unitsPerPx * sens
                    workspace.camera2D.centerY += dyPx * unitsPerPx * sens
                } else {
                    val sens = workspace.settings.input.orbitSensitivity3D
                    workspace.camera3D.yawDegrees -= dxPx * sens
                    workspace.camera3D.pitchDegrees = MathUtil.clamp(workspace.camera3D.pitchDegrees + dyPx * sens, -80f, 80f)
                }
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (pointer != 0) return false
                inputSnapshot.pointerDown = false
                val targetId = draggingObjectId
                if (targetId != null && activeGizmoAxis != GizmoAxis.NONE) {
                    val obj = workspace.editorScene.getObject(targetId)
                    if (obj != null) {
                        val endPos = obj.transform.position.copyOf()
                        val endRot = obj.transform.rotationEuler.copyOf()
                        val endScale = obj.transform.scale.copyOf()
                        if (endPos != dragStartPos || endRot != dragStartRot || endScale != dragStartScale) {
                            workspace.undoRedo.execute(
                                TransformObjectCommand(
                                    workspace.editorScene,
                                    targetId,
                                    dragStartPos,
                                    dragStartRot,
                                    dragStartScale,
                                    endPos,
                                    endRot,
                                    endScale,
                                ),
                            )
                            workspace.markDirty("${workspace.toolMode.name} ${obj.name}")
                            onTransformLiveUpdated()
                        }
                    }
                }
                activeGizmoAxis = GizmoAxis.NONE
                draggingObjectId = null
                isPointerDragging = false
                liveTransformReadout = null
                dragAccumRotDeg = 0f
                return false
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT || workspace.viewportTab != ViewportTab.SCENE) return false
                if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                    workspace.camera2D.zoom = (workspace.camera2D.zoom * (1f + amountY * 0.1f)).coerceIn(0.15f, 8f)
                } else {
                    workspace.camera3D.distance = (workspace.camera3D.distance * (1f + amountY * 0.1f)).coerceIn(2f, 80f)
                }
                return true
            }
        }

        Gdx.input.inputProcessor = InputMultiplexer(hudOverlay.stage, gestureDetector, pointerAdapter)
    }

    private fun beginGizmoDrag(id: String, axis: GizmoAxis, transform: com.suraengine.core.components.TransformComponent) {
        activeGizmoAxis = axis
        draggingObjectId = id
        dragStartPos = transform.position.copyOf()
        dragStartRot = transform.rotationEuler.copyOf()
        dragStartScale = transform.scale.copyOf()
        liveInspectorSyncAccum = 0f
    }

    private fun applyDrag2D(obj: com.suraengine.core.scene.GameObject, screenX: Float, screenY: Float) {
        val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
        val snap = workspace.settings.layout.snapToGrid
        val step = workspace.settings.layout.snapStep.coerceAtLeast(0.1f)
        val angleStep = workspace.settings.layout.angleSnapDegrees.coerceAtLeast(5f)
        val snapTag = if (snap) "  [SNAP]" else ""

        when (workspace.toolMode) {
            ToolMode.MOVE -> {
                val dx = u.x - dragStartWorld2D.x
                val dy = u.y - dragStartWorld2D.y
                var nx = dragStartPos.x
                var ny = dragStartPos.y
                if (activeGizmoAxis == GizmoAxis.X || activeGizmoAxis == GizmoAxis.CENTER || activeGizmoAxis == GizmoAxis.XY_PLANE) {
                    nx = ViewportHitTester.snapValue(dragStartPos.x + dx, snap, step)
                }
                if (activeGizmoAxis == GizmoAxis.Y || activeGizmoAxis == GizmoAxis.CENTER || activeGizmoAxis == GizmoAxis.XY_PLANE) {
                    ny = ViewportHitTester.snapValue(dragStartPos.y + dy, snap, step)
                }
                obj.transform.position.x = nx
                obj.transform.position.y = ny
                liveTransformReadout = String.format("MOVE   X: %.2f   Y: %.2f%s", nx, ny, snapTag)
            }

            ToolMode.ROTATE -> {
                val currAngle = Math.toDegrees(
                    atan2((u.y - dragStartPos.y).toDouble(), (u.x - dragStartPos.x).toDouble()),
                ).toFloat()
                val stepDelta = ViewportHitTester.normalizeDeltaAngle(currAngle - dragLastAngleDeg)
                dragLastAngleDeg = currAngle
                dragAccumRotDeg += stepDelta
                val finalRot = ViewportHitTester.snapAngle(dragStartRot.z + dragAccumRotDeg, snap, angleStep)
                obj.transform.rotationEuler.z = finalRot
                liveTransformReadout = String.format("ROTATE   Z: %.1f deg%s", finalRot, snapTag)
            }

            ToolMode.SCALE -> {
                val sx: Float
                val sy: Float
                when (activeGizmoAxis) {
                    GizmoAxis.X -> {
                        val startOff = (dragStartWorld2D.x - dragStartPos.x).let { if (abs(it) < 0.25f) 0.5f else it }
                        val currOff = u.x - dragStartPos.x
                        val raw = (dragStartScale.x * (currOff / startOff)).coerceIn(0.05f, 30f)
                        sx = ViewportHitTester.snapValue(raw, snap, 0.1f).coerceAtLeast(0.05f)
                        sy = dragStartScale.y
                    }
                    GizmoAxis.Y -> {
                        val startOff = (dragStartWorld2D.y - dragStartPos.y).let { if (abs(it) < 0.25f) 0.5f else it }
                        val currOff = u.y - dragStartPos.y
                        val raw = (dragStartScale.y * (currOff / startOff)).coerceIn(0.05f, 30f)
                        sx = dragStartScale.x
                        sy = ViewportHitTester.snapValue(raw, snap, 0.1f).coerceAtLeast(0.05f)
                    }
                    else -> {
                        // Uniform scale via horizontal + vertical drag from pivot
                        val delta = ((u.x - dragStartWorld2D.x) + (u.y - dragStartWorld2D.y)) * 0.65f
                        val factor = (1f + delta).coerceIn(0.08f, 15f)
                        sx = ViewportHitTester.snapValue(dragStartScale.x * factor, snap, 0.1f).coerceAtLeast(0.05f)
                        sy = ViewportHitTester.snapValue(dragStartScale.y * factor, snap, 0.1f).coerceAtLeast(0.05f)
                    }
                }
                obj.transform.scale.x = sx
                obj.transform.scale.y = sy
                liveTransformReadout = String.format("SCALE   X: %.2f   Y: %.2f%s", sx, sy, snapTag)
            }

            ToolMode.RECT -> {
                if (activeGizmoAxis == GizmoAxis.CENTER) {
                    val nx = ViewportHitTester.snapValue(dragStartPos.x + (u.x - dragStartWorld2D.x), snap, step)
                    val ny = ViewportHitTester.snapValue(dragStartPos.y + (u.y - dragStartWorld2D.y), snap, step)
                    obj.transform.position.x = nx
                    obj.transform.position.y = ny
                    liveTransformReadout = String.format("RECT MOVE   X: %.2f   Y: %.2f%s", nx, ny, snapTag)
                } else {
                    val sr = obj.getComponent<SpriteRendererComponent>()
                    val baseW = (sr?.width ?: 1f).coerceAtLeast(0.1f)
                    val baseH = (sr?.height ?: 1f).coerceAtLeast(0.1f)
                    val startW = baseW * abs(dragStartScale.x)
                    val startH = baseH * abs(dragStartScale.y)
                    val dxW = u.x - dragStartWorld2D.x
                    val dyW = u.y - dragStartWorld2D.y
                    // Rotate delta into object local unrotated axes
                    val rad = -dragStartRot.z * MathUtil.DEG_TO_RAD
                    val c = cos(rad.toDouble()).toFloat()
                    val s = sin(rad.toDouble()).toFloat()
                    val ldx = dxW * c - dyW * s
                    val ldy = dxW * s + dyW * c

                    val signX = when (activeGizmoAxis) {
                        GizmoAxis.RECT_R, GizmoAxis.RECT_TR, GizmoAxis.RECT_BR -> 1f
                        GizmoAxis.RECT_L, GizmoAxis.RECT_TL, GizmoAxis.RECT_BL -> -1f
                        else -> 0f
                    }
                    val signY = when (activeGizmoAxis) {
                        GizmoAxis.RECT_T, GizmoAxis.RECT_TL, GizmoAxis.RECT_TR -> 1f
                        GizmoAxis.RECT_B, GizmoAxis.RECT_BL, GizmoAxis.RECT_BR -> -1f
                        else -> 0f
                    }
                    val newW = ViewportHitTester.snapValue((startW + ldx * signX).coerceAtLeast(0.15f), snap, step).coerceAtLeast(0.15f)
                    val newH = ViewportHitTester.snapValue((startH + ldy * signY).coerceAtLeast(0.15f), snap, step).coerceAtLeast(0.15f)
                    val shiftLocalX = (newW - startW) * 0.5f * signX
                    val shiftLocalY = (newH - startH) * 0.5f * signY
                    // Convert center shift back to world space
                    val wRad = dragStartRot.z * MathUtil.DEG_TO_RAD
                    val wc = cos(wRad.toDouble()).toFloat()
                    val ws = sin(wRad.toDouble()).toFloat()
                    obj.transform.scale.x = (newW / baseW).coerceIn(0.05f, 30f)
                    obj.transform.scale.y = (newH / baseH).coerceIn(0.05f, 30f)
                    obj.transform.position.x = dragStartPos.x + (shiftLocalX * wc - shiftLocalY * ws)
                    obj.transform.position.y = dragStartPos.y + (shiftLocalX * ws + shiftLocalY * wc)
                    liveTransformReadout = String.format("RECT   W: %.2f   H: %.2f%s", newW, newH, snapTag)
                }
            }
            else -> Unit
        }
    }

    private fun applyDrag3D(obj: com.suraengine.core.scene.GameObject, screenX: Float, screenY: Float) {
        val ray = screenToRay3(screenX, screenY)
        val snap = workspace.settings.layout.snapToGrid
        val step = workspace.settings.layout.snapStep.coerceAtLeast(0.1f)
        val angleStep = workspace.settings.layout.angleSnapDegrees.coerceAtLeast(5f)
        val snapTag = if (snap) "  [SNAP]" else ""

        when (workspace.toolMode) {
            ToolMode.MOVE -> {
                when (activeGizmoAxis) {
                    GizmoAxis.X -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(1f, 0f, 0f)) - dragStartAxisT3D
                        obj.transform.position.x = ViewportHitTester.snapValue(dragStartPos.x + delta, snap, step)
                    }
                    GizmoAxis.Y -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(0f, 1f, 0f)) - dragStartAxisT3D
                        obj.transform.position.y = ViewportHitTester.snapValue(dragStartPos.y + delta, snap, step)
                    }
                    GizmoAxis.Z -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(0f, 0f, 1f)) - dragStartAxisT3D
                        obj.transform.position.z = ViewportHitTester.snapValue(dragStartPos.z + delta, snap, step)
                    }
                    GizmoAxis.CENTER -> {
                        val camFwd = Vec3(camera3D.direction.x, camera3D.direction.y, camera3D.direction.z)
                        val hit = ViewportHitTester.intersectRayPlane(ray, dragStartPos, camFwd) ?: return
                        val d = hit - dragStartPlane3D
                        obj.transform.position.x = ViewportHitTester.snapValue(dragStartPos.x + d.x, snap, step)
                        obj.transform.position.y = ViewportHitTester.snapValue(dragStartPos.y + d.y, snap, step)
                        obj.transform.position.z = ViewportHitTester.snapValue(dragStartPos.z + d.z, snap, step)
                    }
                    else -> Unit
                }
                val p = obj.transform.position
                liveTransformReadout = String.format("MOVE 3D  X:%.2f Y:%.2f Z:%.2f%s", p.x, p.y, p.z, snapTag)
            }

            ToolMode.ROTATE -> {
                val normal = axisNormalForRing(activeGizmoAxis)
                val hit = ViewportHitTester.intersectRayPlane(ray, dragStartPos, normal) ?: return
                val curr = ViewportHitTester.angleOnPlane3D(hit, dragStartPos, normal)
                val stepDelta = ViewportHitTester.normalizeDeltaAngle(curr - dragLastAngleDeg)
                dragLastAngleDeg = curr
                dragAccumRotDeg += stepDelta
                when (activeGizmoAxis) {
                    GizmoAxis.ROTATE_X -> {
                        val v = ViewportHitTester.snapAngle(dragStartRot.x + dragAccumRotDeg, snap, angleStep)
                        obj.transform.rotationEuler.x = v
                        liveTransformReadout = String.format("ROTATE X: %.1f deg%s", v, snapTag)
                    }
                    GizmoAxis.ROTATE_Y -> {
                        val v = ViewportHitTester.snapAngle(dragStartRot.y + dragAccumRotDeg, snap, angleStep)
                        obj.transform.rotationEuler.y = v
                        liveTransformReadout = String.format("ROTATE Y: %.1f deg%s", v, snapTag)
                    }
                    GizmoAxis.ROTATE_Z -> {
                        val v = ViewportHitTester.snapAngle(dragStartRot.z + dragAccumRotDeg, snap, angleStep)
                        obj.transform.rotationEuler.z = v
                        liveTransformReadout = String.format("ROTATE Z: %.1f deg%s", v, snapTag)
                    }
                    else -> Unit
                }
            }

            ToolMode.SCALE -> {
                when (activeGizmoAxis) {
                    GizmoAxis.X -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(1f, 0f, 0f)) - dragStartAxisT3D
                        obj.transform.scale.x = ViewportHitTester.snapValue((dragStartScale.x + delta).coerceIn(0.05f, 30f), snap, 0.1f).coerceAtLeast(0.05f)
                    }
                    GizmoAxis.Y -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(0f, 1f, 0f)) - dragStartAxisT3D
                        obj.transform.scale.y = ViewportHitTester.snapValue((dragStartScale.y + delta).coerceIn(0.05f, 30f), snap, 0.1f).coerceAtLeast(0.05f)
                    }
                    GizmoAxis.Z -> {
                        val delta = ViewportHitTester.closestParameterOnAxis3D(ray, dragStartPos, Vec3(0f, 0f, 1f)) - dragStartAxisT3D
                        obj.transform.scale.z = ViewportHitTester.snapValue((dragStartScale.z + delta).coerceIn(0.05f, 30f), snap, 0.1f).coerceAtLeast(0.05f)
                    }
                    GizmoAxis.CENTER -> {
                        val camFwd = Vec3(camera3D.direction.x, camera3D.direction.y, camera3D.direction.z)
                        val hit = ViewportHitTester.intersectRayPlane(ray, dragStartPos, camFwd) ?: return
                        val d = hit - dragStartPlane3D
                        val factor = (1f + (d.x + d.y) * 0.45f).coerceIn(0.1f, 15f)
                        obj.transform.scale.x = (dragStartScale.x * factor).coerceAtLeast(0.05f)
                        obj.transform.scale.y = (dragStartScale.y * factor).coerceAtLeast(0.05f)
                        obj.transform.scale.z = (dragStartScale.z * factor).coerceAtLeast(0.05f)
                    }
                    else -> Unit
                }
                val sc = obj.transform.scale
                liveTransformReadout = String.format("SCALE 3D  %.2f x %.2f x %.2f%s", sc.x, sc.y, sc.z, snapTag)
            }
            else -> Unit
        }
    }

    private fun screenToRay3(screenX: Float, screenY: Float): Ray3 {
        val pickRay = camera3D.getPickRay(screenX, screenY)
        return Ray3(
            Vec3(pickRay.origin.x, pickRay.origin.y, pickRay.origin.z),
            Vec3(pickRay.direction.x, pickRay.direction.y, pickRay.direction.z),
        )
    }

    private fun axisNormalForRing(axis: GizmoAxis): Vec3 = when (axis) {
        GizmoAxis.ROTATE_X -> Vec3(1f, 0f, 0f)
        GizmoAxis.ROTATE_Y -> Vec3(0f, 1f, 0f)
        else -> Vec3(0f, 0f, 1f)
    }

    private fun pickObjectAtScreen(screenX: Float, screenY: Float) =
        if (workspace.dimensionMode == DimensionMode.MODE_2D) {
            val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
            ViewportHitTester.pick2D(workspace.editorScene, u.x, u.y)
        } else {
            ViewportHitTester.pick3D(workspace.editorScene, screenToRay3(screenX, screenY))
        }

    private fun paintTileAt(screenX: Float, screenY: Float, erase: Boolean) {
        val target = workspace.primarySelectedObject
            ?: workspace.editorScene.objects.values.firstOrNull { it.getComponent<TileMapComponent>() != null }
            ?: return
        val tm = target.getComponent<TileMapComponent>() ?: return
        val layer = tm.layers.firstOrNull() ?: return
        val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
        val wt = workspace.editorScene.getWorldTransform(target.id)
        val col = floor((u.x - wt.position.x) / (tm.tileWidth * wt.scale.x)).toInt()
        val row = floor((u.y - wt.position.y) / (tm.tileHeight * wt.scale.y)).toInt()
        layer.setTile(col, row, if (erase) -1 else workspace.activeTileBrushId)
        workspace.markDirty("Edited tile ($col, $row)")
    }

    override fun pause() {
        if (!created) return
        if (workspace.engineMode == EngineMode.PLAY) {
            audioEngine.pauseAll()
        }
        workspace.writeAutoRecovery()
    }

    override fun resume() {
        if (!created) return
        if (workspace.engineMode == EngineMode.PLAY) {
            audioEngine.resumeAll()
        }
    }

    override fun dispose() {
        unsubscribeEvents?.invoke()
        unsubscribeEvents = null
        if (!created) return
        created = false
        ecsBridge.clear()
        physics2D.dispose()
        audioEngine.dispose()
        renderer2D.dispose()
        renderer3D.dispose()
        hudOverlay.dispose()
        transitionShapes.dispose()
        assetCache.dispose()
    }
}
