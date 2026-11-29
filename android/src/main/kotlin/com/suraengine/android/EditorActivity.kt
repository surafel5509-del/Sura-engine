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
import com.suraengine.android.storage.SafAssetImporter
import com.suraengine.android.ui.*
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.assets.AssetCategory
import com.suraengine.core.assets.AssetMetadata
import com.suraengine.core.components.ComponentRegistry
import com.suraengine.core.engine.DebugStats
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.scripting.ScriptTemplates
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.hierarchy.HierarchyRow
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.workspace.BottomPanelTab
import com.suraengine.editor.workspace.EditorWorkspace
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
    private lateinit var inspectorContainer: LinearLayout
    private lateinit var txtProjectSceneTitle: TextView
    private lateinit var txtDebugTelemetry: TextView
    private lateinit var txtTimelineStatus: TextView
    private lateinit var timelineView: TimelineView

    private lateinit var hierarchyAdapter: HierarchyAdapter
    private lateinit var assetAdapter: AssetAdapter
    private lateinit var filesAdapter: AssetAdapter
    private lateinit var consoleAdapter: ConsoleAdapter
    private lateinit var buildLogsAdapter: ConsoleAdapter

    private var selectedAssetCategory: AssetCategory? = null
    private var assetSearchQuery: String = ""
    private var unsubscribeWorkspace: (() -> Unit)? = null
    private var unsubscribeConsole: (() -> Unit)? = null

    // Android Storage Access Framework Launchers
    private val safImportAssetLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val project = workspace.activeProject ?: return@registerForActivityResult
        if (uri != null) {
            val importedPath = SafAssetImporter.importUriIntoProject(this, uri, project)
            if (importedPath != null) {
                workspace.assetDatabase?.refresh()
                workspace.console.success(LogCategory.ASSETS, "Imported via SAF: $importedPath")
                refreshAssetsUi()
            } else {
                workspace.console.error(LogCategory.ASSETS, "Failed to read selected file from SAF.")
            }
        }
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
        inspectorContainer = findViewById(R.id.inspectorContainer)
        txtProjectSceneTitle = findViewById(R.id.txtProjectSceneTitle)
        txtDebugTelemetry = findViewById(R.id.txtDebugTelemetry)
        txtTimelineStatus = findViewById(R.id.txtTimelineStatus)
        timelineView = findViewById(R.id.timelineCanvasView)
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
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> togglePanel(leftPanel, R.id.splitterLeft)
                        2 -> togglePanel(rightPanel, R.id.splitterRight)
                        3 -> togglePanel(bottomPanel, R.id.splitterBottom)
                        4 -> viewportFragment?.gdxApp?.focusOnSelected()
                        5 -> {
                            workspace.camera2D.centerX = 0f; workspace.camera2D.centerY = 0f; workspace.camera2D.zoom = 1f
                            workspace.camera3D.target = com.suraengine.core.math.Vec3.ZERO; workspace.camera3D.distance = 12f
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
                menu.add(0, 2, 1, "Import Asset (SAF)...")
                menu.add(0, 3, 2, "Validate Missing Assets")
                menu.add(0, 4, 3, "Engine & Project Settings...")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> openProjectHub()
                        2 -> safImportAssetLauncher.launch(arrayOf("*/*"))
                        3 -> runMissingAssetsCheck()
                        4 -> SettingsDialogFragment().show(supportFragmentManager, "settings")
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
                menu.add(0, 1, 0, "New Java Script...")
                menu.add(0, 2, 1, "AI Game Assistant...")
                menu.add(0, 3, 2, "Open Animation Timeline")
                menu.add(0, 4, 3, "Toggle Physics / Bounds Debug")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> promptNewScript()
                        2 -> AiAssistantDialogFragment().show(supportFragmentManager, "ai")
                        3 -> switchBottomTab(BottomPanelTab.TIMELINE)
                        4 -> {
                            workspace.settings.graphics.debugPhysicsOverlay = !workspace.settings.graphics.debugPhysicsOverlay
                            workspace.notifyStateChanged()
                        }
                    }
                    true
                }
                show()
            }
        }

        findViewById<View>(R.id.menuHelp).setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add(0, 1, 0, "Touch Controls Quick Reference")
                menu.add(0, 2, 1, "About SURA ENGINE")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> AlertDialog.Builder(this@EditorActivity)
                            .setTitle("SURA Touch Controls")
                            .setMessage(
                                "• Single tap: Select object\n" +
                                    "• Double tap: Focus camera on object\n" +
                                    "• Long press object: Context menu\n" +
                                    "• Drag gizmo handles: Move / Rotate / Scale\n" +
                                    "• Drag empty viewport: Pan (2D) or Orbit (3D)\n" +
                                    "• Two-finger pinch: Zoom viewport\n" +
                                    "• Long-press & drag asset onto viewport: Instantiate object",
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
        findViewById<View>(R.id.btnToolTile).setOnClickListener {
            workspace.setTool(if (workspace.toolMode == ToolMode.TILE_PAINT) ToolMode.TILE_ERASE else ToolMode.TILE_PAINT)
        }

        findViewById<View>(R.id.btnPlay).setOnClickListener { workspace.play() }
        findViewById<View>(R.id.btnPause).setOnClickListener { workspace.pause() }
        findViewById<View>(R.id.btnStop).setOnClickListener { workspace.stop() }
        findViewById<View>(R.id.btnRestart).setOnClickListener { workspace.restart() }

        findViewById<View>(R.id.btnDimSwitch).setOnClickListener { workspace.toggleDimensionMode() }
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

    // ---- LEFT PANEL: HIERARCHY + ASSET BROWSER ----

    private fun setupLeftPanel() {
        findViewById<View>(R.id.tabHierarchy).setOnClickListener { switchLeftTab(LeftPanelTab.HIERARCHY) }
        findViewById<View>(R.id.tabAssets).setOnClickListener { switchLeftTab(LeftPanelTab.ASSETS) }

        findViewById<View>(R.id.btnLeftPrimaryAction).setOnClickListener { v ->
            if (workspace.leftTab == LeftPanelTab.HIERARCHY) {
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
                    menu.add(0, 1, 0, "Import File via SAF...")
                    menu.add(0, 2, 1, "New Java Script...")
                    menu.add(0, 3, 2, "New Folder...")
                    menu.add(0, 4, 3, "Validate Missing Assets")
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            1 -> safImportAssetLauncher.launch(arrayOf("*/*"))
                            2 -> promptNewScript()
                            3 -> promptNewFolder()
                            4 -> runMissingAssetsCheck()
                        }
                        true
                    }
                    show()
                }
            }
        }

        // Hierarchy RecyclerView
        hierarchyAdapter = HierarchyAdapter(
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

        // Asset Browser RecyclerView & Category Filter Chips
        assetAdapter = AssetAdapter(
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

        populateAssetCategoryChips()
        switchLeftTab(LeftPanelTab.HIERARCHY)
    }

    private fun populateAssetCategoryChips() {
        val chipRow = findViewById<LinearLayout>(R.id.assetCategoryChipRow)
        chipRow.removeAllViews()
        val d = resources.displayMetrics.density
        val categories: List<Pair<String, AssetCategory?>> = listOf("All" to null) +
            listOf(
                AssetCategory.TEXTURES,
                AssetCategory.SPRITES,
                AssetCategory.AUDIO,
                AssetCategory.FONTS,
                AssetCategory.MODELS,
                AssetCategory.MATERIALS,
                AssetCategory.SCRIPTS,
                AssetCategory.SCENES,
                AssetCategory.PREFABS,
            ).map { it.displayName to it }

        for ((label, cat) in categories) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10f
                setTextColor(Color.parseColor("#E0E5EC"))
                setBackgroundResource(if (selectedAssetCategory == cat) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn)
                setPadding((6 * d).toInt(), (2 * d).toInt(), (6 * d).toInt(), (2 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (22 * d).toInt()).apply {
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

    // ---- RIGHT PANEL: INSPECTOR ----

    private fun setupRightPanel() {
        findViewById<View>(R.id.btnAddComponent).setOnClickListener {
            val selected = workspace.primarySelectedObject ?: return@setOnClickListener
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
    }

    // ---- BOTTOM PANEL: CONSOLE / FILES / TIMELINE / DEBUG / BUILD LOGS ----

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
            txtTimelineStatus.text = String.format("%.2fs / %.2fs", t, workspace.timeline.activeClip.durationSeconds)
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

        // Debug Checkboxes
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
            setOnCheckedChangeListener { _, checked -> workspace.settings.layout.snapToGrid = checked }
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
        val projName = workspace.activeProject?.config?.name ?: "No Project"
        val dirtyMark = if (workspace.isDirty) " *" else ""
        txtProjectSceneTitle.text = "$projName / ${workspace.activeScene.name}$dirtyMark"

        refreshToolbarHighlights()
        refreshHierarchyUi()
        refreshAssetsUi()
        refreshInspectorUi()
        refreshConsoleUi()
    }

    private fun refreshToolbarHighlights() {
        fun styleTool(id: Int, active: Boolean) {
            findViewById<View>(id).setBackgroundResource(
                if (active) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn,
            )
        }
        styleTool(R.id.btnToolSelect, workspace.toolMode == ToolMode.SELECT)
        styleTool(R.id.btnToolMove, workspace.toolMode == ToolMode.MOVE)
        styleTool(R.id.btnToolRotate, workspace.toolMode == ToolMode.ROTATE)
        styleTool(R.id.btnToolScale, workspace.toolMode == ToolMode.SCALE)
        styleTool(R.id.btnToolTile, workspace.toolMode == ToolMode.TILE_PAINT || workspace.toolMode == ToolMode.TILE_ERASE)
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
        InspectorPanelBuilder.populate(
            context = this,
            container = inspectorContainer,
            workspace = workspace,
            selected = workspace.primarySelectedObject,
            onOpenScript = { path -> ScriptEditorDialogFragment.newInstance(path).show(supportFragmentManager, "script") },
            onMutated = { refreshHierarchyUi() },
        )
    }

    private fun refreshConsoleUi() {
        consoleAdapter.submit(workspace.console.snapshot())
        buildLogsAdapter.submit(workspace.console.snapshot(category = LogCategory.BUILD))
    }

    private fun updateDebugStats(stats: DebugStats) {
        txtDebugTelemetry.text = String.format(
            "FPS: %d | Frame: %.1f ms | Objects: %d | Active Comps: %d | Draw Calls: %d | Box2D Bodies: %d | Heap: %.1f MB",
            stats.fps,
            stats.frameTimeMs,
            stats.entityCount,
            stats.activeComponentCount,
            stats.drawCalls,
            stats.physicsBodies2D,
            stats.usedMemoryMb,
        )
        if (workspace.timeline.isPlaying) {
            timelineView.playheadSeconds = workspace.timeline.currentTimeSeconds
            txtTimelineStatus.text = String.format(
                "%.2fs / %.2fs",
                workspace.timeline.currentTimeSeconds,
                workspace.timeline.activeClip.durationSeconds,
            )
        }
    }

    // ---- TAB SWITCHERS & CONTEXT MENUS ----

    private fun switchLeftTab(tab: LeftPanelTab) {
        workspace.leftTab = tab
        paneHierarchy.visibility = if (tab == LeftPanelTab.HIERARCHY) View.VISIBLE else View.GONE
        paneAssets.visibility = if (tab == LeftPanelTab.ASSETS) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tabHierarchy).setBackgroundResource(
            if (tab == LeftPanelTab.HIERARCHY) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive,
        )
        findViewById<View>(R.id.tabAssets).setBackgroundResource(
            if (tab == LeftPanelTab.ASSETS) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive,
        )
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
            findViewById<View>(id).setBackgroundResource(if (t == tab) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
        }
    }

    private fun togglePanel(panel: View, splitterId: Int) {
        val visible = panel.visibility == View.VISIBLE
        panel.visibility = if (visible) View.GONE else View.VISIBLE
        findViewById<View>(splitterId).visibility = panel.visibility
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
                workspace.instantiateAssetAt(asset.relativePath, com.suraengine.core.math.Vec3.ZERO)
            }
        }
    }

    private fun showAssetContextMenu(anchor: View, asset: AssetMetadata) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Open / Instantiate")
            menu.add(0, 2, 1, "Rename...")
            menu.add(0, 3, 2, "Metadata Info")
            menu.add(0, 4, 3, "Delete")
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
                                    refreshAssetsUi()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    3 -> {
                        AlertDialog.Builder(this@EditorActivity)
                            .setTitle(asset.name)
                            .setMessage(
                                "Path: ${asset.relativePath}\nCategory: ${asset.category.displayName}\nSize: ${asset.sizeBytes} bytes\nExtension: .${asset.extension}",
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    4 -> {
                        AlertDialog.Builder(this@EditorActivity)
                            .setTitle("Delete '${asset.name}'?")
                            .setPositiveButton("Delete") { _, _ ->
                                workspace.assetDatabase?.deleteAsset(asset.relativePath)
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
        val edt = EditText(this).apply { hint = "e.g. Textures/Characters" }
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
