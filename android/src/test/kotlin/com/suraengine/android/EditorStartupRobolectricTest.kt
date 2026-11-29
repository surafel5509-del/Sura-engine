package com.suraengine.android

import android.view.View
import android.widget.TextView
import com.suraengine.android.ui.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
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
    fun testEditorActivityLaunchesAndAllCorePanelsWork() {
        val controller = Robolectric.buildActivity(EditorActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)

        val app = activity.application as SuraApplication
        assertNotNull(app.workspace.activeProject)
        assertTrue(app.workspace.editorScene.objects.isNotEmpty())

        // Verify key views inflated cleanly
        assertNotNull(activity.findViewById<View>(R.id.topMenuBar))
        assertNotNull(activity.findViewById<View>(R.id.leftPanel))
        assertNotNull(activity.findViewById<View>(R.id.rightPanel))
        assertNotNull(activity.findViewById<View>(R.id.bottomPanel))
        assertNotNull(activity.findViewById<View>(R.id.viewportContainer))
        assertNotNull(activity.findViewById<TextView>(R.id.txtProjectSceneTitle))

        // Exercise toolbar interactions (Play/Pause/Stop, 2D/3D, Save, Undo/Redo, Tools)
        activity.findViewById<View>(R.id.btnToolMove).performClick()
        activity.findViewById<View>(R.id.btnToolRotate).performClick()
        activity.findViewById<View>(R.id.btnToolScale).performClick()
        activity.findViewById<View>(R.id.btnDimSwitch).performClick()
        assertEquals(DimensionMode.MODE_3D, app.workspace.dimensionMode)
        activity.findViewById<View>(R.id.btnDimSwitch).performClick()
        assertEquals(DimensionMode.MODE_2D, app.workspace.dimensionMode)

        activity.findViewById<View>(R.id.btnPlay).performClick()
        assertEquals(EngineMode.PLAY, app.workspace.engineMode)
        activity.findViewById<View>(R.id.btnPause).performClick()
        assertEquals(EngineMode.PAUSED, app.workspace.engineMode)
        activity.findViewById<View>(R.id.btnStop).performClick()
        assertEquals(EngineMode.EDIT, app.workspace.engineMode)

        activity.findViewById<View>(R.id.btnSave).performClick()

        // Exercise all left & bottom tabs
        activity.findViewById<View>(R.id.tabAssets).performClick()
        activity.findViewById<View>(R.id.tabHierarchy).performClick()
        activity.findViewById<View>(R.id.tabProjectFiles).performClick()
        activity.findViewById<View>(R.id.tabTimeline).performClick()
        activity.findViewById<View>(R.id.tabDebug).performClick()
        activity.findViewById<View>(R.id.tabBuildLogs).performClick()
        activity.findViewById<View>(R.id.tabConsole).performClick()

        // Exercise opening all 5 Editor DialogFragments
        ProjectHubDialogFragment().showNow(activity.supportFragmentManager, "test_proj")
        ScriptEditorDialogFragment.newInstance("Scripts/PlatformerController.java")
            .showNow(activity.supportFragmentManager, "test_script")
        AiAssistantDialogFragment().showNow(activity.supportFragmentManager, "test_ai")
        AndroidBuildDialogFragment().showNow(activity.supportFragmentManager, "test_build")
        SettingsDialogFragment().showNow(activity.supportFragmentManager, "test_settings")

        controller.pause().resume().stop().destroy()
    }
}
