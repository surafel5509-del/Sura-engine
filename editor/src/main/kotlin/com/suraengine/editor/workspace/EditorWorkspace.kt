package com.suraengine.editor.workspace

import com.suraengine.core.assets.AssetCategory
import com.suraengine.core.assets.AssetClassifier
import com.suraengine.core.assets.AssetDatabase
import com.suraengine.core.assets.BuiltInAssetPackGenerator
import com.suraengine.core.components.*
import com.suraengine.core.engine.DebugStats
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineEvent
import com.suraengine.core.engine.EngineEventBus
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.models.ModelTemplate3D
import com.suraengine.core.models.ProceduralMesh3D
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.project.SuraProject
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.PrefabAsset
import com.suraengine.core.scene.Scene
import com.suraengine.core.serialization.SceneSerializer
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.undo.*
import com.suraengine.editor.console.ConsoleLogger
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.hierarchy.HierarchyTreeModel
import com.suraengine.editor.timeline.TimelineController
import com.suraengine.editor.viewport.Camera2DViewportState
import com.suraengine.editor.viewport.Camera3DViewportState
import com.suraengine.editor.viewport.CameraPreset3D
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.TransformSpace
import com.suraengine.editor.viewport.ViewportShadingMode
import com.suraengine.editor.viewport.ViewportTab
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

enum class LeftPanelTab { HIERARCHY, ASSETS }
enum class BottomPanelTab { CONSOLE, PROJECT_FILES, TIMELINE, DEBUG, BUILD_LOGS }

/** Right-dock tabs: the new Lighting workspace sits beside Inspector and Settings. */
enum class InspectorTab(val label: String) {
    INSPECTOR("Inspector"),
    LIGHTING("Lighting"),
    SETTINGS("Settings"),
}

enum class ObjectPreset(val label: String) {
    EMPTY("Empty GameObject"),
    SPRITE_2D("2D Sprite"),
    PHYSICS_BOX_2D("2D Physics Box"),
    TILEMAP_2D("2D TileMap"),
    PARALLAX_2D("2D Parallax Layer"),
    PARTICLE_EMITTER("Particle Emitter"),
    CUBE_3D("3D Cube"),
    SPHERE_3D("3D Sphere"),
    CYLINDER_3D("3D Cylinder"),
    CAPSULE_3D("3D Capsule"),
    TORUS_3D("3D Torus"),
    PYRAMID_3D("3D Pyramid"),
    PLANE_3D("3D Ground Plane"),
    RACE_CAR_3D("3D Race Car"),
    RACING_WHEEL_3D("3D Racing Wheel"),
    STUNT_RAMP_3D("3D Stunt Ramp"),
    START_GANTRY_3D("3D Start Gantry"),
    SKYSCRAPER_3D("3D Skyscraper"),
    PINE_TREE_3D("3D Pine Tree"),
    CAMERA("Camera"),
    DIRECTIONAL_LIGHT("Directional Light"),
    POINT_LIGHT("Point Light"),
    SPOT_LIGHT("Spot Light"),
    LIGHT_2D("2D Radial Light"),
    AUDIO_SOURCE("Audio Source"),
    AUDIO_LISTENER("Audio Listener"),
    RIGIDBODY_3D("3D Rigidbody"),
}

class EditorWorkspace(
    val projectManager: ProjectManager,
    val settings: EngineSettings = EngineSettings(),
    val eventBus: EngineEventBus = EngineEventBus(),
    val console: ConsoleLogger = ConsoleLogger(),
    val undoRedo: UndoRedoManager = UndoRedoManager(),
    val hierarchyModel: HierarchyTreeModel = HierarchyTreeModel(),
    val timeline: TimelineController = TimelineController(),
) {
    var activeProject: SuraProject? = null
        private set
    var assetDatabase: AssetDatabase? = null
        private set

    /**
     * Authoritative scene edited in EDIT mode. Never directly mutated by Play mode physics/scripts.
     */
    var editorScene: Scene = Scene(name = "MainScene")
        private set

    /**
     * Isolated deep copy executed while in PLAY or PAUSED mode.
     */
    var runtimeScene: Scene? = null
        private set

    val activeScene: Scene
        get() = if (engineMode == EngineMode.EDIT) editorScene else (runtimeScene ?: editorScene)

    var engineMode: EngineMode = EngineMode.EDIT
        private set
    var dimensionMode: DimensionMode = DimensionMode.MODE_2D
        private set
    var toolMode: ToolMode = ToolMode.MOVE
        private set
    var viewportTab: ViewportTab = ViewportTab.SCENE
    var transformSpace: TransformSpace = TransformSpace.WORLD
    var leftTab: LeftPanelTab = LeftPanelTab.HIERARCHY
    var bottomTab: BottomPanelTab = BottomPanelTab.CONSOLE
    var isDirty: Boolean = false
        private set
    var activeTileBrushId: Int = 0

    val camera2D = Camera2DViewportState()
    val camera3D = Camera3DViewportState()

    // ---- v3.0 Unity-6-class viewport chrome state ----
    var viewportShading: ViewportShadingMode = ViewportShadingMode.SHADED
        private set
    var cameraPreset3D: CameraPreset3D = CameraPreset3D.FREE
        private set
    var inspectorTab: InspectorTab = InspectorTab.INSPECTOR
        private set
    var isViewportMaximized3D: Boolean = false
        private set
    var compactChrome: Boolean = true
        private set
    var gizmoSpace: TransformSpace
        get() = transformSpace
        set(value) {
            transformSpace = value
            notifyStateChanged()
        }
    var debugStats: DebugStats = DebugStats()

    private val _selectedIds = LinkedHashSet<String>()
    val selectedIds: Set<String> get() = _selectedIds.toSet()

    val primarySelectedObject: GameObject?
        get() = _selectedIds.lastOrNull()?.let { activeScene.getObject(it) }

    private val stateListeners = CopyOnWriteArrayList<() -> Unit>()

    fun addStateListener(listener: () -> Unit): () -> Unit {
        stateListeners.add(listener)
        return { stateListeners.remove(listener) }
    }

    fun notifyStateChanged() {
        for (l in stateListeners) l()
    }

    // ---- Project Lifecycle ----

    fun createNewProject(name: String, template: ProjectTemplate): SuraProject {
        stopPlayIfRunning()
        val (project, scene) = projectManager.createProject(name, template)
        bindProject(project, scene)
        console.success(LogCategory.ENGINE, "Created project '${project.config.name}' (${template.displayName})")
        return project
    }

    fun openProject(projectDir: Path): SuraProject {
        stopPlayIfRunning()
        val (project, scene) = projectManager.openProject(projectDir)
        bindProject(project, scene)
        console.info(LogCategory.ENGINE, "Opened project '${project.config.name}' from ${projectDir.fileName}")
        return project
    }

    fun openOrCreateDefaultProject(): SuraProject {
        val recents = projectManager.listRecentProjects()
        if (recents.isNotEmpty()) {
            val first = java.nio.file.Paths.get(recents.first().path)
            if (Files.exists(first)) {
                val opened = openProject(first)
                // If user only had an older untextured v1 StarterPlatformer, create the v2 rich showcase project
                val playerTex = editorScene.findByName("Player")?.getComponent<SpriteRendererComponent>()?.textureAssetPath
                if (opened.config.name == "StarterPlatformer" && playerTex.isNullOrBlank()) {
                    return createNewProject("SuraPlatformerPro", ProjectTemplate.PLATFORMER_2D)
                }
                return opened
            }
        }
        return createNewProject("SuraPlatformerPro", ProjectTemplate.PLATFORMER_2D)
    }

    private fun bindProject(project: SuraProject, scene: Scene) {
        activeProject = project
        editorScene = scene
        runtimeScene = null
        dimensionMode = scene.dimensionMode
        viewportTab = ViewportTab.SCENE
        _selectedIds.clear()
        val defaultSel = scene.findByName("Player")?.id ?: scene.rootIds.firstOrNull()
        if (defaultSel != null) _selectedIds.add(defaultSel)
        undoRedo.clear()
        isDirty = false
        assetDatabase = AssetDatabase(project.rootDir).also { it.refresh() }
        eventBus.publish(EngineEvent.ProjectOpened(project.config.name, project.rootDir.toString()))
        eventBus.publish(EngineEvent.SceneLoaded(scene.id, scene.name))
        notifyStateChanged()
    }

    fun saveProject(): Boolean {
        val project = activeProject ?: return false
        projectManager.saveProject(project, editorScene)
        projectManager.clearRecoverySnapshots(project)
        isDirty = false
        assetDatabase?.refresh()
        console.success(LogCategory.ENGINE, "Saved project '${project.config.name}' and scene '${editorScene.name}'.")
        notifyStateChanged()
        return true
    }

    fun writeAutoRecovery(): Boolean {
        val project = activeProject ?: return false
        if (!isDirty) return false
        projectManager.writeRecoverySnapshot(project, editorScene, settings.storage.maxRecoverySnapshots)
        return true
    }

    fun createNewScene(name: String, mode: DimensionMode = dimensionMode): Scene {
        stopPlayIfRunning()
        val project = activeProject
        val cleanName = name.trim().ifEmpty { "Scene_${System.currentTimeMillis()}" }
        val newScene = Scene(name = cleanName, dimensionMode = mode)
        newScene.createObject(
            name = "Main Camera",
            position = if (mode == DimensionMode.MODE_3D) Vec3(0f, 3f, 8f) else Vec3(0f, 0f, 10f),
            components = listOf(
                CameraComponent(
                    projection = if (mode == DimensionMode.MODE_3D) CameraProjection.PERSPECTIVE else CameraProjection.ORTHOGRAPHIC,
                ),
            ),
        )
        editorScene = newScene
        dimensionMode = mode
        _selectedIds.clear()
        undoRedo.clear()
        if (project != null) {
            val rel = "Scenes/$cleanName.surascene.json"
            project.activeScenePath = rel
            projectManager.saveScene(project, newScene, rel)
            assetDatabase?.refresh()
        }
        isDirty = false
        console.info(LogCategory.SCENE, "Created scene '$cleanName' ($mode)")
        eventBus.publish(EngineEvent.SceneLoaded(newScene.id, newScene.name))
        notifyStateChanged()
        return newScene
    }

    fun loadScene(relativePath: String): Boolean {
        val project = activeProject ?: return false
        stopPlayIfRunning()
        val loaded = projectManager.loadScene(project, relativePath)
        editorScene = loaded
        dimensionMode = loaded.dimensionMode
        _selectedIds.clear()
        undoRedo.clear()
        isDirty = false
        console.info(LogCategory.SCENE, "Loaded scene '${loaded.name}' ($relativePath)")
        eventBus.publish(EngineEvent.SceneLoaded(loaded.id, loaded.name))
        notifyStateChanged()
        return true
    }

    // ---- Play / Pause / Stop / Restart (Strict Runtime Isolation) ----

    fun play() {
        when (engineMode) {
            EngineMode.EDIT -> {
                val prev = engineMode
                runtimeScene = editorScene.deepCopy()
                engineMode = EngineMode.PLAY
                viewportTab = ViewportTab.GAME
                console.info(LogCategory.ENGINE, "Entered PLAY mode (isolated runtime scene copy).")
                eventBus.publish(EngineEvent.ModeChanged(prev, EngineMode.PLAY))
                notifyStateChanged()
            }
            EngineMode.PAUSED -> {
                val prev = engineMode
                engineMode = EngineMode.PLAY
                viewportTab = ViewportTab.GAME
                console.info(LogCategory.ENGINE, "Resumed PLAY mode.")
                eventBus.publish(EngineEvent.ModeChanged(prev, EngineMode.PLAY))
                notifyStateChanged()
            }
            EngineMode.PLAY -> Unit
        }
    }

    fun pause() {
        if (engineMode == EngineMode.PLAY) {
            engineMode = EngineMode.PAUSED
            console.info(LogCategory.ENGINE, "Paused game preview.")
            eventBus.publish(EngineEvent.ModeChanged(EngineMode.PLAY, EngineMode.PAUSED))
            notifyStateChanged()
        } else if (engineMode == EngineMode.PAUSED) {
            play()
        }
    }

    fun stop() {
        if (engineMode != EngineMode.EDIT) {
            val prev = engineMode
            runtimeScene = null
            engineMode = EngineMode.EDIT
            viewportTab = ViewportTab.SCENE
            console.info(LogCategory.ENGINE, "Stopped game preview; restored editor scene state.")
            eventBus.publish(EngineEvent.ModeChanged(prev, EngineMode.EDIT))
            notifyStateChanged()
        }
    }

    fun restart() {
        stop()
        play()
    }

    private fun stopPlayIfRunning() {
        if (engineMode != EngineMode.EDIT) stop()
    }

    // ---- Editor Tools & Mode ----

    fun setTool(mode: ToolMode) {
        toolMode = mode
        notifyStateChanged()
    }

    fun toggleDimensionMode(): DimensionMode {
        val next = if (dimensionMode == DimensionMode.MODE_2D) DimensionMode.MODE_3D else DimensionMode.MODE_2D
        setDimensionMode(next)
        return next
    }

    fun setDimensionMode(mode: DimensionMode) {
        dimensionMode = mode
        editorScene.dimensionMode = mode
        markDirty("Switched dimension mode to $mode")
        notifyStateChanged()
    }

    // ---- v3.0 Viewport Chrome (shading / gizmo space / camera presets) ----

    fun setViewportShading(mode: ViewportShadingMode) {
        viewportShading = mode
        console.info(LogCategory.ENGINE, "Viewport shading: ${mode.label}")
        notifyStateChanged()
    }

    fun cycleViewportShading(): ViewportShadingMode {
        setViewportShading(viewportShading.next())
        return viewportShading
    }

    fun toggleTransformSpace(): TransformSpace {
        transformSpace = if (transformSpace == TransformSpace.WORLD) TransformSpace.LOCAL else TransformSpace.WORLD
        console.info(LogCategory.ENGINE, "Gizmo space: ${transformSpace.name.lowercase().replaceFirstChar { it.uppercase() }}")
        notifyStateChanged()
        return transformSpace
    }

    fun applyCameraPreset(preset: CameraPreset3D) {
        cameraPreset3D = preset
        camera3D.applyPreset(preset)
        notifyStateChanged()
    }

    fun cycleCameraPreset(): CameraPreset3D {
        applyCameraPreset(cameraPreset3D.next())
        return cameraPreset3D
    }

    /** Frames the current selection (or the whole scene) in the 3D viewport — Unity's "F". */
    fun frameSelectionInViewport3D() {
        val targets = if (_selectedIds.isEmpty()) activeScene.objects.values.toList()
        else _selectedIds.mapNotNull { activeScene.getObject(it) }
        if (targets.isEmpty()) return
        camera3D.frame(targets)
        cameraPreset3D = CameraPreset3D.FREE
        notifyStateChanged()
    }

    fun setInspectorTab(tab: InspectorTab) {
        inspectorTab = tab
        notifyStateChanged()
    }

    fun setViewportMaximized3D(maximized: Boolean) {
        isViewportMaximized3D = maximized
        notifyStateChanged()
    }

    fun toggleViewportMaximized3D(): Boolean {
        setViewportMaximized3D(!isViewportMaximized3D)
        return isViewportMaximized3D
    }

    fun setCompactChrome(compact: Boolean) {
        compactChrome = compact
        notifyStateChanged()
    }

    // ---- Selection ----

    fun selectSingle(id: String?) {
        _selectedIds.clear()
        if (id != null && activeScene.getObject(id) != null) {
            _selectedIds.add(id)
        }
        eventBus.publish(EngineEvent.SelectionChanged(selectedIds))
        notifyStateChanged()
    }

    fun toggleMultiSelect(id: String) {
        if (activeScene.getObject(id) == null) return
        if (!_selectedIds.add(id)) {
            _selectedIds.remove(id)
        }
        eventBus.publish(EngineEvent.SelectionChanged(selectedIds))
        notifyStateChanged()
    }

    fun clearSelection() {
        if (_selectedIds.isNotEmpty()) {
            _selectedIds.clear()
            eventBus.publish(EngineEvent.SelectionChanged(emptySet()))
            notifyStateChanged()
        }
    }

    // ---- Hierarchy & Object Creation (Undoable) ----

    fun createPresetObject(preset: ObjectPreset, parentId: String? = null, position: Vec3 = Vec3.ZERO): GameObject {
        val obj = when (preset) {
            ObjectPreset.EMPTY -> GameObject(name = uniqueName("Empty"))
            ObjectPreset.SPRITE_2D -> GameObject(
                name = uniqueName("Sprite"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    SpriteRendererComponent(
                        textureAssetPath = "Assets/Textures/Props/crate.png",
                        color = ColorRgba.WHITE,
                        width = 1.2f,
                        height = 1.2f,
                        filterMode = TextureFilterMode.NEAREST,
                    ),
                ),
            )
            ObjectPreset.PHYSICS_BOX_2D -> GameObject(
                name = uniqueName("PhysicsCrate"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    SpriteRendererComponent(
                        textureAssetPath = "Assets/Textures/Props/crate.png",
                        color = ColorRgba.WHITE,
                        width = 1.2f,
                        height = 1.2f,
                        filterMode = TextureFilterMode.NEAREST,
                    ),
                    Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC),
                    Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(1.2f, 1.2f)),
                ),
            )
            ObjectPreset.TILEMAP_2D -> GameObject(
                name = uniqueName("TileMap"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    TileMapComponent(),
                ),
            )
            ObjectPreset.PARALLAX_2D -> GameObject(
                name = uniqueName("ParallaxLayer"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    ParallaxComponent(),
                ),
            )
            ObjectPreset.PARTICLE_EMITTER -> GameObject(
                name = uniqueName("Particles"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    ParticleEmitterComponent(),
                ),
            )
            ObjectPreset.CUBE_3D -> GameObject(
                name = uniqueName("Cube"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.BOX, diffuseColor = ColorRgba.MUTED_BLUE),
                    Collider3DComponent(shape = ColliderShape3D.BOX),
                ),
            )
            ObjectPreset.SPHERE_3D -> GameObject(
                name = uniqueName("Sphere"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.SPHERE, diffuseColor = ColorRgba.MUTED_AMBER),
                    Collider3DComponent(shape = ColliderShape3D.SPHERE),
                ),
            )
            ObjectPreset.CYLINDER_3D -> GameObject(
                name = uniqueName("Cylinder"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.CYLINDER),
                    Collider3DComponent(shape = ColliderShape3D.BOX),
                ),
            )
            ObjectPreset.PLANE_3D -> GameObject(
                name = uniqueName("Plane"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf(), scale = Vec3(10f, 0.2f, 10f)),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.BOX, diffuseColor = ColorRgba.fromHex("#373D47")),
                    Collider3DComponent(shape = ColliderShape3D.BOX),
                ),
            )
            ObjectPreset.CAMERA -> GameObject(
                name = uniqueName("Camera"),
                components = mutableListOf(
                    TransformComponent(position = if (dimensionMode == DimensionMode.MODE_3D) Vec3(0f, 3f, 8f) else Vec3(0f, 0f, 10f)),
                    CameraComponent(
                        projection = if (dimensionMode == DimensionMode.MODE_3D) CameraProjection.PERSPECTIVE else CameraProjection.ORTHOGRAPHIC,
                        isMainCamera = false,
                    ),
                ),
            )
            ObjectPreset.DIRECTIONAL_LIGHT -> GameObject(
                name = uniqueName("DirectionalLight"),
                components = mutableListOf(
                    TransformComponent(position = Vec3(2f, 6f, 2f)),
                    LightComponent(lightType = LightType.DIRECTIONAL),
                ),
            )
            ObjectPreset.POINT_LIGHT -> GameObject(
                name = uniqueName("PointLight"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    LightComponent(lightType = LightType.POINT, range = 10f),
                ),
            )
            ObjectPreset.LIGHT_2D -> GameObject(
                name = uniqueName("Light2D"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    LightComponent(lightType = LightType.LIGHT_2D_RADIAL, range = 5f),
                ),
            )
            ObjectPreset.CAPSULE_3D -> GameObject(
                name = uniqueName("Capsule"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.CAPSULE, diffuseColor = ColorRgba.MUTED_BLUE),
                    Collider3DComponent(shape = ColliderShape3D.CAPSULE, radius = 0.35f),
                ),
            )
            ObjectPreset.TORUS_3D -> GameObject(
                name = uniqueName("Torus"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.TORUS, diffuseColor = ColorRgba.MUTED_AMBER, metallic = 0.7f, roughness = 0.25f),
                    Collider3DComponent(shape = ColliderShape3D.MESH_BOUNDS, size = Vec3(1.1f, 0.35f, 1.1f)),
                ),
            )
            ObjectPreset.PYRAMID_3D -> GameObject(
                name = uniqueName("Pyramid"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.PYRAMID, diffuseColor = ColorRgba.fromHex("#D8B36A")),
                    Collider3DComponent(shape = ColliderShape3D.BOX),
                ),
            )
            ObjectPreset.RACE_CAR_3D -> createModelPresetObject("RaceCar", ModelTemplate3D.SPORTS_CAR, "sports_car_3d", position)
            ObjectPreset.RACING_WHEEL_3D -> createModelPresetObject("RacingWheel", ModelTemplate3D.RACING_WHEEL, "racing_wheel_3d", position)
            ObjectPreset.STUNT_RAMP_3D -> createModelPresetObject("StuntRamp", ModelTemplate3D.RAMP_JUMP, "ramp_jump_3d", position)
            ObjectPreset.START_GANTRY_3D -> createModelPresetObject("StartGantry", ModelTemplate3D.START_GANTRY, "start_gantry_3d", position)
            ObjectPreset.SKYSCRAPER_3D -> createModelPresetObject("Skyscraper", ModelTemplate3D.CITY_BUILDING, "city_building_3d", position)
            ObjectPreset.PINE_TREE_3D -> createModelPresetObject("PineTree", ModelTemplate3D.PINE_TREE, "lowpoly_tree", position)
            ObjectPreset.SPOT_LIGHT -> GameObject(
                name = uniqueName("SpotLight"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    LightComponent(lightType = LightType.SPOT, range = 22f, spotAngle = 48f, innerSpotAngle = 22f),
                ),
            )
            ObjectPreset.AUDIO_LISTENER -> GameObject(
                name = uniqueName("AudioListener"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    AudioListenerComponent(),
                ),
            )
            ObjectPreset.RIGIDBODY_3D -> GameObject(
                name = uniqueName("Rigidbody3D"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(primitiveType = PrimitiveMeshType.BOX, diffuseColor = ColorRgba.MUTED_BLUE),
                    Rigidbody3DComponent(bodyType = PhysicsBodyType.DYNAMIC),
                    Collider3DComponent(shape = ColliderShape3D.BOX),
                ),
            )
            ObjectPreset.AUDIO_SOURCE -> GameObject(
                name = uniqueName("AudioSource"),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    AudioSourceComponent(),
                ),
            )
        }
        undoRedo.execute(CreateObjectCommand(editorScene, obj, parentId))
        selectSingle(obj.id)
        markDirty("Created ${obj.name}")
        console.info(LogCategory.SCENE, "Created '${obj.name}' (${preset.label})")
        return editorScene.getObject(obj.id)!!
    }

    /**
     * Builds a 3D object from one of the [ProceduralMesh3D] templates. When the template has a
     * matching built-in `.obj` asset it is installed into the project and referenced by the mesh
     * renderer, so the object can immediately be re-opened in the 3D Model Editor.
     */
    private fun createModelPresetObject(
        baseName: String,
        template: ModelTemplate3D,
        builtInAssetId: String,
        position: Vec3,
    ): GameObject {
        val renderer = MeshRendererComponent(
            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
            diffuseColor = ColorRgba.WHITE,
            metallic = 0.35f,
            roughness = 0.4f,
        )
        val project = activeProject
        val entry = BuiltInAssetPackGenerator.catalog.firstOrNull { it.id == builtInAssetId }
        if (project != null && entry != null) {
            BuiltInAssetPackGenerator.installAsset(project.rootDir, builtInAssetId)
            renderer.modelAssetPath = entry.relativePath
        }
        val axisScale = when (template) {
            ModelTemplate3D.START_GANTRY -> Vec3(1f, 1f, 1f)
            ModelTemplate3D.CITY_BUILDING -> Vec3(1.2f, 2.4f, 1.2f)
            else -> Vec3.ONE
        }
        return GameObject(
            name = uniqueName(baseName),
            components = mutableListOf(
                TransformComponent(position = position.copyOf(), scale = axisScale),
                renderer,
                Collider3DComponent(
                    shape = ColliderShape3D.MESH_BOUNDS,
                    size = Vec3(1.6f, 1.6f, 1.6f),
                    isTrigger = true,
                ),
            ),
        )
    }

    /**
     * Spawns any editable 3D template (used by the Model Editor's "New Model" flow).
     */
    fun spawnModelTemplate3D(template: ModelTemplate3D, position: Vec3 = Vec3(0f, 1f, 0f)): GameObject {
        val builtIn = MODEL_TEMPLATE_ASSET_IDS[template]
        return if (builtIn != null) {
            createModelPresetObject(template.displayName.replace(" ", ""), template, builtIn, position)
                .also { created ->
                    undoRedo.execute(CreateObjectCommand(editorScene, created, null))
                    selectSingle(created.id)
                    markDirty("Spawned ${template.displayName}")
                }
        } else {
            val mesh = ProceduralMesh3D.createTemplate(template)
            val obj = GameObject(
                name = uniqueName(template.displayName.replace(" ", "")),
                components = mutableListOf(
                    TransformComponent(position = position.copyOf()),
                    MeshRendererComponent(
                        primitiveType = primitiveTypeFor(template),
                        diffuseColor = ColorRgba.WHITE,
                    ),
                    Collider3DComponent(shape = ColliderShape3D.MESH_BOUNDS, size = Vec3(1f, 1f, 1f), isTrigger = true),
                ),
            )
            undoRedo.execute(CreateObjectCommand(editorScene, obj, null))
            selectSingle(obj.id)
            markDirty("Spawned ${mesh.name}")
            editorScene.getObject(obj.id)!!
        }
    }

    private fun primitiveTypeFor(template: ModelTemplate3D): PrimitiveMeshType = when (template) {
        ModelTemplate3D.CUBE -> PrimitiveMeshType.BOX
        ModelTemplate3D.SPHERE -> PrimitiveMeshType.SPHERE
        ModelTemplate3D.CYLINDER -> PrimitiveMeshType.CYLINDER
        ModelTemplate3D.CONE -> PrimitiveMeshType.CONE
        ModelTemplate3D.TORUS -> PrimitiveMeshType.TORUS
        ModelTemplate3D.CAPSULE -> PrimitiveMeshType.CAPSULE
        ModelTemplate3D.PYRAMID -> PrimitiveMeshType.PYRAMID
        else -> PrimitiveMeshType.BOX
    }

    /**
     * Drag-and-drop an asset from the Asset Browser directly onto the Scene Viewport.
     */
    fun instantiateAssetAt(relativePath: String, worldPos: Vec3): GameObject? {
        val category = AssetClassifier.classify(relativePath)
        val baseName = relativePath.substringAfterLast('/').substringBeforeLast('.')
        return when (category) {
            AssetCategory.TEXTURES, AssetCategory.SPRITES -> {
                val isAtlas = relativePath.endsWith(".atlas", ignoreCase = true)
                val obj = GameObject(
                    name = uniqueName(baseName),
                    components = mutableListOf(
                        TransformComponent(position = worldPos.copyOf()),
                        SpriteRendererComponent(
                            textureAssetPath = if (isAtlas) "" else relativePath,
                            atlasAssetPath = if (isAtlas) relativePath else "",
                        ),
                    ),
                )
                undoRedo.execute(CreateObjectCommand(editorScene, obj))
                selectSingle(obj.id)
                markDirty("Dropped sprite $relativePath")
                editorScene.getObject(obj.id)
            }
            AssetCategory.MODELS -> {
                val obj = GameObject(
                    name = uniqueName(baseName),
                    components = mutableListOf(
                        TransformComponent(position = worldPos.copyOf()),
                        MeshRendererComponent(primitiveType = PrimitiveMeshType.CUSTOM_MODEL, modelAssetPath = relativePath),
                        Collider3DComponent(shape = ColliderShape3D.BOX),
                    ),
                )
                undoRedo.execute(CreateObjectCommand(editorScene, obj))
                selectSingle(obj.id)
                markDirty("Dropped 3D model $relativePath")
                editorScene.getObject(obj.id)
            }
            AssetCategory.AUDIO -> {
                val obj = GameObject(
                    name = uniqueName(baseName),
                    components = mutableListOf(
                        TransformComponent(position = worldPos.copyOf()),
                        AudioSourceComponent(audioAssetPath = relativePath, playOnAwake = false),
                    ),
                )
                undoRedo.execute(CreateObjectCommand(editorScene, obj))
                selectSingle(obj.id)
                markDirty("Dropped audio $relativePath")
                editorScene.getObject(obj.id)
            }
            AssetCategory.PREFABS -> {
                val project = activeProject ?: return null
                val json = String(Files.readAllBytes(project.resolve(relativePath)), StandardCharsets.UTF_8)
                val prefab = SceneSerializer.prefabFromJson(json)
                val inst = prefab.instantiateInto(editorScene, position = worldPos)
                if (inst != null) {
                    selectSingle(inst.id)
                    markDirty("Instantiated prefab $relativePath")
                }
                inst
            }
            AssetCategory.SCRIPTS -> {
                val target = primarySelectedObject ?: createPresetObject(ObjectPreset.EMPTY, position = worldPos)
                val comp = ScriptComponent(scriptAssetPath = relativePath, className = baseName)
                undoRedo.execute(AddComponentCommand(editorScene, target.id, comp))
                markDirty("Attached script $relativePath to ${target.name}")
                target
            }
            AssetCategory.SCENES -> {
                loadScene(relativePath)
                null
            }
            else -> null
        }
    }

    fun installBuiltInAsset(entryId: String): String? {
        val project = activeProject ?: return null
        val entry = BuiltInAssetPackGenerator.catalog.firstOrNull { it.id == entryId } ?: return null
        BuiltInAssetPackGenerator.installAsset(project.rootDir, entryId) ?: return null
        assetDatabase?.refresh()
        console.success(LogCategory.ASSETS, "Installed asset '${entry.title}' -> ${entry.relativePath}")
        notifyStateChanged()
        return entry.relativePath
    }

    fun installAllBuiltInAssets(): Int {
        val project = activeProject ?: return 0
        val count = BuiltInAssetPackGenerator.installAllAssets(project.rootDir)
        assetDatabase?.refresh()
        console.success(LogCategory.ASSETS, "Installed full SURA Studio Asset Pack ($count built-in assets).")
        notifyStateChanged()
        return count
    }

    fun spawnBuiltInAsset(entryId: String, worldPos: Vec3 = Vec3(camera2D.centerX, camera2D.centerY, 0f)): GameObject? {
        val project = activeProject ?: return null
        val entry = BuiltInAssetPackGenerator.catalog.firstOrNull { it.id == entryId } ?: return null
        BuiltInAssetPackGenerator.installAsset(project.rootDir, entryId)
        assetDatabase?.refresh()
        return when (entry.group) {
            com.suraengine.core.assets.AssetPackGroup.MODELS_3D -> {
                val obj = GameObject(
                    name = uniqueName(entry.title.replace(" ", "")),
                    components = mutableListOf(
                        TransformComponent(position = worldPos.copyOf()),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = entry.relativePath,
                            diffuseColor = ColorRgba.fromHex("#C8D4E6"),
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX),
                    ),
                )
                undoRedo.execute(CreateObjectCommand(editorScene, obj))
                selectSingle(obj.id)
                markDirty("Spawned 3D ${entry.title}")
                editorScene.getObject(obj.id)
            }
            com.suraengine.core.assets.AssetPackGroup.AUDIO -> {
                instantiateAssetAt(entry.relativePath, worldPos)
            }
            else -> {
                val isBg = entry.id.startsWith("bg_")
                val obj = if (isBg) {
                    GameObject(
                        name = uniqueName(entry.title.replace(" ", "")),
                        components = mutableListOf(
                            TransformComponent(position = worldPos.copyOf()),
                            ParallaxComponent(
                                textureAssetPath = entry.relativePath,
                                scrollFactorX = 0.25f,
                                scrollFactorY = 0.1f,
                                repeatX = true,
                                sortingOrder = -30,
                            ),
                        ),
                    )
                } else {
                    GameObject(
                        name = uniqueName(entry.title.replace(" ", "")),
                        components = mutableListOf(
                            TransformComponent(position = worldPos.copyOf()),
                            SpriteRendererComponent(
                                textureAssetPath = entry.relativePath,
                                width = entry.defaultWidthWorld,
                                height = entry.defaultHeightWorld,
                                sortingOrder = if (entry.group == com.suraengine.core.assets.AssetPackGroup.TERRAIN) 0 else 6,
                                spriteSheetCols = entry.sheetCols,
                                spriteSheetRows = entry.sheetRows,
                                filterMode = if (entry.pixelArt) TextureFilterMode.NEAREST else TextureFilterMode.LINEAR,
                                wrapMode = if (entry.tiledX) TextureWrapMode.REPEAT else TextureWrapMode.CLAMP,
                            ),
                        ),
                    )
                }
                undoRedo.execute(CreateObjectCommand(editorScene, obj))
                selectSingle(obj.id)
                markDirty("Spawned ${entry.title}")
                editorScene.getObject(obj.id)
            }
        }
    }

    fun deleteSelectedObjects() {
        val ids = _selectedIds.toList()
        if (ids.isEmpty()) return
        for (id in ids) {
            if (editorScene.getObject(id) != null) {
                undoRedo.execute(DeleteObjectCommand(editorScene, id))
            }
        }
        _selectedIds.clear()
        markDirty("Deleted ${ids.size} object(s)")
        eventBus.publish(EngineEvent.SelectionChanged(emptySet()))
        notifyStateChanged()
    }

    fun duplicateSelectedObject(): GameObject? {
        val primary = primarySelectedObject ?: return null
        val dup = editorScene.duplicateObject(primary.id) ?: return null
        selectSingle(dup.id)
        markDirty("Duplicated ${primary.name}")
        return dup
    }

    fun renameObject(id: String, newName: String) {
        undoRedo.execute(RenameObjectCommand(editorScene, id, newName))
        markDirty("Renamed object")
        notifyStateChanged()
    }

    fun reparentObject(id: String, newParentId: String?) {
        undoRedo.execute(ReparentObjectCommand(editorScene, id, newParentId))
        markDirty("Reparented object")
        notifyStateChanged()
    }

    fun toggleObjectActive(id: String) {
        val obj = editorScene.getObject(id) ?: return
        obj.active = !obj.active
        markDirty("Toggled active on ${obj.name}")
        notifyStateChanged()
    }

    fun reorderObject(id: String, deltaIndex: Int) {
        val obj = editorScene.getObject(id) ?: return
        val list = if (obj.parentId == null) editorScene.rootIds else editorScene.getObject(obj.parentId!!)?.childIds ?: return
        val current = list.indexOf(id)
        if (current < 0) return
        val next = (current + deltaIndex).coerceIn(0, list.lastIndex)
        if (next != current) {
            editorScene.reorderObject(id, next)
            markDirty("Reordered ${obj.name}")
            notifyStateChanged()
        }
    }

    fun saveSelectedAsPrefab(): String? {
        val project = activeProject ?: return null
        val target = primarySelectedObject ?: return null
        val prefab = PrefabAsset.fromSceneSubtree(editorScene, target.id, target.name) ?: return null
        val rel = "Prefabs/${target.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_")}.suraprefab.json"
        val file = project.resolve(rel)
        Files.createDirectories(file.parent)
        Files.write(file, (SceneSerializer.prefabToJson(prefab)).toByteArray(StandardCharsets.UTF_8))
        assetDatabase?.refresh()
        console.success(LogCategory.ASSETS, "Saved prefab: $rel")
        return rel
    }

    fun undo(): Boolean {
        val ok = undoRedo.undo()
        if (ok) {
            markDirty("Undo")
            notifyStateChanged()
        }
        return ok
    }

    fun redo(): Boolean {
        val ok = undoRedo.redo()
        if (ok) {
            markDirty("Redo")
            notifyStateChanged()
        }
        return ok
    }

    fun markDirty(reason: String) {
        isDirty = true
        eventBus.publish(EngineEvent.SceneModified(reason))
    }

    companion object {
        /** Maps editable mesh templates onto the pre-authored built-in `.obj` assets. */
        val MODEL_TEMPLATE_ASSET_IDS: Map<ModelTemplate3D, String> = mapOf(
            ModelTemplate3D.SPORTS_CAR to "sports_car_3d",
            ModelTemplate3D.RACING_WHEEL to "racing_wheel_3d",
            ModelTemplate3D.START_GANTRY to "start_gantry_3d",
            ModelTemplate3D.RAMP_JUMP to "ramp_jump_3d",
            ModelTemplate3D.ROAD_BARREL to "road_barrel_3d",
            ModelTemplate3D.CITY_BUILDING to "city_building_3d",
            ModelTemplate3D.PINE_TREE to "lowpoly_tree",
        )
    }

    private fun uniqueName(base: String): String {
        if (editorScene.findByName(base) == null) return base
        var idx = 1
        while (editorScene.findByName("${base}_$idx") != null) idx++
        return "${base}_$idx"
    }
}
