package com.suraengine.android

import android.view.View
import android.widget.TextView
import com.suraengine.android.ui.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.editor.viewport.CameraPreset3D
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.TransformSpace
import com.suraengine.editor.viewport.ViewportShadingMode
import com.suraengine.editor.viewport.ViewportTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 28, 34], application = SuraApplication::class)
class EditorStartupRobolectricTest {

    @Test
    fun testEditorActivityLaunchesAndAllStudioV2PanelsAndDialogsWork() {
        val controller = Robolectric.buildActivity(EditorActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)

        val app = activity.application as SuraApplication
        assertNotNull(app.workspace.activeProject)
        assertTrue(app.workspace.editorScene.objects.isNotEmpty())
        assertTrue(app.workspace.assetDatabase!!.exists("Assets/Textures/Characters/hero.png"))
        assertTrue(app.workspace.assetDatabase!!.exists("Assets/Textures/Terrain/terrain.png"))
        assertEquals(0, app.workspace.assetDatabase!!.findMissingAssets(app.workspace.editorScene).size)

        // Verify key studio v2.0 views inflated cleanly
        assertNotNull(activity.findViewById<View>(R.id.topMenuBar))
        assertNotNull(activity.findViewById<View>(R.id.leftPanel))
        assertNotNull(activity.findViewById<View>(R.id.rightPanel))
        assertNotNull(activity.findViewById<View>(R.id.bottomPanel))
        assertNotNull(activity.findViewById<View>(R.id.viewportContainer))
        assertNotNull(activity.findViewById<View>(R.id.statusBar))
        assertNotNull(activity.findViewById<ProfilerGraphView>(R.id.profilerGraph))
        assertNotNull(activity.findViewById<TextView>(R.id.txtProjectSceneTitle))
        // v3.0 chrome: 3D viewport sub-bar + Lighting tab must inflate
        assertNotNull(activity.findViewById<View>(R.id.viewportSubBar))
        assertNotNull(activity.findViewById<View>(R.id.btnGizmoSpace))
        assertNotNull(activity.findViewById<View>(R.id.btnShadingMode))
        assertNotNull(activity.findViewById<View>(R.id.btnCamPreset))
        assertNotNull(activity.findViewById<View>(R.id.btnMaximizeViewport))
        assertNotNull(activity.findViewById<View>(R.id.tabLighting))

        // Exercise toolbar tools (Move, Rotate, Scale, Rect, Snap, 2D/3D)
        activity.findViewById<View>(R.id.btnToolMove).performClick()
        assertEquals(ToolMode.MOVE, app.workspace.toolMode)
        activity.findViewById<View>(R.id.btnToolRotate).performClick()
        assertEquals(ToolMode.ROTATE, app.workspace.toolMode)
        activity.findViewById<View>(R.id.btnToolScale).performClick()
        assertEquals(ToolMode.SCALE, app.workspace.toolMode)
        activity.findViewById<View>(R.id.btnToolRect).performClick()
        assertEquals(ToolMode.RECT, app.workspace.toolMode)
        activity.findViewById<View>(R.id.btnSnapToggle).performClick()
        assertTrue(app.workspace.settings.layout.snapToGrid)

        activity.findViewById<View>(R.id.btnDimSwitch).performClick()
        assertEquals(DimensionMode.MODE_3D, app.workspace.dimensionMode)
        activity.findViewById<View>(R.id.btnDimSwitch).performClick()
        assertEquals(DimensionMode.MODE_2D, app.workspace.dimensionMode)

        // Scene | Game tabs & Play/Pause/Stop auto-sync
        activity.findViewById<View>(R.id.tabViewportGame).performClick()
        assertEquals(ViewportTab.GAME, app.workspace.viewportTab)
        activity.findViewById<View>(R.id.tabViewportScene).performClick()
        assertEquals(ViewportTab.SCENE, app.workspace.viewportTab)

        activity.findViewById<View>(R.id.btnPlay).performClick()
        assertEquals(EngineMode.PLAY, app.workspace.engineMode)
        assertEquals(ViewportTab.GAME, app.workspace.viewportTab)
        activity.findViewById<View>(R.id.btnPause).performClick()
        assertEquals(EngineMode.PAUSED, app.workspace.engineMode)
        activity.findViewById<View>(R.id.btnStop).performClick()
        assertEquals(EngineMode.EDIT, app.workspace.engineMode)
        assertEquals(ViewportTab.SCENE, app.workspace.viewportTab)

        activity.findViewById<View>(R.id.btnSave).performClick()

        // v3.0 viewport chrome: gizmo space, shading cycle, camera presets, maximize toggle
        activity.findViewById<View>(R.id.btnDimSwitch).performClick()
        assertEquals(DimensionMode.MODE_3D, app.workspace.dimensionMode)
        activity.findViewById<View>(R.id.btnGizmoSpace).performClick()
        assertEquals(TransformSpace.LOCAL, app.workspace.transformSpace)
        activity.findViewById<View>(R.id.btnGizmoSpace).performClick()
        assertEquals(TransformSpace.WORLD, app.workspace.transformSpace)

        activity.findViewById<View>(R.id.btnShadingMode).performClick()
        assertEquals(ViewportShadingMode.UNLIT, app.workspace.viewportShading)
        activity.findViewById<View>(R.id.btnShadingMode).performClick()
        activity.findViewById<View>(R.id.btnShadingMode).performClick()
        activity.findViewById<View>(R.id.btnShadingMode).performClick()
        activity.findViewById<View>(R.id.btnShadingMode).performClick()
        assertEquals(ViewportShadingMode.SHADED, app.workspace.viewportShading)

        app.workspace.applyCameraPreset(CameraPreset3D.TOP)
        assertEquals(CameraPreset3D.TOP, app.workspace.cameraPreset3D)
        app.workspace.applyCameraPreset(CameraPreset3D.FREE)

        activity.findViewById<View>(R.id.btnMaximizeViewport).performClick()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.leftPanel).visibility)
        activity.findViewById<View>(R.id.btnMaximizeViewport).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.leftPanel).visibility)

        // Lighting workspace tab
        activity.findViewById<View>(R.id.tabLighting).performClick()
        assertTrue(activity.findViewById<android.widget.LinearLayout>(R.id.inspectorContainer).childCount > 0)
        activity.findViewById<View>(R.id.tabInspector).performClick()

        // Exercise left split/tabs, right Inspector/Project Settings tabs, and all bottom tabs
        activity.findViewById<View>(R.id.tabAssets).performClick()
        activity.findViewById<View>(R.id.tabHierarchy).performClick()
        activity.findViewById<View>(R.id.btnLeftSplit).performClick()
        activity.findViewById<View>(R.id.tabProjectSettings).performClick()
        activity.findViewById<View>(R.id.tabInspector).performClick()

        activity.findViewById<View>(R.id.tabProjectFiles).performClick()
        activity.findViewById<View>(R.id.tabTimeline).performClick()
        activity.findViewById<View>(R.id.tabDebug).performClick()
        activity.findViewById<View>(R.id.tabBuildLogs).performClick()
        activity.findViewById<View>(R.id.tabConsole).performClick()

        // Exercise opening ALL 8 Editor DialogFragments (5 original + 3 new v2.0 Studio dialogs)
        ProjectHubDialogFragment().showNow(activity.supportFragmentManager, "test_proj")
        ScriptEditorDialogFragment.newInstance("Scripts/PlatformerController.java")
            .showNow(activity.supportFragmentManager, "test_script")
        AiAssistantDialogFragment().showNow(activity.supportFragmentManager, "test_ai")
        AndroidBuildDialogFragment().showNow(activity.supportFragmentManager, "test_build")
        SettingsDialogFragment().showNow(activity.supportFragmentManager, "test_settings")
        TexturePickerDialogFragment.newInstance("Assets/Textures/Characters/hero.png")
            .showNow(activity.supportFragmentManager, "test_tex_picker")
        AssetLibraryDialogFragment().showNow(activity.supportFragmentManager, "test_asset_lib")
        ColorPickerDialogFragment.newInstance(ColorRgba.WHITE)
            .showNow(activity.supportFragmentManager, "test_color_picker")

        // v3.0 editors: 3D Model Editor, Texture Painter, Sprite Sheet Editor
        ModelEditorDialogFragment.newInstance(null).showNow(activity.supportFragmentManager, "test_model_editor")
        TextureEditorDialogFragment.newInstance(null).showNow(activity.supportFragmentManager, "test_texture_editor")
        SpriteSheetEditorDialogFragment.newInstance(null).showNow(activity.supportFragmentManager, "test_sheet_editor")

        controller.pause().resume().stop().destroy()
    }

    @Test
    fun testBothFlagshipDemoTemplatesBuildPlayableScenes() {
        val controller = Robolectric.buildActivity(EditorActivity::class.java).setup()
        val activity = controller.get()
        val workspace = (activity.application as SuraApplication).workspace

        // ---- DeadZone 2D ----
        val deadZone = workspace.createNewProject("DeadZoneTest", ProjectTemplate.ZOMBIE_SHOOTER_2D)
        val dzScene = workspace.editorScene
        assertEquals(DimensionMode.MODE_2D, deadZone.config.defaultDimensionMode)
        assertNotNull(dzScene.findByName("Survivor"))
        assertNotNull(dzScene.findByName("Zombie_Walker_1"))
        assertNotNull(dzScene.findByName("Zombie_Runner_2"))
        assertNotNull(dzScene.findByName("Zombie_Brute_3"))
        assertNotNull(dzScene.findByName("Medkit_Pickup"))
        assertNotNull(dzScene.findByName("AmmoCrate_Pickup"))
        assertNotNull(dzScene.findByName("TracerBullet"))
        assertNotNull(dzScene.findByName("MuzzleFlash"))
        assertTrue(workspace.assetDatabase!!.exists("Assets/Textures/Characters/zombie_brute.png"))
        assertTrue(workspace.assetDatabase!!.exists("Assets/Audio/sfx_gunshot.wav"))
        assertTrue(workspace.assetDatabase!!.exists("Assets/Textures/VFX/muzzle_flash.png"))

        // ---- Apex Drift 3D ----
        val apex = workspace.createNewProject("ApexDriftTest", ProjectTemplate.CAR_RACING_3D)
        val carScene = workspace.editorScene
        assertEquals(DimensionMode.MODE_3D, apex.config.defaultDimensionMode)
        assertNotNull(carScene.findByName("GT_Racer"))
        assertNotNull(carScene.findByName("Track_Asphalt"))
        assertNotNull(carScene.findByName("BoostPad_1"))
        assertNotNull(carScene.findByName("BoostPad_2"))
        assertNotNull(carScene.findByName("StuntRamp_1"))
        assertNotNull(carScene.findByName("CarHeadlight_L"))
        assertNotNull(carScene.findByName("CarHeadlight_R"))
        assertNotNull(carScene.findByName("MainCamera3D"))
        assertTrue(carScene.fogEnabled)
        assertTrue(carScene.shadowsEnabled)
        assertTrue(workspace.assetDatabase!!.exists("Assets/Models/sports_car_3d.obj"))
        assertTrue(workspace.assetDatabase!!.exists("Assets/Audio/sfx_car_engine.wav"))
        assertTrue(workspace.assetDatabase!!.exists("Assets/Textures/Materials3D/mat_asphalt.png"))
        assertEquals(0, workspace.assetDatabase!!.findMissingAssets(carScene).size)

        controller.pause().resume().stop().destroy()
    }
}
