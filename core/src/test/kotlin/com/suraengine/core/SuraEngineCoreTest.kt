package com.suraengine.core

import com.suraengine.core.animation.AnimationClip
import com.suraengine.core.animation.AnimationSerializer
import com.suraengine.core.animation.InterpolationMode
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.assets.AssetDatabase
import com.suraengine.core.components.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.math.Bounds3
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Ray3
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.physics.HeadlessPhysics2DSimulator
import com.suraengine.core.project.ProjectDirectoryLayout
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.scene.PrefabAsset
import com.suraengine.core.scene.Scene
import com.suraengine.core.scripting.DiagnosticSeverity
import com.suraengine.core.scripting.ScriptContext
import com.suraengine.core.scripting.ScriptSecurityValidator
import com.suraengine.core.scripting.SuraScriptInterpreter
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.SceneSerializer
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.EngineSettingsSerializer
import com.suraengine.core.undo.CreateObjectCommand
import com.suraengine.core.undo.DeleteObjectCommand
import com.suraengine.core.undo.RenameObjectCommand
import com.suraengine.core.undo.UndoRedoManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SuraEngineCoreTest {

    @Test
    fun testJsonCodecRoundTripAndEscaping() {
        val raw = """{"name":"Sura \"Engine\"\n2D/3D","ver":1,"ok":true,"arr":[1,-2.5,null,"x"]}"""
        val obj = JsonCodec.parseObject(raw)
        assertEquals("Sura \"Engine\"\n2D/3D", obj.string("name"))
        assertEquals(1, obj.int("ver"))
        assertTrue(obj.bool("ok"))
        val pretty = JsonCodec.stringify(obj, pretty = true)
        val reparsed = JsonCodec.parseObject(pretty)
        assertEquals(obj.string("name"), reparsed.string("name"))
    }

    @Test
    fun testSceneHierarchyWorldTransformAndCycleProtection() {
        val scene = Scene(name = "TestScene")
        val parent = scene.createObject("Parent", position = Vec3(10f, 5f, 0f))
        parent.transform.scale = Vec3(2f, 2f, 1f)
        val child = scene.createObject("Child", parentId = parent.id, position = Vec3(3f, 1f, 0f))

        val wt = scene.getWorldTransform(child.id)
        assertEquals(16f, wt.position.x, 0.01f)
        assertEquals(7f, wt.position.y, 0.01f)

        // Cycle prevention: cannot parent Parent under Child
        assertFalse(scene.reparentObject(parent.id, child.id))

        // Duplicate subtree
        val dup = scene.duplicateObject(parent.id)
        assertNotNull(dup)
        assertEquals(4, scene.objects.size)

        // Recursive delete
        val removed = scene.deleteObject(dup!!.id)
        assertEquals(2, removed.size)
        assertEquals(2, scene.objects.size)
    }

    @Test
    fun testSceneSerializationAllComponentsAndPrefab() {
        val scene = Scene(name = "FullScene", dimensionMode = DimensionMode.MODE_3D)
        val obj = scene.createObject(
            name = "Hero",
            position = Vec3(1.5f, 2.5f, -3f),
            components = listOf(
                SpriteRendererComponent(textureAssetPath = "Textures/hero.png", color = ColorRgba.MUTED_BLUE, width = 2f, height = 3f),
                MeshRendererComponent(primitiveType = PrimitiveMeshType.SPHERE, shininess = 32f),
                CameraComponent(projection = CameraProjection.PERSPECTIVE, fieldOfView = 70f),
                LightComponent(lightType = LightType.POINT, intensity = 1.4f, range = 15f),
                Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC, mass = 2f),
                Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.6f),
                Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(2f, 2f, 2f)),
                AudioSourceComponent(audioAssetPath = "Audio/jump.wav", volume = 0.8f),
                AnimatorComponent(animationClipPath = "Assets/Animations/idle.suraanim.json"),
                ParticleEmitterComponent(maxParticles = 32, emissionRate = 10f),
                ScriptComponent(scriptAssetPath = "Scripts/Hero.java", className = "Hero"),
                TileMapComponent(columns = 10, rows = 10).apply { layers[0].setTile(2, 3, 4) },
                ParallaxComponent(textureAssetPath = "Textures/sky.png", scrollFactorX = 0.3f),
            ),
        )

        val json = SceneSerializer.toJson(scene)
        val restored = SceneSerializer.fromJson(json)
        assertEquals("FullScene", restored.name)
        assertEquals(DimensionMode.MODE_3D, restored.dimensionMode)
        val rHero = restored.findByName("Hero")
        assertNotNull(rHero)
        assertEquals(14, rHero!!.components.size)
        assertEquals(4, rHero.getComponent<TileMapComponent>()!!.layers[0].getTile(2, 3))

        // Prefab round-trip
        val prefab = PrefabAsset.fromSceneSubtree(restored, rHero.id, "HeroPrefab")!!
        val pJson = SceneSerializer.prefabToJson(prefab)
        val pRestored = SceneSerializer.prefabFromJson(pJson)
        val inst = pRestored.instantiateInto(restored, position = Vec3(9f, 0f, 0f))
        assertNotNull(inst)
        assertEquals(9f, inst!!.transform.position.x, 0.01f)
    }

    @Test
    fun testHeadlessPhysics2DAndCollision3D() {
        val scene = Scene(name = "PhysTest")
        scene.gravity2D = Vec2(0f, -10f)
        val ball = scene.createObject(
            name = "Ball",
            position = Vec3(0f, 1.5f, 0f),
            components = listOf(
                Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC),
                Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(1f, 1f)),
            ),
        )
        scene.createObject(
            name = "Floor",
            position = Vec3(0f, 0f, 0f),
            components = listOf(
                Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(10f, 1f)),
            ),
        )
        val sim = HeadlessPhysics2DSimulator()
        sim.rebuildFromScene(scene)
        repeat(40) { sim.step(scene, 1f / 60f) }
        // Ball should have fallen and settled onto Floor (top at y=0.5, ball center at ~1.0)
        assertTrue(ball.transform.position.y < 1.5f)
        assertTrue(ball.transform.position.y >= 0.95f)

        // 3D AABB collision & raycast test
        val s3 = Scene(name = "Phys3D", dimensionMode = DimensionMode.MODE_3D)
        val a = s3.createObject("BoxA", position = Vec3(0f, 0f, 0f), components = listOf(Collider3DComponent()))
        s3.createObject("BoxB", position = Vec3(0.5f, 0f, 0f), components = listOf(Collider3DComponent()))
        val hits = Collision3DSystem.detectCollisions(s3)
        assertEquals(1, hits.size)

        val rayHit = Collision3DSystem.raycast(s3, Ray3(Vec3(0f, 0f, 5f), Vec3(0f, 0f, -1f)))
        assertNotNull(rayHit)
        assertEquals(a.id, rayHit!!.objectId)
        assertTrue(MathUtil.intersectRayBounds(Ray3(Vec3(0f, 0f, 5f), Vec3(0f, 0f, -1f)), Bounds3.fromCenterSize(Vec3.ZERO, Vec3.ONE)) != null)
    }

    @Test
    fun testAnimationEvaluationAndSerialization() {
        val clip = AnimationClip(name = "Slide", durationSeconds = 2f, loop = true)
        clip.getOrCreateTrack(TrackTargetProperty.POSITION_X).apply {
            upsertKeyframe(0f, 0f, InterpolationMode.LINEAR)
            upsertKeyframe(2f, 10f, InterpolationMode.LINEAR)
        }
        clip.getOrCreateTrack(TrackTargetProperty.SPRITE_FRAME).apply {
            upsertKeyframe(0f, 0f, InterpolationMode.STEP)
            upsertKeyframe(1f, 3f, InterpolationMode.STEP)
        }

        val json = AnimationSerializer.toJson(clip)
        val restored = AnimationSerializer.fromJson(json)
        val scene = Scene()
        val obj = scene.createObject("Runner", components = listOf(SpriteRendererComponent(spriteSheetCols = 4, spriteSheetRows = 1)))
        restored.applyTo(obj, 1.0f)
        assertEquals(5.0f, obj.transform.position.x, 0.05f)
        assertEquals(3, obj.getComponent<SpriteRendererComponent>()!!.frameIndex)
    }

    @Test
    fun testScriptSecuritySandboxAndExecution() {
        val malicious = """
            public class BadScript extends SuraBehaviour {
                public void onUpdate(float dt) {
                    Runtime.getRuntime().exec("rm -rf /");
                }
            }
        """.trimIndent()
        val secDiags = ScriptSecurityValidator.validate(malicious)
        assertTrue(secDiags.any { it.severity == DiagnosticSeverity.SECURITY_BLOCK })
        assertFalse(ScriptSecurityValidator.isSafeToRun(malicious))

        val infiniteLoop = """
            public class HangScript extends SuraBehaviour {
                public void onUpdate(float dt) {
                    while (true) {
                        transform.translate(1.0f, 0.0f, 0.0f);
                    }
                }
            }
        """.trimIndent()
        val interpreter = SuraScriptInterpreter(maxInstructionsPerCall = 500)
        val (hangCompiled, _) = interpreter.compile(infiniteLoop)
        assertNotNull(hangCompiled)
        val scene = Scene()
        val go = scene.createObject("Tester")
        val ctx = ScriptContext(scene, go, null, null, InputSnapshot(axisX = 1f))
        val hangRes = interpreter.invoke(interpreter.instantiate(hangCompiled!!), "onUpdate", ctx, listOf(0.016))
        assertFalse(hangRes.success)
        assertTrue(hangRes.errorMessage!!.contains("instruction budget"))
        assertTrue(go.transform.position.x > 0f && go.transform.position.x < 200f)

        // Reset GameObject transform before testing valid script execution
        go.transform.position = Vec3.ZERO

        val validScript = """
            package scripts;
            public class Mover extends SuraBehaviour {
                public float speed = 4.0f;
                public void onUpdate(float dt) {
                    float dx = input.getAxisX() * speed * dt;
                    transform.translate(dx, 0.0f, 0.0f);
                }
            }
        """.trimIndent()
        val (compiled, diags) = interpreter.compile(validScript)
        assertNotNull(compiled)
        assertTrue(diags.none { it.severity == DiagnosticSeverity.ERROR })
        val inst = interpreter.instantiate(compiled!!)
        val res = interpreter.invoke(inst, "onUpdate", ctx, listOf(0.5))
        assertTrue(res.success)
        assertEquals(2.0f, go.transform.position.x, 0.01f)
    }

    @Test
    fun testProjectManagerLifecycleRecoveryBackupRestoreAndAssets() {
        val tmpRoot = Files.createTempDirectory("sura-pm-test-")
        try {
            val pm = ProjectManager(tmpRoot)
            val (proj, scene) = pm.createProject("AlphaGame", ProjectTemplate.PLATFORMER_2D)
            for (dir in ProjectDirectoryLayout.REQUIRED_FOLDERS) {
                assertTrue("Missing folder $dir", Files.exists(proj.rootDir.resolve(dir)))
            }
            assertNotNull(scene.findByName("Player"))

            // AssetDatabase & missing assets detection
            val db = AssetDatabase(proj.rootDir).also { it.refresh() }
            assertTrue(db.exists("Scripts/PlatformerController.java"))
            assertEquals(0, db.findMissingAssets(scene).size)

            scene.findByName("Player")!!.getComponent<SpriteRendererComponent>()!!.textureAssetPath = "Textures/missing.png"
            assertEquals(1, db.findMissingAssets(scene).size)

            // Recovery snapshot
            pm.writeRecoverySnapshot(proj, scene)
            val recovered = pm.getLatestRecoverySnapshot(proj)
            assertNotNull(recovered)
            assertEquals("SampleScene", recovered!!.second.name)

            // Verify textured starter scene assets are installed with 0 missing references
            assertTrue(db.exists("Assets/Textures/Characters/hero.png"))
            assertTrue(db.exists("Assets/Textures/Terrain/terrain.png"))
            assertTrue(db.exists("Assets/Textures/Props/coin.png"))
            assertTrue(db.exists("Assets/Textures/Props/crate.png"))
            assertTrue(db.exists("Assets/Textures/Environment/bg_sky_mountains.png"))
            assertTrue(db.exists("Assets/Audio/jump.wav"))

            // Duplicate, Backup ZIP, Restore ZIP
            val (dupProj, _) = pm.duplicateProject(proj.rootDir, "AlphaClone")
            assertEquals("AlphaClone", dupProj.config.name)

            val backupZip = tmpRoot.resolve("alpha_backup.zip")
            pm.backupProjectToZip(proj, backupZip)
            assertTrue(Files.exists(backupZip))

            val (restoredProj, restoredScene) = pm.restoreProjectFromZip(backupZip, "AlphaRestored")
            assertEquals("AlphaGame", restoredProj.config.name)
            assertNotNull(restoredScene.findByName("Player"))

            // Settings serialization (including v2.0 angleSnapDegrees & defaultPixelArtFilter)
            val settings = EngineSettings().apply {
                graphics.targetFps = 90
                graphics.defaultPixelArtFilter = false
                layout.snapToGrid = true
                layout.angleSnapDegrees = 30f
            }
            val parsedSettings = EngineSettingsSerializer.fromJson(EngineSettingsSerializer.toJson(settings))
            assertEquals(90, parsedSettings.graphics.targetFps)
            assertFalse(parsedSettings.graphics.defaultPixelArtFilter)
            assertTrue(parsedSettings.layout.snapToGrid)
            assertEquals(30f, parsedSettings.layout.angleSnapDegrees, 0.01f)

            // Undo/Redo commands
            val undo = UndoRedoManager()
            val added = scene.createObject("Temp")
            scene.deleteObject(added.id)
            undo.execute(CreateObjectCommand(scene, added))
            assertNotNull(scene.getObject(added.id))
            undo.execute(RenameObjectCommand(scene, added.id, "Renamed"))
            assertEquals("Renamed", scene.getObject(added.id)!!.name)
            undo.undo()
            assertEquals("Temp", scene.getObject(added.id)!!.name)
            undo.execute(DeleteObjectCommand(scene, added.id))
            assertNull(scene.getObject(added.id))
            undo.undo()
            assertNotNull(scene.getObject(added.id))
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun testBuiltInAssetPackGeneratorAndTextureFilterSerialization() {
        val catalog = com.suraengine.core.assets.BuiltInAssetPackGenerator.catalog
        assertTrue("Expected large studio asset catalog (>=40)", catalog.size >= 40)
        assertEquals(8, catalog.map { it.group }.toSet().size)

        // Verify valid PNG magic header on pixel-art sprites
        val heroBytes = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("hero")
        assertNotNull(heroBytes)
        assertTrue(heroBytes!!.size > 100)
        assertEquals(0x89.toByte(), heroBytes[0])
        assertEquals('P'.code.toByte(), heroBytes[1])
        assertEquals('N'.code.toByte(), heroBytes[2])
        assertEquals('G'.code.toByte(), heroBytes[3])

        // Verify valid RIFF/WAVE header on generated SFX
        val jumpWav = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("sfx_jump")
        assertNotNull(jumpWav)
        assertEquals('R'.code.toByte(), jumpWav!![0])
        assertEquals('I'.code.toByte(), jumpWav[1])
        assertEquals('F'.code.toByte(), jumpWav[2])
        assertEquals('F'.code.toByte(), jumpWav[3])

        // Verify valid Wavefront OBJ on 3D models
        val crateObj = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("cube_beveled")
        assertNotNull(crateObj)
        val objText = String(crateObj!!, java.nio.charset.StandardCharsets.UTF_8)
        assertTrue(objText.contains("v "))
        assertTrue(objText.contains("f "))

        // Verify installAllAssets installs every entry on disk
        val tmpRoot = Files.createTempDirectory("sura-pack-test-")
        try {
            val installed = com.suraengine.core.assets.BuiltInAssetPackGenerator.installAllAssets(tmpRoot)
            assertEquals(catalog.size, installed)
            for (entry in catalog) {
                assertTrue("Missing built-in file: ${entry.relativePath}", Files.exists(tmpRoot.resolve(entry.relativePath)))
            }
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }

        // Verify new TextureFilterMode / TextureWrapMode / UV tiling & offset serialization round-trip
        val s = Scene(name = "TextureRoundTrip")
        s.createObject(
            name = "TiledGround",
            components = listOf(
                SpriteRendererComponent(
                    textureAssetPath = "Assets/Textures/Terrain/terrain.png",
                    filterMode = TextureFilterMode.MIPMAP_LINEAR,
                    wrapMode = TextureWrapMode.REPEAT,
                    tilingX = 6f,
                    tilingY = 2f,
                    offsetX = 0.25f,
                    offsetY = 0.5f,
                ),
            ),
        )
        val restored = SceneSerializer.fromJson(SceneSerializer.toJson(s))
        val sr = restored.findByName("TiledGround")!!.getComponent<SpriteRendererComponent>()!!
        assertEquals(TextureFilterMode.MIPMAP_LINEAR, sr.filterMode)
        assertEquals(TextureWrapMode.REPEAT, sr.wrapMode)
        assertEquals(6f, sr.tilingX, 0.001f)
        assertEquals(2f, sr.tilingY, 0.001f)
        assertEquals(0.25f, sr.offsetX, 0.001f)
        assertEquals(0.5f, sr.offsetY, 0.001f)
    }
}
