package com.suraengine.editor

import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.Vec3
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.editor.codeeditor.CodeEditorEngine
import com.suraengine.editor.codeeditor.SyntaxTokenType
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.ViewportHitTester
import com.suraengine.editor.workspace.EditorWorkspace
import com.suraengine.editor.workspace.ObjectPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SuraEditorTest {

    @Test
    fun testPlayModeIsolatesRuntimeSceneFromEditorScene() {
        val tmpRoot = Files.createTempDirectory("sura-editor-test-")
        try {
            val ws = EditorWorkspace(ProjectManager(tmpRoot))
            ws.createNewProject("IsolateTest", ProjectTemplate.PLATFORMER_2D)
            val player = ws.editorScene.findByName("Player")!!
            val origY = player.transform.position.y

            ws.play()
            assertEquals(EngineMode.PLAY, ws.engineMode)
            ws.activeScene.findByName("Player")!!.transform.position.y = -99f

            // Editor scene must stay untouched while runtime scene mutates
            assertEquals(origY, ws.editorScene.findByName("Player")!!.transform.position.y, 0.001f)

            ws.stop()
            assertEquals(EngineMode.EDIT, ws.engineMode)
            assertEquals(origY, ws.activeScene.findByName("Player")!!.transform.position.y, 0.001f)
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun testCodeEditorSyntaxHighlightIndentSearchReplaceAndAutocomplete() {
        val sample = """
            public class Demo extends SuraBehaviour {
                // Move right
                public void onUpdate(float dt) {
                    transform.translate(1.0f, 0.0f, 0.0f);
                }
            }
        """.trimIndent()

        val tokens = CodeEditorEngine.tokenize(sample)
        assertTrue(tokens.any { it.type == SyntaxTokenType.KEYWORD })
        assertTrue(tokens.any { it.type == SyntaxTokenType.COMMENT })
        assertTrue(tokens.any { it.type == SyntaxTokenType.API_SYMBOL })

        val matches = CodeEditorEngine.findMatches(sample, "0.0f")
        assertEquals(2, matches.size)
        val (replaced, count) = CodeEditorEngine.replaceAll(sample, "0.0f", "2.0f")
        assertEquals(2, count)
        assertFalse(replaced.contains("0.0f"))

        val dotCode = "transform.tr"
        val completions = CodeEditorEngine.autocomplete(dotCode, dotCode.length)
        assertTrue(completions.any { it.label.startsWith("translate") })

        val indent = CodeEditorEngine.computeAutoIndent("    if (true) {", "    if (true) {".length)
        assertEquals("        ", indent)
    }

    @Test
    fun testViewportPickingAndGizmoSelection() {
        val tmpRoot = Files.createTempDirectory("sura-pick-test-")
        try {
            val ws = EditorWorkspace(ProjectManager(tmpRoot))
            ws.createNewProject("PickTest", ProjectTemplate.EMPTY_2D)
            val box = ws.createPresetObject(ObjectPreset.SPRITE_2D, position = Vec3(3f, 2f, 0f))

            val hit = ViewportHitTester.pick2D(ws.editorScene, 3.1f, 2.1f)
            assertNotNull(hit)
            assertEquals(box.id, hit!!.id)

            val axisX = ViewportHitTester.pickGizmo2D(ToolMode.MOVE, 4.2f, 2.0f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.X, axisX)

            val axisCenter = ViewportHitTester.pickGizmo2D(ToolMode.MOVE, 3.05f, 2.02f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.CENTER, axisCenter)
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
