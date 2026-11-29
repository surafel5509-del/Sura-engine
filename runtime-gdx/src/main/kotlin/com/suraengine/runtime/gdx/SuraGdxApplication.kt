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
import com.suraengine.core.components.TileMapComponent
import com.suraengine.core.engine.*
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import com.suraengine.core.undo.TransformObjectCommand
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.ViewportHitTester
import com.suraengine.editor.workspace.EditorWorkspace
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import com.suraengine.runtime.gdx.audio.GdxAudioEngine
import com.suraengine.runtime.gdx.ecs.AshleyEcsBridge
import com.suraengine.runtime.gdx.input.GdxControllerBridge
import com.suraengine.runtime.gdx.physics.Box2DPhysicsWorld
import com.suraengine.runtime.gdx.rendering.Scene2DHudOverlay
import com.suraengine.runtime.gdx.rendering.SceneRenderer2D
import com.suraengine.runtime.gdx.rendering.SceneRenderer3D
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Primary libGDX ApplicationAdapter running inside AndroidFragmentApplication.
 * Drives both the interactive 2D/3D visual Scene Viewport (EDIT mode) and the
 * real Box2D + Ashley ECS + Scripted libGDX game runtime (PLAY mode).
 */
class SuraGdxApplication(
    private val workspace: EditorWorkspace,
    private val onLongPressObject: (String, Float, Float) -> Unit = { _, _, _ -> },
    private val onStatsUpdated: (DebugStats) -> Unit = {},
) : ApplicationAdapter() {

    private lateinit var assetCache: GdxAssetCache
    private lateinit var audioEngine: GdxAudioEngine
    private lateinit var renderer2D: SceneRenderer2D
    private lateinit var renderer3D: SceneRenderer3D
    private lateinit var hudOverlay: Scene2DHudOverlay
    private lateinit var physics2D: Box2DPhysicsWorld
    private lateinit var ecsBridge: AshleyEcsBridge
    private lateinit var transitionShapes: ShapeRenderer

    private val controllerBridge = GdxControllerBridge()
    private val inputSnapshot = InputSnapshot()
    private val engineClock = EngineClock()

    private lateinit var camera2D: OrthographicCamera
    private lateinit var camera3D: PerspectiveCamera

    @Volatile
    private var created: Boolean = false

    private var activeGizmoAxis: GizmoAxis = GizmoAxis.NONE
    private var draggingObjectId: String? = null
    private var dragStartPos: Vec3 = Vec3.ZERO
    private var dragStartRot: Vec3 = Vec3.ZERO
    private var dragStartScale: Vec3 = Vec3.ONE
    private var dragStartWorld2D: Vec2 = Vec2.ZERO
    private var lastTouchScreen = Vec2.ZERO
    private var isPointerDragging = false
    private var lastZoomInitial = 1f
    private var lastDistance3DInitial = 12f
    private var transitionFadeAlpha = 0f
    private var lastMode: EngineMode = EngineMode.EDIT
    private var statsBroadcastAccum = 0f

    private var unsubscribeEvents: (() -> Unit)? = null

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
        renderer3D = SceneRenderer3D(assetCache)
        hudOverlay = Scene2DHudOverlay(assetCache, inputSnapshot)
        physics2D = Box2DPhysicsWorld()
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
                                ecsBridge.startSession(proj, next, physics2D, audioEngine, inputSnapshot) {}
                            }.onFailure {
                                workspace.console.error(LogCategory.SCENE, "Failed runtime scene transition '$relPath': ${it.message}")
                            }
                        }
                    },
                )
                engineClock.reset()
                transitionFadeAlpha = 0.6f
            }
            current == EngineMode.PAUSED -> {
                audioEngine.pauseAll()
            }
            previous == EngineMode.PAUSED && current == EngineMode.PLAY -> {
                audioEngine.resumeAll()
            }
            current == EngineMode.EDIT -> {
                audioEngine.stopAll()
                ecsBridge.clear()
                physics2D.dispose()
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
        camera2D.viewportHeight = 10f
        camera2D.viewportWidth = 10f * aspect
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

        // Sync runtime mode if switched before listener ran
        if (mode != lastMode) {
            handleModeTransition(lastMode, mode)
        }

        // Fixed timestep runtime simulation in PLAY mode
        val dt = engineClock.tick(rawDelta) { fixedDt ->
            if (mode == EngineMode.PLAY) {
                controllerBridge.pollInto(inputSnapshot, workspace.settings.input.enableGamepadControllers)
                physics2D.step(scene, fixedDt)
                ecsBridge.update(fixedDt)
            }
        }

        // Timeline preview evaluation in EDIT mode
        if (mode == EngineMode.EDIT && workspace.timeline.isPlaying) {
            workspace.timeline.tick(dt, workspace.primarySelectedObject)
        }

        // Clear background using scene clear color (default dark charcoal #202329)
        val bg = scene.clearColor
        Gdx.gl.glClearColor(bg.r, bg.g, bg.b, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        // Update viewport camera from editor state or scene Main Camera (in PLAY mode)
        syncCameras(scene, mode)

        // Render active dimension mode
        val drawCalls = if (dimMode == DimensionMode.MODE_2D) {
            renderer2D.render(
                scene = scene,
                camera = camera2D,
                mode = mode,
                selectedIds = workspace.selectedIds,
                activeTool = workspace.toolMode,
                activeGizmoAxis = activeGizmoAxis,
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
                selectedIds = workspace.selectedIds,
                activeTool = workspace.toolMode,
                showGrid = workspace.settings.layout.showGrid,
                debugBounds = workspace.settings.graphics.debugPhysicsOverlay,
                deltaSeconds = dt,
            )
            renderer3D.lastDrawCalls
        }

        // Scene transition fade pass
        if (transitionFadeAlpha > 0.01f) {
            transitionFadeAlpha = (transitionFadeAlpha - dt * 2.2f).coerceAtLeast(0f)
            Gdx.gl.glEnable(GL20.GL_BLEND)
            transitionShapes.projectionMatrix.setToOrtho2D(0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
            transitionShapes.begin(ShapeRenderer.ShapeType.Filled)
            transitionShapes.setColor(0f, 0f, 0f, transitionFadeAlpha)
            transitionShapes.rect(0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
            transitionShapes.end()
        }

        // Collect telemetry stats
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)
        val stats = DebugStats(
            fps = engineClock.currentFps,
            frameTimeMs = engineClock.smoothedFrameTimeMs,
            entityCount = scene.objects.size,
            activeComponentCount = scene.objects.values.sumOf { it.components.count { c -> c.enabled } },
            drawCalls = drawCalls,
            physicsBodies2D = physics2D.getBodyCount(),
            usedMemoryMb = usedMb,
        )
        workspace.debugStats = stats
        statsBroadcastAccum += rawDelta
        if (statsBroadcastAccum >= 0.35f) {
            statsBroadcastAccum = 0f
            onStatsUpdated(stats)
        }

        // Render Scene2D HUD & Virtual Controls overlay
        hudOverlay.updateAndRender(
            deltaSeconds = rawDelta,
            mode = mode,
            dimensionMode = dimMode,
            stats = stats,
            showFps = workspace.settings.graphics.showFpsOverlay,
            showVirtualControls = workspace.settings.input.showVirtualControlsInPlay,
        )
    }

    private fun syncCameras(scene: Scene, mode: EngineMode) {
        val mainCamObj = if (mode != EngineMode.EDIT) {
            scene.objects.values.firstOrNull {
                scene.isActiveInHierarchy(it.id) && it.getComponent<CameraComponent>()?.let { c -> c.enabled && c.isMainCamera } == true
            }
        } else {
            null
        }

        if (mainCamObj != null) {
            val wt = scene.getWorldTransform(mainCamObj.id)
            val camComp = mainCamObj.getComponent<CameraComponent>()!!
            val aspect = if (Gdx.graphics.height > 0) Gdx.graphics.width.toFloat() / Gdx.graphics.height.toFloat() else 16f / 9f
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

    /**
     * Converts Android view drop coordinates into a 2D/3D world spawn point and instantiates the asset.
     */
    fun handleAssetDrop(relativePath: String, screenX: Float, screenY: Float) {
        if (!created) return
        Gdx.app?.postRunnable {
            if (!created) return@postRunnable
            val worldPos = if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
                Vec3(u.x, u.y, 0f)
            } else {
                val pickRay = camera3D.getPickRay(screenX, screenY)
                // Intersect with Y=0 ground plane if possible
                if (kotlin.math.abs(pickRay.direction.y) > 1e-4f) {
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

    // ---- Touch & Gesture Input ----

    private fun configureInput() {
        val gestureDetector = GestureDetector(object : GestureDetector.GestureAdapter() {
            override fun tap(x: Float, y: Float, count: Int, button: Int): Boolean {
                if (workspace.engineMode != EngineMode.EDIT) return false
                if (workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE) {
                    paintTileAt(x, y, erase = workspace.toolMode == ToolMode.TILE_ERASE)
                    return true
                }
                val picked = pickObjectAtScreen(x, y)
                workspace.selectSingle(picked?.id)
                if (count >= 2 && picked != null) {
                    focusOnSelected()
                }
                return true
            }

            override fun longPress(x: Float, y: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT) return false
                val picked = pickObjectAtScreen(x, y) ?: return false
                workspace.selectSingle(picked.id)
                onLongPressObject(picked.id, x, y)
                return true
            }

            override fun zoom(initialDistance: Float, distance: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT || distance <= 1f) return false
                val ratio = (initialDistance / distance).coerceIn(0.25f, 4f)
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
            ): Boolean {
                if (workspace.engineMode != EngineMode.EDIT) return false
                if (pointer1 == null || pointer2 == null) return false
                return true
            }
        })

        val pointerAdapter = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (pointer == 1) {
                    lastZoomInitial = workspace.camera2D.zoom
                    lastDistance3DInitial = workspace.camera3D.distance
                    activeGizmoAxis = GizmoAxis.NONE
                    draggingObjectId = null
                    return false
                }
                if (pointer > 0) return false

                lastTouchScreen = Vec2(screenX.toFloat(), screenY.toFloat())
                inputSnapshot.pointerDown = true
                inputSnapshot.pointerScreenPos = lastTouchScreen.copyOf()

                if (workspace.engineMode != EngineMode.EDIT) {
                    val u = camera2D.unproject(Vector3(screenX.toFloat(), screenY.toFloat(), 0f))
                    inputSnapshot.pointerWorldPos = Vec2(u.x, u.y)
                    return false
                }

                // Check 2D Gizmo handle hit
                if (workspace.dimensionMode == DimensionMode.MODE_2D) {
                    val primary = workspace.primarySelectedObject
                    if (primary != null && workspace.toolMode in setOf(ToolMode.MOVE, ToolMode.ROTATE, ToolMode.SCALE)) {
                        val u = camera2D.unproject(Vector3(screenX.toFloat(), screenY.toFloat(), 0f))
                        val wt = workspace.editorScene.getWorldTransform(primary.id)
                        val handleLen = 1.6f * camera2D.zoom
                        val hitRadius = 0.55f * camera2D.zoom
                        val axis = ViewportHitTester.pickGizmo2D(
                            workspace.toolMode,
                            u.x,
                            u.y,
                            wt.position.x,
                            wt.position.y,
                            handleLen,
                            hitRadius,
                        )
                        if (axis != GizmoAxis.NONE) {
                            activeGizmoAxis = axis
                            draggingObjectId = primary.id
                            dragStartPos = primary.transform.position.copyOf()
                            dragStartRot = primary.transform.rotationEuler.copyOf()
                            dragStartScale = primary.transform.scale.copyOf()
                            dragStartWorld2D = Vec2(u.x, u.y)
                            isPointerDragging = true
                            return true
                        }
                    }
                }
                isPointerDragging = true
                return false
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                if (pointer != 0 || !isPointerDragging) return false
                val dxPx = screenX.toFloat() - lastTouchScreen.x
                val dyPx = screenY.toFloat() - lastTouchScreen.y
                lastTouchScreen = Vec2(screenX.toFloat(), screenY.toFloat())

                if (workspace.engineMode != EngineMode.EDIT) return false

                if (workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE) {
                    paintTileAt(screenX.toFloat(), screenY.toFloat(), erase = workspace.toolMode == ToolMode.TILE_ERASE)
                    return true
                }

                // Active Gizmo transformation in 2D
                val targetId = draggingObjectId
                if (targetId != null && activeGizmoAxis != GizmoAxis.NONE && workspace.dimensionMode == DimensionMode.MODE_2D) {
                    val obj = workspace.editorScene.getObject(targetId) ?: return false
                    val u = camera2D.unproject(Vector3(screenX.toFloat(), screenY.toFloat(), 0f))
                    val deltaX = u.x - dragStartWorld2D.x
                    val deltaY = u.y - dragStartWorld2D.y
                    val snap = workspace.settings.layout.snapToGrid
                    val step = workspace.settings.layout.snapStep

                    when (workspace.toolMode) {
                        ToolMode.MOVE -> {
                            if (activeGizmoAxis == GizmoAxis.X || activeGizmoAxis == GizmoAxis.CENTER) {
                                obj.transform.position.x = ViewportHitTester.snapValue(dragStartPos.x + deltaX, snap, step)
                            }
                            if (activeGizmoAxis == GizmoAxis.Y || activeGizmoAxis == GizmoAxis.CENTER) {
                                obj.transform.position.y = ViewportHitTester.snapValue(dragStartPos.y + deltaY, snap, step)
                            }
                        }
                        ToolMode.SCALE -> {
                            if (activeGizmoAxis == GizmoAxis.X || activeGizmoAxis == GizmoAxis.CENTER) {
                                obj.transform.scale.x = (dragStartScale.x + deltaX).coerceAtLeast(0.1f)
                            }
                            if (activeGizmoAxis == GizmoAxis.Y || activeGizmoAxis == GizmoAxis.CENTER) {
                                obj.transform.scale.y = (dragStartScale.y + deltaY).coerceAtLeast(0.1f)
                            }
                        }
                        ToolMode.ROTATE -> {
                            val angleRad = atan2((u.y - dragStartPos.y).toDouble(), (u.x - dragStartPos.x).toDouble())
                            obj.transform.rotationEuler.z = (angleRad * MathUtil.RAD_TO_DEG).toFloat()
                        }
                        else -> Unit
                    }
                    workspace.notifyStateChanged()
                    return true
                }

                // Pan in 2D or Orbit in 3D when dragging on viewport space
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
                            workspace.markDirty("Gizmo transform ${obj.name}")
                        }
                    }
                }
                activeGizmoAxis = GizmoAxis.NONE
                draggingObjectId = null
                isPointerDragging = false
                return false
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                if (workspace.engineMode != EngineMode.EDIT) return false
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

    private fun pickObjectAtScreen(screenX: Float, screenY: Float) =
        if (workspace.dimensionMode == DimensionMode.MODE_2D) {
            val u = camera2D.unproject(Vector3(screenX, screenY, 0f))
            ViewportHitTester.pick2D(workspace.editorScene, u.x, u.y)
        } else {
            val pickRay = camera3D.getPickRay(screenX, screenY)
            val ray = Ray3(
                Vec3(pickRay.origin.x, pickRay.origin.y, pickRay.origin.z),
                Vec3(pickRay.direction.x, pickRay.direction.y, pickRay.direction.z),
            )
            ViewportHitTester.pick3D(workspace.editorScene, ray)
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
