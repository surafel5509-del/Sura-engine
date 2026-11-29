package com.suraengine.android

import android.view.View
import android.widget.TextView
import com.suraengine.android.ui.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.editor.viewport.ToolMode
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

        controller.pause().resume().stop().destroy()
    }
}
