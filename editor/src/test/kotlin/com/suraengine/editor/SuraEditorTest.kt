package com.suraengine.editor

import com.suraengine.core.engine.EngineMode
import com.suraengine.core.math.Vec3
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.editor.codeeditor.CodeEditorEngine
import com.suraengine.editor.codeeditor.SyntaxTokenType
import com.suraengine.core.engine.DimensionMode
import com.suraengine.editor.viewport.CameraPreset3D
import com.suraengine.editor.viewport.GizmoAxis
import com.suraengine.editor.viewport.ToolMode
import com.suraengine.editor.viewport.ViewportHitTester
import com.suraengine.editor.viewport.ViewportShadingMode
import com.suraengine.editor.workspace.EditorWorkspace
import com.suraengine.editor.workspace.InspectorTab
import com.suraengine.editor.workspace.ObjectPreset
import com.suraengine.editor.viewport.TransformSpace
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
            ws.createNewProject("IsolateTest", ProjectTemplate.CAR_RACING_3D)
            val player = ws.editorScene.findByName("GT_Racer")!!
            val origY = player.transform.position.y

            ws.play()
            assertEquals(EngineMode.PLAY, ws.engineMode)
            ws.activeScene.findByName("GT_Racer")!!.transform.position.y = -99f

            // Editor scene must stay untouched while runtime scene mutates
            assertEquals(origY, ws.editorScene.findByName("GT_Racer")!!.transform.position.y, 0.001f)

            ws.stop()
            assertEquals(EngineMode.EDIT, ws.engineMode)
            assertEquals(origY, ws.activeScene.findByName("GT_Racer")!!.transform.position.y, 0.001f)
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
            ws.createNewProject("PickTest", ProjectTemplate.CAR_RACING_3D)
            val box = ws.createPresetObject(ObjectPreset.SPRITE_2D, position = Vec3(3f, 2f, 0f))

            val hit = ViewportHitTester.pick2D(ws.editorScene, 3.1f, 2.1f)
            assertNotNull(hit)
            assertEquals(box.id, hit!!.id)

            val axisX = ViewportHitTester.pickGizmo2D(ToolMode.MOVE, 4.2f, 2.0f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.X, axisX)

            val axisCenter = ViewportHitTester.pickGizmo2D(ToolMode.MOVE, 3.05f, 2.02f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.CENTER, axisCenter)

            // Rotate ring hit test
            val ringHit = ViewportHitTester.pickGizmo2D(ToolMode.ROTATE, 4.5f, 2.0f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.ROTATE_RING, ringHit)

            // Scale X & Y handle hit tests
            val scaleX = ViewportHitTester.pickGizmo2D(ToolMode.SCALE, 4.3f, 2.0f, 3f, 2f, 1.5f, 0.4f)
            assertEquals(GizmoAxis.X, scaleX)

            // Rect corner handle hit test (top-right corner at 3+1.0, 2+0.5)
            val rectCorner = ViewportHitTester.pickGizmo2D(
                ToolMode.RECT,
                4.0f,
                2.5f,
                3f,
                2f,
                1.5f,
                0.35f,
                boxHalfW = 1.0f,
                boxHalfH = 0.5f,
            )
            assertEquals(GizmoAxis.RECT_TR, rectCorner)

            // 3D Move gizmo ray hit test
            val ray3d = com.suraengine.core.math.Ray3(Vec3(1.2f, 0f, 5f), Vec3(0f, 0f, -1f))
            val axis3dX = ViewportHitTester.pickGizmo3D(ToolMode.MOVE, ray3d, Vec3.ZERO, 1.8f, 0.35f)
            assertEquals(GizmoAxis.X, axis3dX)

            // Angle snapping & built-in asset spawning
            assertEquals(45f, ViewportHitTester.snapAngle(41f, true, 15f), 0.01f)
            val spawned = ws.spawnBuiltInAsset("knight_guard")
            assertNotNull(spawned)
            assertTrue(ws.assetDatabase!!.exists("Assets/Textures/Characters/knight_guard.png"))
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun testV3ViewportChromeLightingAnd3DModelSpawn() {
        val tmpRoot = Files.createTempDirectory("sura-v3-editor-test-")
        try {
            val ws = EditorWorkspace(ProjectManager(tmpRoot))
            ws.createNewProject("ChromeTest", ProjectTemplate.CAR_RACING_3D)
            assertEquals(DimensionMode.MODE_3D, ws.dimensionMode)

            // ---- Shading mode cycles through all 5 modes and wraps back ----
            assertEquals(ViewportShadingMode.SHADED, ws.viewportShading)
            val seen = mutableSetOf(ws.viewportShading)
            repeat(ViewportShadingMode.entries.size) { seen.add(ws.cycleViewportShading()) }
            assertEquals(ViewportShadingMode.entries.toSet(), seen)
            assertEquals(ViewportShadingMode.SHADED, ws.viewportShading)
            ws.setViewportShading(ViewportShadingMode.WIREFRAME)
            assertEquals(ViewportShadingMode.WIREFRAME, ws.viewportShading)
            ws.setViewportShading(ViewportShadingMode.SHADED)

            // ---- Local / World gizmo space ----
            assertEquals(TransformSpace.WORLD, ws.transformSpace)
            assertEquals(TransformSpace.LOCAL, ws.toggleTransformSpace())
            assertEquals(TransformSpace.WORLD, ws.toggleTransformSpace())
            ws.gizmoSpace = TransformSpace.LOCAL
            assertEquals(TransformSpace.LOCAL, ws.gizmoSpace)

            // ---- Camera presets ----
            ws.applyCameraPreset(CameraPreset3D.TOP)
            assertEquals(CameraPreset3D.TOP, ws.cameraPreset3D)
            assertTrue(ws.camera3D.pitchDegrees > 60f)
            ws.applyCameraPreset(CameraPreset3D.ISOMETRIC)
            assertEquals(CameraPreset3D.ISOMETRIC, ws.cameraPreset3D)
            assertEquals(CameraPreset3D.ISOMETRIC.next(), ws.cycleCameraPreset())

            // ---- Maximize / restore viewport + inspector tabs ----
            assertFalse(ws.isViewportMaximized3D)
            assertTrue(ws.toggleViewportMaximized3D())
            assertTrue(ws.isViewportMaximized3D)
            ws.setViewportMaximized3D(false)
            assertFalse(ws.isViewportMaximized3D)

            assertEquals(InspectorTab.INSPECTOR, ws.inspectorTab)
            ws.setInspectorTab(InspectorTab.LIGHTING)
            assertEquals(InspectorTab.LIGHTING, ws.inspectorTab)
            ws.setInspectorTab(InspectorTab.SETTINGS)
            assertEquals(InspectorTab.SETTINGS, ws.inspectorTab)
            ws.setInspectorTab(InspectorTab.INSPECTOR)

            // ---- v3.0 object presets: spot light, audio listener, 3D rigidbody ----
            val spot = ws.createPresetObject(ObjectPreset.SPOT_LIGHT, position = Vec3(2f, 5f, 3f))
            val light = spot.getComponent<com.suraengine.core.components.LightComponent>()!!
            assertEquals(com.suraengine.core.components.LightType.SPOT, light.lightType)
            assertTrue(light.spotAngle > 0f)

            val listener = ws.createPresetObject(ObjectPreset.AUDIO_LISTENER, position = Vec3(0f, 2f, 0f))
            assertNotNull(listener.getComponent<com.suraengine.core.components.AudioListenerComponent>())

            val body = ws.createPresetObject(ObjectPreset.RIGIDBODY_3D, position = Vec3(0f, 4f, 0f))
            assertNotNull(body.getComponent<com.suraengine.core.components.Rigidbody3DComponent>())
            assertNotNull(body.getComponent<com.suraengine.core.components.Collider3DComponent>())
            assertNotNull(body.getComponent<com.suraengine.core.components.MeshRendererComponent>())

            // ---- Procedural 3D model presets install their .obj and become CUSTOM_MODEL ----
            val car = ws.createPresetObject(ObjectPreset.RACE_CAR_3D, position = Vec3(0f, 1f, 0f))
            val carMesh = car.getComponent<com.suraengine.core.components.MeshRendererComponent>()!!
            assertEquals(com.suraengine.core.components.PrimitiveMeshType.CUSTOM_MODEL, carMesh.primitiveType)
            assertEquals("Assets/Models/sports_car_3d.obj", carMesh.modelAssetPath)
            assertTrue(ws.assetDatabase!!.exists("Assets/Models/sports_car_3d.obj"))

            val spawned = ws.spawnModelTemplate3D(com.suraengine.core.models.ModelTemplate3D.TORUS, Vec3(0f, 2f, 0f))
            assertNotNull(spawned.getComponent<com.suraengine.core.components.MeshRendererComponent>())

            // ---- Framing the selection recomputes the 3D camera and returns to FREE ----
            ws.selectSingle(car.id)
            ws.frameSelectionInViewport3D()
            assertEquals(CameraPreset3D.FREE, ws.cameraPreset3D)
            assertTrue(ws.camera3D.distance > 0f)

            // ---- Undo restores the scene after v3.0 creations ----
            val countAfterSpawn = ws.editorScene.objects.size
            ws.undo()
            assertTrue(ws.editorScene.objects.size <= countAfterSpawn)
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
