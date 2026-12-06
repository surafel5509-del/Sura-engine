package com.suraengine.android

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.badlogic.gdx.backends.android.AndroidFragmentApplication
import com.suraengine.android.platform.DeviceTuner
import com.suraengine.android.storage.SafAssetImporter
import com.suraengine.android.ui.*
import com.suraengine.core.animation.AnimationAuthoring
import com.suraengine.core.animation3d.AnimationLibrary3D
import com.suraengine.core.assets.gltf.GlbReader
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.SkeletalAnimatorComponent
import com.suraengine.core.assets.gltf.GlbSeverity
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.assets.AssetCategory
import com.suraengine.core.assets.AssetMetadata
import com.suraengine.core.components.ComponentRegistry
import com.suraengine.core.engine.DebugStats
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.Vec3
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.scripting.ScriptTemplates
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.GraphicsPreset
import com.suraengine.core.settings.applyPreset
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.viewport.CameraPreset3D
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.TransformSpace
import com.suraengine.editor.viewport.ViewportTab
import com.suraengine.editor.workspace.BottomPanelTab
import com.suraengine.editor.workspace.EditorWorkspace
import com.suraengine.editor.workspace.InspectorTab
import com.suraengine.editor.workspace.LeftPanelTab
import com.suraengine.editor.workspace.ObjectPreset
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class EditorActivity : AppCompatActivity(), AndroidFragmentApplication.Callbacks {

    private lateinit var app: SuraApplication
    private lateinit var workspace: EditorWorkspace
    private var viewportFragment: GdxViewportFragment? = null

    private lateinit var leftPanel: View
    private lateinit var rightPanel: View
    private lateinit var bottomPanel: View
    private lateinit var paneHierarchy: View
    private lateinit var paneAssets: View
    private lateinit var leftSplitDivider: View
    private lateinit var inspectorContainer: LinearLayout
    private lateinit var txtProjectSceneTitle: TextView
    private lateinit var txtViewportFps: TextView
    private lateinit var txtDebugTelemetry: TextView
    private lateinit var txtTimelineStatus: TextView
    private lateinit var txtStatusLeft: TextView
    private lateinit var txtStatusRight: TextView
    private lateinit var timelineView: TimelineView
    private lateinit var btnTimelineDuration: TextView
    private lateinit var profilerGraph: ProfilerGraphView

    private lateinit var hierarchyAdapter: HierarchyAdapter
    private lateinit var assetAdapter: AssetAdapter
    private lateinit var filesAdapter: AssetAdapter
    private lateinit var consoleAdapter: ConsoleAdapter
    private lateinit var buildLogsAdapter: ConsoleAdapter

    private var selectedAssetCategory: AssetCategory? = null
    private var assetSearchQuery: String = ""
    private var leftSplitMode: Boolean = true
    private var showingProjectSettingsTab: Boolean = false
    private var lightingTabSelected: Boolean = false
    private var viewportMaximized: Boolean = false
    private var unsubscribeWorkspace: (() -> Unit)? = null
    private var unsubscribeConsole: (() -> Unit)? = null

    // Android Storage Access Framework Launchers
    private val safImportAssetLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val project = workspace.activeProject ?: return@registerForActivityResult
        if (uri != null) {
            val importedPath = SafAssetImporter.importUriIntoProject(this, uri, project)
            if (importedPath != null) {
                workspace.assetDatabase?.refresh()
                TextureThumbnailCache.clear()
                viewportFragment?.gdxApp?.invalidateTextureCache(importedPath)
                workspace.console.success(LogCategory.ASSETS, "Imported via SAF: $importedPath")
                refreshAssetsUi()
                refreshInspectorUi()
            } else {
                workspace.console.error(LogCategory.ASSETS, "Failed to read selected file from SAF.")
            }
        }
    }

    /**
     * Imports every animation clip of the selected object's GLB into the project as editable
     * `.suraanim3d.json` assets and wires them onto the object's AnimatorComponent.
     */
    private fun importAnimationsFromSelectedModel() {
        val project = workspace.activeProject
        val go = workspace.primarySelectedObject
        if (project == null || go == null) {
            workspace.console.warn(LogCategory.ANIMATION, "Select an object with an imported GLB model first.")
            return
        }
        val mesh = go.getComponent<MeshRendererComponent>()
        val modelPath = mesh?.modelAssetPath.orEmpty()
        if (!modelPath.endsWith(".glb", ignoreCase = true) && !modelPath.endsWith(".gltf", ignoreCase = true)) {
            workspace.console.warn(LogCategory.ANIMATION, "'${go.name}' has no GLB model (selected model: '$modelPath').")
            return
        }
        val file = runCatching { project.rootDir.resolve(modelPath) }.getOrNull()
        if (file == null || !java.nio.file.Files.exists(file)) {
            workspace.console.error(LogCategory.ANIMATION, "Model file not found: $modelPath")
            return
        }
        val asset = runCatching {
            GlbReader.read(java.nio.file.Files.readAllBytes(file), file.fileName.toString())
        }.onFailure { ex ->
            workspace.console.error(LogCategory.ANIMATION, "Could not read '$modelPath': ${ex.message}")
        }.getOrNull() ?: return
        if (asset.animations.isEmpty()) {
            workspace.console.info(LogCategory.ANIMATION, "'$modelPath' has no glTF animations to import.")
            return
        }
        val prefix = file.fileName.toString().substringBeforeLast('.')
        val library = AnimationLibrary3D()
        val result = library.importFromModel(project.rootDir, asset, prefix = prefix)
        val animator = go.getComponent<SkeletalAnimatorComponent>()
            ?: SkeletalAnimatorComponent().also { go.addComponent(it) }
        animator.clipPaths = library.assets.map { it.relativePath }
        animator.defaultClip = result.clips.firstOrNull()?.name.orEmpty()
        animator.playOnAwake = true
        animator.isPlaying = true
        workspace.markDirty("Imported ${result.clips.size} animation clip(s)")
        refreshInspectorUi()
        refreshAssetsUi()
        workspace.console.success(
            LogCategory.ANIMATION,
            "Imported ${result.clips.size} clip(s) from ${asset.name} → ${library.assets.joinToString { it.relativePath }}",
        )
        result.report.warnings.forEach { workspace.console.warn(LogCategory.ANIMATION, it) }
    }

    /** SURA STUDIO v4.1: native GLB import (SAF picker → validate → preview → project import). */
    private val safImportGlbLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val project = workspace.activeProject
        if (uri == null || project == null) return@registerForActivityResult
        val name = SafAssetImporter.queryDisplayName(this, uri) ?: "model.glb"
        val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            workspace.console.error(LogCategory.ASSETS, "Could not read '$name' from storage.")
            return@registerForActivityResult
        }
        GlbImportDialogFragment().apply {
            fileName = name
            this.bytes = bytes
            projectRoot = project.rootDir
            onImported = { result ->
                workspace.assetDatabase?.refresh()
                refreshAssetsUi()
                TextureThumbnailCache.clear()
                viewportFragment?.gdxApp?.invalidateModelCache(result.modelRelativePath)
                val header = if (result.hasErrors) "Imported with errors" else "Imported GLB"
                workspace.console.success(
                    LogCategory.ASSETS,
                    "$header: ${result.asset.name} · ${result.asset.meshCount} meshes · ${result.asset.materialCount} materials · " +
                        "${result.asset.boneCount} bones · ${result.asset.animationCount} clips · ${result.texturesWritten} textures → ${result.modelRelativePath}",
                )
                // Drop the model straight into the open scene so the textured result is visible.
                if (workspace.activeProject != null) {
                    val placed = workspace.instantiateAssetAt(result.modelRelativePath, Vec3(0f, 0f, 0f))
                    if (placed != null) {
                        workspace.console.info(LogCategory.ASSETS, "Placed '${placed.name}' at world origin; material overrides load from ${result.manifestRelativePath}.")
                        refreshHierarchyUi()
                        viewportFragment?.gdxApp?.invalidateModelCache(result.modelRelativePath)
                    }
                }
                result.diagnostics.take(6).forEach { diagnostic ->
                    when (diagnostic.severity) {
                        GlbSeverity.ERROR -> workspace.console.error(LogCategory.ASSETS, diagnostic.format())
                        GlbSeverity.WARNING -> workspace.console.warn(LogCategory.ASSETS, diagnostic.format())
                        GlbSeverity.INFO -> workspace.console.info(LogCategory.ASSETS, diagnostic.format())
                    }
                }
            }
        }.show(supportFragmentManager, "glb_import")
    }

    private val safBackupZipLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val project = workspace.activeProject ?: return@registerForActivityResult
        if (uri != null) {
            runCatching {
                val tmpZip = Files.createTempFile("sura-backup-", ".zip")
                app.projectManager.backupProjectToZip(project, tmpZip)
                contentResolver.openOutputStream(uri)?.use { out -> Files.copy(tmpZip, out) }
                Files.deleteIfExists(tmpZip)
                workspace.console.success(LogCategory.ENGINE, "Backed up project '${project.config.name}' to ZIP.")
            }.onFailure {
                workspace.console.error(LogCategory.ENGINE, "Backup failed: ${it.message}")
            }
        }
    }

    private val safRestoreZipLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val tmpZip = Files.createTempFile("sura-restore-", ".zip")
                contentResolver.openInputStream(uri)?.use { inp ->
                    Files.copy(inp, tmpZip, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
                val (restored, _) = app.projectManager.restoreProjectFromZip(tmpZip, "Restored_${System.currentTimeMillis() % 1000}")
                Files.deleteIfExists(tmpZip)
                workspace.openProject(restored.rootDir)
                TextureThumbnailCache.clear()
                viewportFragment?.gdxApp?.invalidateTextureCache(null)
                workspace.console.success(LogCategory.ENGINE, "Restored project '${restored.config.name}' from ZIP.")
            }.onFailure {
                workspace.console.error(LogCategory.ENGINE, "Restore failed: ${it.message}")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        app = application as SuraApplication
        workspace = app.workspace

        bindViews()
        setupViewportFragment()
        setupTopMenus()
        setupToolbar()
        setupViewportHeader()
        setupLeftPanel()
        setupRightPanel()
        setupBottomPanel()
        setupPanelSplitters()

        unsubscribeWorkspace = workspace.addStateListener {
            runOnUiThread { refreshAllUi() }
        }
        unsubscribeConsole = workspace.console.subscribe {
            runOnUiThread { refreshConsoleUi() }
        }

        checkCrashRecovery()
        refreshAllUi()
    }

    private fun bindViews() {
        leftPanel = findViewById(R.id.leftPanel)
        rightPanel = findViewById(R.id.rightPanel)
        bottomPanel = findViewById(R.id.bottomPanel)
        paneHierarchy = findViewById(R.id.paneHierarchy)
        paneAssets = findViewById(R.id.paneAssets)
        leftSplitDivider = findViewById(R.id.leftSplitDivider)
        inspectorContainer = findViewById(R.id.inspectorContainer)
        txtProjectSceneTitle = findViewById(R.id.txtProjectSceneTitle)
        txtViewportFps = findViewById(R.id.txtViewportFps)
        txtDebugTelemetry = findViewById(R.id.txtDebugTelemetry)
        txtTimelineStatus = findViewById(R.id.txtTimelineStatus)
        txtStatusLeft = findViewById(R.id.txtStatusLeft)
        txtStatusRight = findViewById(R.id.txtStatusRight)
        timelineView = findViewById(R.id.timelineCanvasView)
        profilerGraph = findViewById(R.id.profilerGraph)
    }

    private fun setupViewportFragment() {
        val existing = supportFragmentManager.findFragmentById(R.id.viewportContainer) as? GdxViewportFragment
        val frag = existing ?: GdxViewportFragment().also {
            supportFragmentManager.beginTransaction()
                .replace(R.id.viewportContainer, it)
                .commit()
        }
        frag.onObjectLongPressed = { objectId, _, _ ->
            workspace.editorScene.getObject(objectId)?.let { go ->
                val anchor = findViewById<View>(R.id.viewportContainer)
                showObjectContextMenu(anchor, go.id, go.name)
            }
        }
        frag.onTelemetryUpdated = { stats -> updateDebugStats(stats) }
        frag.onTransformLiveUpdated = {
            if (!showingProjectSettingsTab) refreshInspectorUi()
        }
        viewportFragment = frag
    }

    // ---- TOP MENUS (File, Edit, View, Project, Scene, Build, Tools, Help) ----

    private fun setupTopMenus() {
        findViewById<View>(R.id.menuFile).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Project Hub (New / Open / Recent)...")
                menu.add(0, 2, 1, "Save Project & Scene")
                menu.add(0, 3, 2, "Save Project As...")
                menu.add(0, 4, 3, "New Scene...")
                menu.add(0, 5, 4, "Backup Project to ZIP...")
                menu.add(0, 6, 5, "Restore Project from ZIP...")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> openProjectHub()
                        2 -> workspace.saveProject()
                        3 -> promptSaveProjectAs()
                        4 -> promptNewScene()
                        5 -> safBackupZipLauncher.launch("${workspace.activeProject?.config?.name ?: "SuraProject"}.zip")
                        6 -> safRestoreZipLauncher.launch(arrayOf("application/zip", "*/*"))
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuEdit).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Undo ${workspace.undoRedo.nextUndoLabel ?: ""}")
                menu.add(0, 2, 1, "Redo ${workspace.undoRedo.nextRedoLabel ?: ""}")
                menu.add(0, 3, 2, "Duplicate Selected")
                menu.add(0, 4, 3, "Delete Selected")
                menu.add(0, 5, 4, "Save Selected as Prefab")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> workspace.undo()
                        2 -> workspace.redo()
                        3 -> workspace.duplicateSelectedObject()
                        4 -> workspace.deleteSelectedObjects()
                        5 -> workspace.saveSelectedAsPrefab()
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuView).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Toggle Left Panel")
                menu.add(0, 2, 1, "Toggle Right Inspector")
                menu.add(0, 3, 2, "Toggle Bottom Panel")
                menu.add(0, 4, 3, "Focus Camera on Selected")
                menu.add(0, 5, 4, "Reset Viewport Camera")
                menu.add(0, 6, 5, "Toggle Scene / Game View")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> togglePanel(leftPanel, R.id.splitterLeft)
                        2 -> togglePanel(rightPanel, R.id.splitterRight)
                        3 -> togglePanel(bottomPanel, R.id.splitterBottom)
                        4 -> viewportFragment?.gdxApp?.focusOnSelected()
                        5 -> resetViewportCamera()
                        6 -> {
                            workspace.viewportTab = if (workspace.viewportTab == ViewportTab.SCENE) ViewportTab.GAME else ViewportTab.SCENE
                            refreshViewportTabs()
                        }
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuProject).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Project Manager...")
                menu.add(0, 2, 1, "Studio Asset Library (50+ Built-in)...")
                menu.add(0, 3, 2, "Import Asset (SAF)...")
                menu.add(0, 4, 3, "Validate Missing Assets")
                menu.add(0, 5, 4, "Engine & Project Settings...")
                menu.add(0, 6, 5, getString(R.string.demo_deadzone))
                menu.add(0, 7, 6, getString(R.string.demo_apexdrift))
                menu.add(0, 8, 7, "Import GLB Model (glTF 2.0)...")
                menu.add(0, 9, 8, "Graphics Preset: ${workspace.settings.graphics.preset}${if (workspace.settings.graphics.autoPreset) " (auto)" else ""}")
                menu.add(0, 10, 9, "Auto-Tune Graphics For This Device")
                menu.add(0, 11, 10, "Import Animations From Selected Model…")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> openProjectHub()
                        2 -> openAssetLibrary()
                        3 -> safImportAssetLauncher.launch(arrayOf("*/*"))
                        4 -> runMissingAssetsCheck()
                        5 -> SettingsDialogFragment().show(supportFragmentManager, "settings")
                        6 -> launchDemo(ProjectTemplate.ZOMBIE_SHOOTER_2D, "DeadZone2D")
                        7 -> launchDemo(ProjectTemplate.CAR_RACING_3D, "ApexDrift3D")
                        8 -> safImportGlbLauncher.launch(arrayOf("model/gltf-binary", "application/octet-stream", "model/gltf+json", "*/*"))
                        9 -> cycleGraphicsPreset()
                        10 -> autoTuneGraphicsForDevice()
                        11 -> importAnimationsFromSelectedModel()
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuScene).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                ObjectPreset.entries.forEachIndexed { idx, preset ->
                    menu.add(0, idx, idx, "Create ${preset.label}")
                }
                setOnMenuItemClickListener { item ->
                    workspace.createPresetObject(ObjectPreset.entries[item.itemId])
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuBuild).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Android Build & Export...")
                menu.add(0, 2, 1, "Show Build Logs")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> AndroidBuildDialogFragment().show(supportFragmentManager, "build")
                        2 -> switchBottomTab(BottomPanelTab.BUILD_LOGS)
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuTools).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Studio Asset Library (50+ Assets)...")
                menu.add(0, 2, 1, "New Java Script...")
                menu.add(0, 3, 2, "AI Game Assistant...")
                menu.add(0, 4, 3, "Open Animator Timeline")
                menu.add(0, 5, 4, "Open Performance Profiler")
                menu.add(0, 6, 5, "Toggle Physics / Bounds Debug")
                menu.add(0, 7, 6, "3D Model Editor...")
                menu.add(0, 8, 7, "3D / 2D Texture Painter...")
                menu.add(0, 9, 8, "2D Sprite Sheet Editor...")
                menu.add(0, 10, 9, "Lighting Workspace")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> openAssetLibrary()
                        2 -> promptNewScript()
                        3 -> AiAssistantDialogFragment().show(supportFragmentManager, "ai")
                        4 -> switchBottomTab(BottomPanelTab.TIMELINE)
                        5 -> switchBottomTab(BottomPanelTab.DEBUG)
                        6 -> {
                            workspace.settings.graphics.debugPhysicsOverlay = !workspace.settings.graphics.debugPhysicsOverlay
                            workspace.notifyStateChanged()
                        }
                        7 -> openModelEditor()
                        8 -> openTextureEditor()
                        9 -> openSpriteSheetEditor()
                        10 -> {
                            lightingTabSelected = true
                            showingProjectSettingsTab = false
                            workspace.setInspectorTab(InspectorTab.LIGHTING)
                            refreshRightTabs()
                            refreshInspectorUi()
                        }
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuHelp).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Touch & Gizmo Controls Guide")
                menu.add(0, 2, 1, "About SURA STUDIO v${EngineSettings.ENGINE_VERSION}")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> AlertDialog.Builder(this@EditorActivity)
                            .setTitle("SURA Touch & Gizmo Controls")
                            .setMessage(
                                "• Single tap: Select object\n" +
                                    "• Double tap: Focus camera on object\n" +
                                    "• Long press object: Context menu\n" +
                                    "• Move tool: Drag X/Y/Z arrows, XY plane square, or object directly\n" +
                                    "• Rotate tool: Drag the circular rotation ring (15° snap supported)\n" +
                                    "• Scale tool: Drag X/Y/Z square handles or center uniform scale\n" +
                                    "• Rect tool: Drag corner or edge handles to resize bounds cleanly\n" +
                                    "• Drag empty viewport: Pan (2D) or Orbit (3D)\n" +
                                    "• Two-finger pinch: Zoom viewport\n" +
                                    "• Tap top-right XYZ compass: Focus selected / double-tap resets view",
                            )
                            .setPositiveButton("OK", null)
                            .show()
                        2 -> SettingsDialogFragment().show(supportFragmentManager, "settings")
                    }
                    true
                }
                show()
            }
        }
    }

    // ---- MAIN TOOLBAR ----

    private fun setupToolbar() {
        findViewById<View>(R.id.btnSave).setOnClickListener { workspace.saveProject() }
        findViewById<View>(R.id.btnUndo).setOnClickListener { workspace.undo() }
        findViewById<View>(R.id.btnRedo).setOnClickListener { workspace.redo() }

        findViewById<View>(R.id.btnToolSelect).setOnClickListener { workspace.setTool(ToolMode.SELECT) }
        findViewById<View>(R.id.btnToolMove).setOnClickListener { workspace.setTool(ToolMode.MOVE) }
        findViewById<View>(R.id.btnToolRotate).setOnClickListener { workspace.setTool(ToolMode.ROTATE) }
        findViewById<View>(R.id.btnToolScale).setOnClickListener { workspace.setTool(ToolMode.SCALE) }
        findViewById<View>(R.id.btnToolRect).setOnClickListener { workspace.setTool(ToolMode.RECT) }
        findViewById<View>(R.id.btnToolTile).setOnClickListener {
            workspace.setTool(if (workspace.toolMode == ToolMode.TILE_PAINT) ToolMode.TILE_ERASE else ToolMode.TILE_PAINT)
        }
        findViewById<View>(R.id.btnSnapToggle).setOnClickListener {
            workspace.settings.layout.snapToGrid = !workspace.settings.layout.snapToGrid
            app.saveSettings()
            workspace.console.info(
                LogCategory.ENGINE,
                if (workspace.settings.layout.snapToGrid) {
                    "Grid & Angle Snapping ON (Step: ${workspace.settings.layout.snapStep}, Angle: ${workspace.settings.layout.angleSnapDegrees.toInt()}°)"
                } else {
                    "Grid & Angle Snapping OFF"
                },
            )
            refreshToolbarHighlights()
            findViewById<CheckBox>(R.id.chkSnapGrid).isChecked = workspace.settings.layout.snapToGrid
        }

        findViewById<View>(R.id.btnPlay).setOnClickListener { workspace.play() }
        findViewById<View>(R.id.btnPause).setOnClickListener { workspace.pause() }
        findViewById<View>(R.id.btnStop).setOnClickListener { workspace.stop() }
        findViewById<View>(R.id.btnRestart).setOnClickListener { workspace.restart() }

        findViewById<View>(R.id.btnDimSwitch).setOnClickListener { workspace.toggleDimensionMode() }
        findViewById<View>(R.id.btnAssetLibrary).setOnClickListener { openAssetLibrary() }
        findViewById<View>(R.id.btnAndroidTarget).setOnClickListener {
            AndroidBuildDialogFragment().show(supportFragmentManager, "build")
        }
        findViewById<View>(R.id.btnAiAssistant).setOnClickListener {
            AiAssistantDialogFragment().show(supportFragmentManager, "ai")
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            SettingsDialogFragment().show(supportFragmentManager, "settings")
        }

        findViewById<View>(R.id.btnToggleLeft).setOnClickListener { togglePanel(leftPanel, R.id.splitterLeft) }
        findViewById<View>(R.id.btnToggleBottom).setOnClickListener { togglePanel(bottomPanel, R.id.splitterBottom) }
        findViewById<View>(R.id.btnToggleRight).setOnClickListener { togglePanel(rightPanel, R.id.splitterRight) }
    }

    // ---- VIEWPORT SCENE / GAME HEADER ----

    private fun setupViewportHeader() {
        findViewById<View>(R.id.tabViewportScene).setOnClickListener {
            workspace.viewportTab = ViewportTab.SCENE
            refreshViewportTabs()
        }
        findViewById<View>(R.id.tabViewportGame).setOnClickListener {
            workspace.viewportTab = ViewportTab.GAME
            refreshViewportTabs()
        }
        findViewById<View>(R.id.btnFocusSelected).setOnClickListener {
            if (workspace.dimensionMode == DimensionMode.MODE_3D) {
                workspace.frameSelectionInViewport3D()
                refreshViewportChrome()
            } else {
                viewportFragment?.gdxApp?.focusOnSelected()
            }
        }
        findViewById<View>(R.id.btnResetCamera).setOnClickListener {
            resetViewportCamera()
        }

        // ---- v3.0 viewport sub-bar ----
        findViewById<View>(R.id.btnGizmoSpace).setOnClickListener {
            workspace.toggleTransformSpace()
            refreshViewportChrome()
        }
        findViewById<View>(R.id.btnShadingMode).setOnClickListener {
            workspace.cycleViewportShading()
            refreshViewportChrome()
        }
        findViewById<View>(R.id.btnCamPreset).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                CameraPreset3D.entries.forEachIndexed { idx, preset -> menu.add(0, idx, idx, preset.label) }
                setOnMenuItemClickListener { item ->
                    workspace.applyCameraPreset(CameraPreset3D.entries[item.itemId])
                    refreshViewportChrome()
                    true
                }
                show()
            }
        }
        findViewById<View>(R.id.btnMaximizeViewport).setOnClickListener {
            toggleViewportMaximized()
        }
        findViewById<View>(R.id.btnModelEditor).setOnClickListener { openModelEditor() }
        findViewById<View>(R.id.btnSpriteSheetEditor).setOnClickListener { openSpriteSheetEditor() }

        refreshViewportTabs()
        refreshViewportChrome()
    }

    private fun refreshViewportChrome() {
        val is3D = workspace.dimensionMode == DimensionMode.MODE_3D
        val subBar = findViewById<View>(R.id.viewportSubBar)
        subBar.visibility = View.VISIBLE
        findViewById<TextView>(R.id.btnGizmoSpace).apply {
            text = if (workspace.transformSpace == TransformSpace.LOCAL) "Local" else "World"
            isEnabled = is3D
            alpha = if (is3D) 1f else 0.45f
        }
        findViewById<TextView>(R.id.btnShadingMode).apply {
            text = workspace.viewportShading.shortLabel
            isEnabled = is3D
            alpha = if (is3D) 1f else 0.45f
        }
        findViewById<TextView>(R.id.btnCamPreset).apply {
            text = workspace.cameraPreset3D.shortLabel
            isEnabled = is3D
            alpha = if (is3D) 1f else 0.45f
        }
        findViewById<TextView>(R.id.btnMaximizeViewport).text = if (viewportMaximized) "Restore" else "Maximize"
    }

    private fun toggleViewportMaximized() {
        viewportMaximized = !viewportMaximized
        val vis = if (viewportMaximized) View.GONE else View.VISIBLE
        leftPanel.visibility = vis
        bottomPanel.visibility = vis
        rightPanel.visibility = vis
        findViewById<View>(R.id.splitterLeft).visibility = vis
        findViewById<View>(R.id.splitterBottom).visibility = vis
        findViewById<View>(R.id.splitterRight).visibility = vis
        findViewById<View>(R.id.btnToggleLeft).visibility = vis
        findViewById<View>(R.id.btnToggleBottom).visibility = vis
        findViewById<View>(R.id.btnToggleRight).visibility = vis
        workspace.setViewportMaximized3D(viewportMaximized)
        refreshViewportChrome()
    }

    private fun openModelEditor() {
        if (workspace.activeProject == null) {
            workspace.console.warn(LogCategory.ENGINE, "Open or create a project to use the 3D Model Editor.")
            return
        }
        ModelEditorDialogFragment.newInstance(workspace.primarySelectedObject?.id).apply {
            onModelSaved = { path ->
                viewportFragment?.gdxApp?.invalidateModelCache(path)
                workspace.assetDatabase?.refresh()
                TextureThumbnailCache.clear()
                refreshInspectorUi()
            }
        }.show(supportFragmentManager, "model_editor")
    }

    private fun openTextureEditor() {
        if (workspace.activeProject == null) {
            workspace.console.warn(LogCategory.ENGINE, "Open or create a project to use the Texture Painter.")
            return
        }
        TextureEditorDialogFragment.newInstance(workspace.primarySelectedObject?.id).apply {
            onTextureSaved = { path ->
                viewportFragment?.gdxApp?.invalidateTextureCache(path)
                TextureThumbnailCache.clear()
                refreshAssetsUi()
                refreshInspectorUi()
            }
        }.show(supportFragmentManager, "texture_editor")
    }

    private fun openSpriteSheetEditor() {
        if (workspace.activeProject == null) {
            workspace.console.warn(LogCategory.ENGINE, "Open or create a project to use the Sprite Sheet Editor.")
            return
        }
        SpriteSheetEditorDialogFragment.newInstance(workspace.primarySelectedObject?.id).apply {
            onApplied = {
                viewportFragment?.gdxApp?.invalidateTextureCache(null)
                refreshInspectorUi()
            }
        }.show(supportFragmentManager, "sprite_sheet_editor")
    }

    /** Flagship demo launchers (DeadZone 2D / Apex Drift 3D). */
    private fun launchDemo(template: ProjectTemplate, projectName: String) {
        AlertDialog.Builder(this)
            .setTitle("Create ${template.displayName}?")
            .setMessage("This creates a fully playable flagship demo project (${template.description}) and opens it in the editor.")
            .setPositiveButton("Create") { _, _ ->
                runCatching {
                    workspace.createNewProject(projectName, template)
                    workspace.assetDatabase?.refresh()
                    TextureThumbnailCache.clear()
                    viewportFragment?.gdxApp?.invalidateTextureCache(null)
                    refreshAllUi()
                    workspace.console.success(LogCategory.ENGINE, "Flagship demo '$projectName' ready — press PLAY!")
                }.onFailure {
                    workspace.console.error(LogCategory.ENGINE, "Demo creation failed: ${it.message}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun resetViewportCamera() {
        workspace.camera2D.centerX = 0f
        workspace.camera2D.centerY = 0f
        workspace.camera2D.zoom = 1f
        workspace.camera3D.target = Vec3.ZERO
        workspace.camera3D.yawDegrees = 45f
        workspace.camera3D.pitchDegrees = 28f
        workspace.camera3D.distance = 12f
        workspace.applyCameraPreset(CameraPreset3D.FREE)
        refreshViewportChrome()
    }

    private fun refreshViewportTabs() {
        val isScene = workspace.viewportTab == ViewportTab.SCENE
        val sceneTab = findViewById<TextView>(R.id.tabViewportScene)
        val gameTab = findViewById<TextView>(R.id.tabViewportGame)
        sceneTab.setBackgroundResource(if (isScene) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
        sceneTab.setTextColor(if (isScene) Color.WHITE else Color.parseColor("#99A6BA"))
        gameTab.setBackgroundResource(if (!isScene) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
        gameTab.setTextColor(if (!isScene) Color.WHITE else Color.parseColor("#99A6BA"))
    }

    // ---- LEFT PANEL: STACKED HIERARCHY + VISUAL THUMBNAIL ASSETS ----

    private fun setupLeftPanel() {
        findViewById<View>(R.id.tabHierarchy).setOnClickListener {
            leftSplitMode = false
            switchLeftTab(LeftPanelTab.HIERARCHY)
        }
        findViewById<View>(R.id.tabAssets).setOnClickListener {
            leftSplitMode = false
            switchLeftTab(LeftPanelTab.ASSETS)
        }
        findViewById<View>(R.id.btnLeftSplit).setOnClickListener {
            leftSplitMode = !leftSplitMode
            applyLeftPaneLayout()
        }

        findViewById<View>(R.id.btnLeftPrimaryAction).setOnClickListener { v ->
            if (leftSplitMode || workspace.leftTab == LeftPanelTab.HIERARCHY) {
                PopupMenu(this, v).apply {
                    ObjectPreset.entries.forEachIndexed { idx, p -> menu.add(0, idx, idx, p.label) }
                    setOnMenuItemClickListener { item ->
                        workspace.createPresetObject(ObjectPreset.entries[item.itemId])
                        true
                    }
                    show()
                }
            } else {
                PopupMenu(this, v).apply {
                    menu.add(0, 1, 0, "Studio Asset Library (50+ Assets)...")
                    menu.add(0, 2, 1, "Import File via SAF...")
                    menu.add(0, 3, 2, "New Java Script...")
                    menu.add(0, 4, 3, "New Folder...")
                    menu.add(0, 5, 4, "Validate Missing Assets")
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            1 -> openAssetLibrary()
                            2 -> safImportAssetLauncher.launch(arrayOf("*/*"))
                            3 -> promptNewScript()
                            4 -> promptNewFolder()
                            5 -> runMissingAssetsCheck()
                        }
                        true
                    }
                    show()
                }
            }
        }

        // Hierarchy RecyclerView
        hierarchyAdapter = HierarchyAdapter(
            resolveObject = { id -> workspace.activeScene.getObject(id) },
            onSelect = { row -> workspace.selectSingle(row.id) },
            onToggleExpand = { row -> workspace.hierarchyModel.toggleExpanded(row.id); refreshHierarchyUi() },
            onToggleActive = { row -> workspace.toggleObjectActive(row.id) },
            onLongPress = { anchor, row -> showObjectContextMenu(anchor, row.id, row.name) },
        )
        findViewById<RecyclerView>(R.id.recyclerHierarchy).apply {
            layoutManager = LinearLayoutManager(this@EditorActivity)
            adapter = hierarchyAdapter
        }
        findViewById<EditText>(R.id.edtHierarchySearch).addTextChangedListener(simpleWatcher {
            workspace.hierarchyModel.searchQuery = it
            refreshHierarchyUi()
        })

        // Asset Browser RecyclerView (with Real Decoded PNG Thumbnails!)
        assetAdapter = AssetAdapter(
            projectRootProvider = { workspace.activeProject?.rootDir },
            onOpenAsset = { asset -> handleOpenAsset(asset) },
            onContextMenu = { anchor, asset -> showAssetContextMenu(anchor, asset) },
        )
        findViewById<RecyclerView>(R.id.recyclerAssets).apply {
            layoutManager = LinearLayoutManager(this@EditorActivity)
            adapter = assetAdapter
        }
        findViewById<EditText>(R.id.edtAssetSearch).addTextChangedListener(simpleWatcher {
            assetSearchQuery = it
            refreshAssetsUi()
        })
        findViewById<View>(R.id.btnImportAsset).setOnClickListener {
            safImportAssetLauncher.launch(arrayOf("*/*"))
        }
        findViewById<View>(R.id.btnOpenLibraryFromDock).setOnClickListener {
            openAssetLibrary()
        }

        populateAssetCategoryChips()
        // Default to Split View (Hierarchy top + Assets bottom, matching the reference screenshot!)
        leftSplitMode = true
        applyLeftPaneLayout()
    }

    private fun applyLeftPaneLayout() {
        val btnSplit = findViewById<TextView>(R.id.btnLeftSplit)
        if (leftSplitMode) {
            paneHierarchy.visibility = View.VISIBLE
            paneAssets.visibility = View.VISIBLE
            leftSplitDivider.visibility = View.VISIBLE
            findViewById<View>(R.id.tabHierarchy).setBackgroundResource(R.drawable.bg_tab_active)
            findViewById<View>(R.id.tabAssets).setBackgroundResource(R.drawable.bg_tab_active)
            btnSplit.setBackgroundResource(R.drawable.bg_toolbar_btn_active)
            btnSplit.setTextColor(Color.WHITE)
        } else {
            leftSplitDivider.visibility = View.GONE
            btnSplit.setBackgroundResource(R.drawable.bg_toolbar_btn)
            btnSplit.setTextColor(Color.parseColor("#99A6BA"))
            switchLeftTab(workspace.leftTab)
        }
    }

    private fun populateAssetCategoryChips() {
        val chipRow = findViewById<LinearLayout>(R.id.assetCategoryChipRow)
        chipRow.removeAllViews()
        val d = resources.displayMetrics.density
        val categories: List<Pair<String, AssetCategory?>> = listOf("All" to null) +
            listOf(
                AssetCategory.TEXTURES,
                AssetCategory.AUDIO,
                AssetCategory.MODELS,
                AssetCategory.SCRIPTS,
                AssetCategory.SCENES,
                AssetCategory.PREFABS,
            ).map { it.displayName to it }

        for ((label, cat) in categories) {
            val chip = TextView(this).apply {
                text = label
                textSize = 9.5f
                setTextColor(if (selectedAssetCategory == cat) Color.WHITE else Color.parseColor("#CBD5E1"))
                setBackgroundResource(if (selectedAssetCategory == cat) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn)
                setPadding((6 * d).toInt(), (1 * d).toInt(), (6 * d).toInt(), (1 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (20 * d).toInt()).apply {
                    marginEnd = (3 * d).toInt()
                }
                setOnClickListener {
                    selectedAssetCategory = cat
                    populateAssetCategoryChips()
                    refreshAssetsUi()
                }
            }
            chipRow.addView(chip)
        }
    }

    // ---- RIGHT PANEL: INSPECTOR | PROJECT SETTINGS ----

    private fun setupRightPanel() {
        findViewById<View>(R.id.tabInspector).setOnClickListener {
            showingProjectSettingsTab = false
            lightingTabSelected = false
            workspace.setInspectorTab(InspectorTab.INSPECTOR)
            refreshRightTabs()
            refreshInspectorUi()
        }
        findViewById<View>(R.id.tabProjectSettings).setOnClickListener {
            showingProjectSettingsTab = true
            lightingTabSelected = false
            workspace.setInspectorTab(InspectorTab.SETTINGS)
            refreshRightTabs()
            refreshInspectorUi()
        }
        findViewById<View>(R.id.tabLighting).setOnClickListener {
            showingProjectSettingsTab = false
            lightingTabSelected = true
            workspace.setInspectorTab(InspectorTab.LIGHTING)
            refreshRightTabs()
            refreshInspectorUi()
        }
        findViewById<View>(R.id.btnAddComponent).setOnClickListener {
            promptAddComponent()
        }
        refreshRightTabs()
    }

    private fun refreshRightTabs() {
        val tabInsp = findViewById<TextView>(R.id.tabInspector)
        val tabProj = findViewById<TextView>(R.id.tabProjectSettings)
        val tabLight = findViewById<TextView>(R.id.tabLighting)
        fun style(tab: TextView, active: Boolean) {
            tab.setBackgroundResource(if (active) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
            tab.setTextColor(if (active) Color.WHITE else Color.parseColor("#99A6BA"))
        }
        style(tabInsp, !showingProjectSettingsTab && !lightingTabSelected)
        style(tabProj, showingProjectSettingsTab && !lightingTabSelected)
        style(tabLight, lightingTabSelected)
    }

    private fun promptAddComponent() {
        val selected = workspace.primarySelectedObject ?: return
        val addable = ComponentRegistry.DEFAULT.listAddable()
        AlertDialog.Builder(this)
            .setTitle("Add Component to ${selected.name}")
            .setItems(addable.map { "${it.displayName}  (${it.category.name})" }.toTypedArray()) { _, which ->
                val desc = addable[which]
                val comp = desc.factory()
                if (selected.addComponent(comp)) {
                    workspace.markDirty("Added ${comp.typeId}")
                    workspace.notifyStateChanged()
                }
            }
            .show()
    }

    // ---- BOTTOM PANEL: CONSOLE / ANIMATOR / PROFILER / BUILD LOGS / FILES ----

    private fun setupBottomPanel() {
        findViewById<View>(R.id.tabConsole).setOnClickListener { switchBottomTab(BottomPanelTab.CONSOLE) }
        findViewById<View>(R.id.tabProjectFiles).setOnClickListener { switchBottomTab(BottomPanelTab.PROJECT_FILES) }
        findViewById<View>(R.id.tabTimeline).setOnClickListener { switchBottomTab(BottomPanelTab.TIMELINE) }
        findViewById<View>(R.id.tabDebug).setOnClickListener { switchBottomTab(BottomPanelTab.DEBUG) }
        findViewById<View>(R.id.tabBuildLogs).setOnClickListener { switchBottomTab(BottomPanelTab.BUILD_LOGS) }

        findViewById<View>(R.id.btnClearConsole).setOnClickListener {
            if (workspace.bottomTab == BottomPanelTab.BUILD_LOGS) workspace.console.clear(LogCategory.BUILD)
            else workspace.console.clear()
            refreshConsoleUi()
        }

        consoleAdapter = ConsoleAdapter()
        findViewById<RecyclerView>(R.id.recyclerConsole).apply {
            layoutManager = LinearLayoutManager(this@EditorActivity)
            adapter = consoleAdapter
        }

        buildLogsAdapter = ConsoleAdapter()
        findViewById<RecyclerView>(R.id.recyclerBuildLogs).apply {
            layoutManager = LinearLayoutManager(this@EditorActivity)
            adapter = buildLogsAdapter
        }

        filesAdapter = AssetAdapter(
            projectRootProvider = { workspace.activeProject?.rootDir },
            onOpenAsset = { handleOpenAsset(it) },
            onContextMenu = { anchor, asset -> showAssetContextMenu(anchor, asset) },
        )
        findViewById<RecyclerView>(R.id.recyclerProjectFiles).apply {
            layoutManager = LinearLayoutManager(this@EditorActivity)
            adapter = filesAdapter
        }

        // Timeline Controls
        timelineView.clip = workspace.timeline.activeClip
        timelineView.onSeek = { t ->
            workspace.timeline.seekTo(t, workspace.primarySelectedObject)
            refreshTimelineStatus()
        }
        findViewById<View>(R.id.btnTimelinePlay).setOnClickListener {
            workspace.timeline.togglePlay()
            findViewById<TextView>(R.id.btnTimelinePlay).text = if (workspace.timeline.isPlaying) "❚❚" else "▶"
        }
        findViewById<View>(R.id.btnTimelineAddKey).setOnClickListener {
            val target = workspace.primarySelectedObject ?: return@setOnClickListener
            workspace.timeline.recordKeyframeFromObject(target)
            timelineView.clip = workspace.timeline.activeClip
            timelineView.invalidate()
        }
        findViewById<View>(R.id.btnTimelineDelKey).setOnClickListener {
            workspace.timeline.deleteKeyframeAtPlayhead()
            timelineView.invalidate()
        }
        btnTimelineDuration = findViewById(R.id.btnTimelineDuration)
        val btnTrack = findViewById<TextView>(R.id.btnTimelineTrack)
        btnTrack.setOnClickListener {
            val props = TrackTargetProperty.entries
            AlertDialog.Builder(this)
                .setTitle("Select Animation Track")
                .setItems(props.map { it.name }.toTypedArray()) { _, which ->
                    workspace.timeline.selectedProperty = props[which]
                    btnTrack.text = "Track: ${props[which].name}"
                }
                .show()
        }
        findViewById<View>(R.id.btnTimelineNew).setOnClickListener {
            val input = EditText(this).apply {
                setText("NewAnimation")
                setTextColor(android.graphics.Color.parseColor("#D6D6D6"))
                setBackgroundResource(R.drawable.bg_input)
                setPadding(12, 8, 12, 8)
            }
            AlertDialog.Builder(this)
                .setTitle("New 3D Animation Clip")
                .setView(input)
                .setPositiveButton("Create") { _, _ ->
                    val name = input.text.toString().ifBlank { "NewAnimation" }
                    workspace.timeline.newClip(name, 2f)
                    timelineView.clip = workspace.timeline.activeClip
                    timelineView.invalidate()
                    btnTimelineDuration.text = "2.0s"
                    refreshTimelineStatus()
                    workspace.console.info(LogCategory.ANIMATION, "Created animation clip '$name' (2.00s @ 30fps).")
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        findViewById<View>(R.id.btnTimelineKey3D).setOnClickListener {
            val target = workspace.primarySelectedObject ?: run {
                workspace.console.warn(LogCategory.ANIMATION, "Select a 3D object before keying a transform.")
                return@setOnClickListener
            }
            AnimationAuthoring.captureTransform(
                clip = workspace.timeline.activeClip,
                timeSeconds = workspace.timeline.currentTimeSeconds,
                gameObject = target,
            )
            timelineView.clip = workspace.timeline.activeClip
            timelineView.invalidate()
            refreshTimelineStatus()
        }
        btnTimelineDuration.setOnClickListener {
            val options = listOf(1f, 2f, 3f, 5f, 10f)
            val current = workspace.timeline.activeClip.durationSeconds
            val next = options.firstOrNull { it > current } ?: options.first()
            workspace.timeline.activeClip.durationSeconds = next
            workspace.timeline.seekTo(workspace.timeline.currentTimeSeconds, workspace.primarySelectedObject)
            btnTimelineDuration.text = String.format("%.1fs", next)
            refreshTimelineStatus()
            timelineView.clip = workspace.timeline.activeClip
            timelineView.invalidate()
        }
        findViewById<View>(R.id.btnTimelineSave).setOnClickListener {
            val proj = workspace.activeProject ?: return@setOnClickListener
            val target = workspace.primarySelectedObject
            if (target != null) {
                workspace.timeline.attachClipToObject(proj, target)
                workspace.console.success(LogCategory.ANIMATION, "Saved & attached clip '${workspace.timeline.activeClip.name}' to '${target.name}'.")
            } else {
                val path = workspace.timeline.saveClip(proj)
                workspace.console.success(LogCategory.ANIMATION, "Saved animation clip: $path")
            }
            workspace.assetDatabase?.refresh()
            refreshAssetsUi()
        }

        // Profiler / Debug Checkboxes
        findViewById<CheckBox>(R.id.chkPhysicsDebug).apply {
            isChecked = workspace.settings.graphics.debugPhysicsOverlay
            setOnCheckedChangeListener { _, checked -> workspace.settings.graphics.debugPhysicsOverlay = checked }
        }
        findViewById<CheckBox>(R.id.chkShowGrid).apply {
            isChecked = workspace.settings.layout.showGrid
            setOnCheckedChangeListener { _, checked -> workspace.settings.layout.showGrid = checked }
        }
        findViewById<CheckBox>(R.id.chkSnapGrid).apply {
            isChecked = workspace.settings.layout.snapToGrid
            setOnCheckedChangeListener { _, checked ->
                workspace.settings.layout.snapToGrid = checked
                refreshToolbarHighlights()
            }
        }

        switchBottomTab(BottomPanelTab.CONSOLE)
    }

    // ---- RESIZABLE PANEL SPLITTERS ----

    private fun setupPanelSplitters() {
        val density = resources.displayMetrics.density
        val minW = (140 * density).toInt()
        val maxW = (380 * density).toInt()
        val minH = (84 * density).toInt()
        val maxH = (320 * density).toInt()

        var startX = 0f
        var startSize = 0
        findViewById<View>(R.id.splitterLeft).setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { startX = ev.rawX; startSize = leftPanel.width; true }
                MotionEvent.ACTION_MOVE -> {
                    val lp = leftPanel.layoutParams
                    lp.width = (startSize + (ev.rawX - startX)).toInt().coerceIn(minW, maxW)
                    leftPanel.layoutParams = lp
                    true
                }
                else -> false
            }
        }

        var startRX = 0f
        var startRSize = 0
        findViewById<View>(R.id.splitterRight).setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { startRX = ev.rawX; startRSize = rightPanel.width; true }
                MotionEvent.ACTION_MOVE -> {
                    val lp = rightPanel.layoutParams
                    lp.width = (startRSize - (ev.rawX - startRX)).toInt().coerceIn(minW, maxW)
                    rightPanel.layoutParams = lp
                    true
                }
                else -> false
            }
        }

        var startY = 0f
        var startH = 0
        findViewById<View>(R.id.splitterBottom).setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = bottomPanel.height; true }
                MotionEvent.ACTION_MOVE -> {
                    val lp = bottomPanel.layoutParams
                    lp.height = (startH - (ev.rawY - startY)).toInt().coerceIn(minH, maxH)
                    bottomPanel.layoutParams = lp
                    true
                }
                else -> false
            }
        }
    }

    // ---- UI REFRESH ----

    private fun refreshAllUi() {
        refreshViewportChrome()
        val projName = workspace.activeProject?.config?.name ?: "No Project"
        val dirtyMark = if (workspace.isDirty) " *" else ""
        txtProjectSceneTitle.text = "$projName / ${workspace.activeScene.name}$dirtyMark"

        val modeLabel = when (workspace.engineMode) {
            EngineMode.PLAY -> "Playing"
            EngineMode.PAUSED -> "Paused"
            EngineMode.EDIT -> if (workspace.isDirty) "Modified" else "Ready"
        }
        val selName = workspace.primarySelectedObject?.name?.let { " · Selected: $it" } ?: ""
        txtStatusLeft.text = "$modeLabel · ${workspace.activeScene.objects.size} Objects$selName"
        txtStatusRight.text = "SURA STUDIO v${EngineSettings.ENGINE_VERSION} · Build for Android"

        refreshToolbarHighlights()
        refreshViewportTabs()
        refreshHierarchyUi()
        refreshAssetsUi()
        refreshInspectorUi()
        refreshConsoleUi()
    }

    private fun refreshToolbarHighlights() {
        fun styleTool(id: Int, active: Boolean) {
            val view = findViewById<TextView>(id)
            view.setBackgroundResource(
                if (active) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn,
            )
            if (id != R.id.btnPlay && id != R.id.btnAndroidTarget && id != R.id.btnAssetLibrary) {
                view.setTextColor(if (active) Color.WHITE else Color.parseColor("#E6ECF5"))
            }
        }
        styleTool(R.id.btnToolSelect, workspace.toolMode == ToolMode.SELECT)
        styleTool(R.id.btnToolMove, workspace.toolMode == ToolMode.MOVE)
        styleTool(R.id.btnToolRotate, workspace.toolMode == ToolMode.ROTATE)
        styleTool(R.id.btnToolScale, workspace.toolMode == ToolMode.SCALE)
        styleTool(R.id.btnToolRect, workspace.toolMode == ToolMode.RECT)
        styleTool(R.id.btnToolTile, workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE)
        styleTool(R.id.btnSnapToggle, workspace.settings.layout.snapToGrid)
        styleTool(R.id.btnPlay, workspace.engineMode == EngineMode.PLAY)
        styleTool(R.id.btnPause, workspace.engineMode == EngineMode.PAUSED)

        findViewById<TextView>(R.id.btnDimSwitch).text =
            if (workspace.dimensionMode == DimensionMode.MODE_2D) "Mode: 2D" else "Mode: 3D"
    }

    private fun refreshHierarchyUi() {
        val rows = workspace.hierarchyModel.buildVisibleRows(workspace.activeScene, workspace.selectedIds)
        hierarchyAdapter.submit(rows)
    }

    private fun refreshAssetsUi() {
        val db = workspace.assetDatabase ?: return
        val filtered = db.search(assetSearchQuery, selectedAssetCategory)
        assetAdapter.submit(filtered)
        filesAdapter.submit(db.listAll())
    }

    private fun refreshInspectorUi() {
        if (lightingTabSelected) {
            LightingPanelBuilder.populate(
                context = this,
                container = inspectorContainer,
                workspace = workspace,
                onRequestColorPick = { currentColor, onPicked ->
                    ColorPickerDialogFragment.newInstance(currentColor).apply {
                        onColorSelected = onPicked
                    }.show(supportFragmentManager, "color_picker")
                },
                onMutated = {
                    refreshToolbarHighlights()
                    refreshViewportChrome()
                },
            )
        } else if (showingProjectSettingsTab) {
            InspectorPanelBuilder.populateProjectSettings(
                context = this,
                container = inspectorContainer,
                workspace = workspace,
                onSaveSettings = { app.saveSettings() },
                onRequestColorPick = { cur, onPicked ->
                    ColorPickerDialogFragment.newInstance(cur).apply {
                        onColorSelected = onPicked
                    }.show(supportFragmentManager, "color_picker")
                },
                onMutated = { refreshToolbarHighlights() },
            )
        } else {
            InspectorPanelBuilder.populate(
                context = this,
                container = inspectorContainer,
                workspace = workspace,
                selected = workspace.primarySelectedObject,
                onOpenScript = { path -> ScriptEditorDialogFragment.newInstance(path).show(supportFragmentManager, "script") },
                onRequestAddComponent = { promptAddComponent() },
                onRequestTexturePick = { currentPath, onPicked ->
                    TexturePickerDialogFragment.newInstance(currentPath).apply {
                        onTextureSelected = { picked ->
                            viewportFragment?.gdxApp?.invalidateTextureCache(picked)
                            onPicked(picked)
                        }
                        onRequestImportImage = {
                            safImportAssetLauncher.launch(arrayOf("image/*"))
                        }
                    }.show(supportFragmentManager, "texture_picker")
                },
                onRequestColorPick = { currentColor, onPicked ->
                    ColorPickerDialogFragment.newInstance(currentColor).apply {
                        onColorSelected = onPicked
                    }.show(supportFragmentManager, "color_picker")
                },
                onMutated = { refreshHierarchyUi() },
            )
        }
    }

    private fun refreshConsoleUi() {
        consoleAdapter.submit(workspace.console.snapshot())
        buildLogsAdapter.submit(workspace.console.snapshot(category = LogCategory.BUILD))
    }

    private fun updateDebugStats(stats: DebugStats) {
        val dim = if (workspace.dimensionMode == DimensionMode.MODE_2D) "2D" else "3D"
        val viewLabel = if (workspace.viewportTab == ViewportTab.GAME) "GAME" else workspace.toolMode.name
        txtViewportFps.text = "${stats.fps} FPS · $dim · $viewLabel"

        txtDebugTelemetry.text = String.format(
            "FPS: %d | %.1f ms | Objs: %d | Draws: %d | Culled: %d | Tris: %d\nTex: %d (%d KB) | Box2D: %d | Heap: %.1f MB",
            stats.fps,
            stats.frameTimeMs,
            stats.entityCount,
            stats.drawCalls,
            stats.culledObjects,
            stats.triangleCount,
            stats.loadedTextures,
            stats.textureMemoryKb,
            stats.physicsBodies2D,
            stats.usedMemoryMb,
        )
        profilerGraph.pushSample(stats.fps)

        if (workspace.timeline.isPlaying) {
            refreshTimelineStatus()
        }
    }

    // ---- TAB SWITCHERS & CONTEXT MENUS ----

    private fun switchLeftTab(tab: LeftPanelTab) {
        workspace.leftTab = tab
        if (!leftSplitMode) {
            paneHierarchy.visibility = if (tab == LeftPanelTab.HIERARCHY) View.VISIBLE else View.GONE
            paneAssets.visibility = if (tab == LeftPanelTab.ASSETS) View.VISIBLE else View.GONE
            findViewById<View>(R.id.tabHierarchy).setBackgroundResource(
                if (tab == LeftPanelTab.HIERARCHY) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive,
            )
            findViewById<View>(R.id.tabAssets).setBackgroundResource(
                if (tab == LeftPanelTab.ASSETS) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive,
            )
        }
    }

    private fun switchBottomTab(tab: BottomPanelTab) {
        workspace.bottomTab = tab
        findViewById<View>(R.id.recyclerConsole).visibility = if (tab == BottomPanelTab.CONSOLE) View.VISIBLE else View.GONE
        findViewById<View>(R.id.recyclerProjectFiles).visibility = if (tab == BottomPanelTab.PROJECT_FILES) View.VISIBLE else View.GONE
        findViewById<View>(R.id.paneTimeline).visibility = if (tab == BottomPanelTab.TIMELINE) View.VISIBLE else View.GONE
        findViewById<View>(R.id.paneDebug).visibility = if (tab == BottomPanelTab.DEBUG) View.VISIBLE else View.GONE
        findViewById<View>(R.id.recyclerBuildLogs).visibility = if (tab == BottomPanelTab.BUILD_LOGS) View.VISIBLE else View.GONE

        val tabMap = mapOf(
            BottomPanelTab.CONSOLE to R.id.tabConsole,
            BottomPanelTab.PROJECT_FILES to R.id.tabProjectFiles,
            BottomPanelTab.TIMELINE to R.id.tabTimeline,
            BottomPanelTab.DEBUG to R.id.tabDebug,
            BottomPanelTab.BUILD_LOGS to R.id.tabBuildLogs,
        )
        for ((t, id) in tabMap) {
            val tv = findViewById<TextView>(id)
            tv.setBackgroundResource(if (t == tab) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
            tv.setTextColor(if (t == tab) Color.WHITE else Color.parseColor("#99A6BA"))
        }
    }

    /** Cycles LOW → MEDIUM → HIGH → ULTRA → CUSTOM and applies only knobs the renderer honours. */
    private fun cycleGraphicsPreset() {
        val presets = listOf(GraphicsPreset.LOW, GraphicsPreset.MEDIUM, GraphicsPreset.HIGH, GraphicsPreset.ULTRA)
        val current = runCatching { GraphicsPreset.valueOf(workspace.settings.graphics.preset) }.getOrDefault(GraphicsPreset.HIGH)
        val next = presets[(presets.indexOf(current).coerceAtLeast(0) + 1) % presets.size]
        workspace.settings.graphics.applyPreset(next)
        workspace.settings.graphics.autoPreset = false // an explicit choice wins over device tuning
        app.saveSettings()
        workspace.console.info(
            LogCategory.ENGINE,
            "Graphics preset → ${next.displayName}: MSAA ${workspace.settings.graphics.msaaSamples}x, " +
                "draw ${workspace.settings.graphics.drawDistance.toInt()}m, shadows ${workspace.settings.graphics.shadowDistance.toInt()}m @ ${workspace.settings.graphics.shadowResolution}px, " +
                "textures ≤ ${workspace.settings.graphics.maxTextureSize}px. MSAA changes apply on next launch.",
        )
        refreshToolbarHighlights()
    }

    /** Re-runs device detection and applies the tier the hardware can actually sustain. */
    private fun autoTuneGraphicsForDevice() {
        val (profile, preset) = DeviceTuner.applyNow(this, workspace.settings)
        app.saveSettings()
        workspace.console.info(
            LogCategory.ENGINE,
            "Auto-tuned for ${profile.summary()} → ${preset.displayName}: MSAA ${workspace.settings.graphics.msaaSamples}x, " +
                "shadows ${workspace.settings.graphics.shadowResolution}px, render scale ${workspace.settings.graphics.renderScale}. " +
                "Preset cycling now overrides auto-tuning.",
        )
        refreshToolbarHighlights()
    }

    /** Refreshes the Animator header readout: playhead, clip length and total keyframes. */
    private fun refreshTimelineStatus() {
        val timeline = workspace.timeline
        val clip = timeline.activeClip
        txtTimelineStatus.text = String.format(
            "%s · %.2fs / %.2fs · %d keys",
            clip.name,
            timeline.currentTimeSeconds,
            clip.durationSeconds,
            AnimationAuthoring.keyframeCount(clip),
        )
        timelineView.playheadSeconds = timeline.currentTimeSeconds
        timelineView.invalidate()
    }

    private fun togglePanel(panel: View, splitterId: Int) {
        val visible = panel.visibility == View.VISIBLE
        panel.visibility = if (visible) View.GONE else View.VISIBLE
        findViewById<View>(splitterId).visibility = panel.visibility
    }

    private fun openAssetLibrary() {
        AssetLibraryDialogFragment().apply {
            onAssetsChanged = {
                TextureThumbnailCache.clear()
                refreshAllUi()
            }
        }.show(supportFragmentManager, "asset_library")
    }

    private fun showObjectContextMenu(anchor: View, objectId: String, currentName: String) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Rename...")
            menu.add(0, 2, 1, "Duplicate")
            menu.add(0, 3, 2, "Create Child Object")
            menu.add(0, 4, 3, "Move Up")
            menu.add(0, 5, 4, "Move Down")
            menu.add(0, 6, 5, "Unparent (Move to Root)")
            menu.add(0, 7, 6, "Save as Prefab")
            menu.add(0, 8, 7, "Delete")
            setOnMenuItemClickListener { item ->
                workspace.selectSingle(objectId)
                when (item.itemId) {
                    1 -> promptRenameObject(objectId, currentName)
                    2 -> workspace.duplicateSelectedObject()
                    3 -> workspace.createPresetObject(ObjectPreset.EMPTY, parentId = objectId)
                    4 -> workspace.reorderObject(objectId, -1)
                    5 -> workspace.reorderObject(objectId, +1)
                    6 -> workspace.reparentObject(objectId, null)
                    7 -> workspace.saveSelectedAsPrefab()
                    8 -> workspace.deleteSelectedObjects()
                }
                true
            }
            show()
        }
    }

    private fun handleOpenAsset(asset: AssetMetadata) {
        val project = workspace.activeProject ?: return
        when (asset.category) {
            AssetCategory.SCRIPTS -> {
                ScriptEditorDialogFragment.newInstance(asset.relativePath).show(supportFragmentManager, "script")
            }
            AssetCategory.SCENES -> {
                workspace.loadScene(asset.relativePath)
            }
            AssetCategory.ANIMATIONS -> {
                workspace.timeline.loadClip(project, asset.relativePath)
                timelineView.clip = workspace.timeline.activeClip
                switchBottomTab(BottomPanelTab.TIMELINE)
            }
            else -> {
                workspace.instantiateAssetAt(
                    asset.relativePath,
                    Vec3(workspace.camera2D.centerX, workspace.camera2D.centerY, 0f),
                )
            }
        }
    }

    private fun showAssetContextMenu(anchor: View, asset: AssetMetadata) {
        val isTexture = asset.category == AssetCategory.TEXTURES || asset.category == AssetCategory.SPRITES
        val isGlb = asset.relativePath.endsWith(".glb", true) || asset.relativePath.endsWith(".gltf", true)
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Open / Spawn into Scene")
            menu.add(0, 2, 1, "Rename...")
            menu.add(0, 3, 2, "Metadata Info")
            menu.add(0, 4, 3, "Delete")
            if (isTexture) menu.add(0, 5, 4, "Import Settings…")
            if (isGlb) menu.add(0, 6, 5, "Edit Model Materials…")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> handleOpenAsset(asset)
                    2 -> {
                        val edt = EditText(this@EditorActivity).apply { setText(asset.name) }
                        AlertDialog.Builder(this@EditorActivity)
                            .setTitle("Rename Asset")
                            .setView(edt)
                            .setPositiveButton("Rename") { _, _ ->
                                runCatching {
                                    workspace.assetDatabase?.renameAsset(asset.relativePath, edt.text.toString())
                                    TextureThumbnailCache.clear()
                                    refreshAssetsUi()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    3 -> {
                        val dims = TextureThumbnailCache.getDimensionsLabel(workspace.activeProject?.rootDir, asset.relativePath)
                        val dimLine = if (dims.isNotBlank()) "\nDimensions: $dims px" else ""
                        AlertDialog.Builder(this@EditorActivity)
                            .setTitle(asset.name)
                            .setMessage(
                                "Path: ${asset.relativePath}\nCategory: ${asset.category.displayName}\nSize: ${asset.sizeBytes} bytes$dimLine\nExtension: .${asset.extension}",
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    6 -> {
                        GlbMaterialEditorDialogFragment().apply {
                            modelRelativePath = asset.relativePath
                            projectRoot = workspace.activeProject?.rootDir
                            onLiveChanged = { path -> viewportFragment?.gdxApp?.reloadGlbModel(path) }
                            onClosed = {
                                workspace.assetDatabase?.refresh()
                                refreshAssetsUi()
                            }
                        }.show(supportFragmentManager, "glb_materials")
                    }
                    5 -> {
                        TextureImportDialogFragment().apply {
                            assetRelativePath = asset.relativePath
                            projectRoot = workspace.activeProject?.rootDir
                            onApplied = { path, settings ->
                                viewportFragment?.gdxApp?.reloadTextureImportSettings()
                                TextureThumbnailCache.clear()
                                refreshAssetsUi()
                                workspace.console.success(
                                    LogCategory.ASSETS,
                                    "Import settings for '$path' → ${settings.summary()}",
                                )
                            }
                        }.show(supportFragmentManager, "texture_import")
                    }
                    4 -> {
                        AlertDialog.Builder(this@EditorActivity)
                            .setTitle("Delete '${asset.name}'?")
                            .setPositiveButton("Delete") { _, _ ->
                                workspace.assetDatabase?.deleteAsset(asset.relativePath)
                                TextureThumbnailCache.clear()
                                viewportFragment?.gdxApp?.invalidateTextureCache(asset.relativePath)
                                refreshAssetsUi()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
                true
            }
            show()
        }
    }

    // ---- PROMPTS & HELPERS ----

    private fun openProjectHub() {
        ProjectHubDialogFragment().apply {
            onRequestBackupZip = {
                safBackupZipLauncher.launch("${workspace.activeProject?.config?.name ?: "SuraProject"}.zip")
            }
            onRequestRestoreZip = {
                safRestoreZipLauncher.launch(arrayOf("application/zip", "*/*"))
            }
        }.show(supportFragmentManager, "projects")
    }

    private fun promptRenameObject(id: String, currentName: String) {
        val edt = EditText(this).apply { setText(currentName) }
        AlertDialog.Builder(this)
            .setTitle("Rename GameObject")
            .setView(edt)
            .setPositiveButton("Rename") { _, _ ->
                workspace.renameObject(id, edt.text.toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptSaveProjectAs() {
        val proj = workspace.activeProject ?: return
        val edt = EditText(this).apply { setText("${proj.config.name}_Copy") }
        AlertDialog.Builder(this)
            .setTitle("Save Project As")
            .setView(edt)
            .setPositiveButton("Save") { _, _ ->
                val name = edt.text.toString().trim()
                if (name.isNotEmpty()) {
                    val (saved, _) = app.projectManager.saveProjectAs(proj, workspace.editorScene, name)
                    workspace.openProject(saved.rootDir)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptNewScene() {
        val edt = EditText(this).apply { setText("Level2") }
        AlertDialog.Builder(this)
            .setTitle("New Scene Name")
            .setView(edt)
            .setPositiveButton("Create") { _, _ ->
                workspace.createNewScene(edt.text.toString(), workspace.dimensionMode)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptNewScript() {
        val project = workspace.activeProject ?: return
        val edt = EditText(this).apply { setText("MyController") }
        AlertDialog.Builder(this)
            .setTitle("New Java Script Class Name")
            .setView(edt)
            .setPositiveButton("Create") { _, _ ->
                val cls = edt.text.toString().trim().replace(Regex("[^A-Za-z0-9_]"), "").ifEmpty { "CustomBehaviour" }
                val rel = "Scripts/$cls.java"
                val file = project.resolve(rel)
                Files.createDirectories(file.parent)
                if (!Files.exists(file)) {
                    Files.write(file, (ScriptTemplates.emptyBehaviour(cls)).toByteArray(StandardCharsets.UTF_8))
                }
                workspace.assetDatabase?.refresh()
                refreshAssetsUi()
                ScriptEditorDialogFragment.newInstance(rel).show(supportFragmentManager, "script")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptNewFolder() {
        val edt = EditText(this).apply { hint = "e.g. Assets/Textures/Custom" }
        AlertDialog.Builder(this)
            .setTitle("Create Folder")
            .setView(edt)
            .setPositiveButton("Create") { _, _ ->
                runCatching {
                    workspace.assetDatabase?.createFolder(edt.text.toString().trim())
                    refreshAssetsUi()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runMissingAssetsCheck() {
        val issues = workspace.assetDatabase?.findMissingAssets(workspace.editorScene).orEmpty()
        if (issues.isEmpty()) {
            workspace.console.success(LogCategory.ASSETS, "Missing asset check passed: 0 broken references.")
        } else {
            issues.forEach {
                workspace.console.warn(LogCategory.ASSETS, "Missing '${it.missingPath}' on ${it.gameObjectName}.${it.componentType}.${it.fieldName}")
            }
            switchBottomTab(BottomPanelTab.CONSOLE)
        }
    }

    private fun checkCrashRecovery() {
        val proj = workspace.activeProject ?: return
        val recovery = app.projectManager.getLatestRecoverySnapshot(proj) ?: return
        AlertDialog.Builder(this)
            .setTitle("Automatic Recovery Snapshot Found")
            .setMessage("An unsaved scene snapshot was found for '${proj.config.name}'. Restore recovered scene?")
            .setPositiveButton("Restore") { _, _ ->
                app.projectManager.saveScene(proj, recovery.second, proj.activeScenePath)
                workspace.loadScene(proj.activeScenePath)
                app.projectManager.clearRecoverySnapshots(proj)
                workspace.console.success(LogCategory.ENGINE, "Restored auto-recovery snapshot.")
            }
            .setNegativeButton("Discard") { _, _ ->
                app.projectManager.clearRecoverySnapshots(proj)
            }
            .show()
    }

    private fun simpleWatcher(onChanged: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = onChanged(s?.toString().orEmpty())
        override fun afterTextChanged(s: Editable?) = Unit
    }

    override fun onPause() {
        super.onPause()
        if (workspace.settings.storage.autoSaveEnabled) {
            workspace.writeAutoRecovery()
        }
    }

    override fun onDestroy() {
        unsubscribeWorkspace?.invoke()
        unsubscribeConsole?.invoke()
        super.onDestroy()
    }

    override fun exit() {
        finish()
    }
}
