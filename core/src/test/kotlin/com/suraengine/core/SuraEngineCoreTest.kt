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
            val (proj, scene) = pm.createProject("AlphaGame", ProjectTemplate.CAR_RACING_3D)
            for (dir in ProjectDirectoryLayout.REQUIRED_FOLDERS) {
                assertTrue("Missing folder $dir", Files.exists(proj.rootDir.resolve(dir)))
            }
            assertNotNull(scene.findByName("GT_Racer"))

            // AssetDatabase & missing assets detection
            val db = AssetDatabase(proj.rootDir).also { it.refresh() }
            assertTrue(db.exists("Assets/Models/sports_car_3d.obj"))
            assertEquals(0, db.findMissingAssets(scene).size)

            scene.findByName("GT_Racer")!!.getComponent<MeshRendererComponent>()!!.diffuseTexturePath = "Assets/Textures/missing.png"
            assertEquals(1, db.findMissingAssets(scene).size)

            // Recovery snapshot
            pm.writeRecoverySnapshot(proj, scene)
            val recovered = pm.getLatestRecoverySnapshot(proj)
            assertNotNull(recovered)
            assertEquals(ProjectManager.SCENE_NAME, recovered!!.second.name)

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
            assertNotNull(restoredScene.findByName("GT_Racer"))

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

    // =====================================================================
    // SURA STUDIO v3.0 — 3D physics, procedural meshes, flagship content
    // =====================================================================

    @Test
    fun testPhysicsWorld3DFallsRestsAndRaycasts() {
        val scene = Scene(name = "Physics3DWorld", dimensionMode = DimensionMode.MODE_3D)
        val ground = scene.createObject(
            name = "Ground",
            position = Vec3(0f, -0.5f, 0f),
            components = listOf(
                TransformComponent(position = Vec3(0f, -0.5f, 0f), scale = Vec3(12f, 1f, 12f)),
                Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(1f, 1f, 1f)),
            ),
        )
        val ball = scene.createObject(
            name = "Ball",
            position = Vec3(0f, 6f, 0f),
            components = listOf(
                TransformComponent(position = Vec3(0f, 6f, 0f)),
                Rigidbody3DComponent(bodyType = PhysicsBodyType.DYNAMIC, mass = 2f, drag = 0f, gravityScale = 1f),
                Collider3DComponent(shape = ColliderShape3D.SPHERE, radius = 0.5f, restitution = 0.02f),
            ),
        )
        scene.gravity3D = Vec3(0f, -24f, 0f)

        val world = com.suraengine.core.physics.PhysicsWorld3D()
        world.step(scene, 1f / 60f)
        assertEquals(2, world.bodyCount)

        var events = 0
        for (i in 0 until 180) {
            world.step(scene, 1f / 60f)
            events += world.drainCollisionEvents().size
        }
        assertTrue("Ball should fall below its spawn height", ball.transform.position.y < 5.5f)
        assertTrue("Ball must not tunnel through the ground", ball.transform.position.y > 0.2f)
        assertTrue("Ground contact should have been reported", events > 0)
        assertTrue("Ball should be grounded after settling", world.isGrounded(ball.id))

        val hit = world.raycast(scene, Vec3(0f, 8f, 0f), Vec3(0f, -1f, 0f), 30f)
        assertNotNull("Downward raycast must hit the ball/ground", hit)
        assertTrue(hit!!.distance > 0f)
        assertTrue(hit.objectId == ball.id || hit.objectId == ground.id)

        world.setVelocity(scene, ball.id, Vec3(3f, 0f, 0f))
        assertEquals(3f, world.getVelocity(scene, ball.id).x, 0.01f)

        world.clear()
        assertEquals(0, world.bodyCount)
        assertFalse(world.isGrounded(ball.id))
    }

    @Test
    fun testProceduralMesh3DTemplatesOperationsAndObjRoundTrip() {
        val templates = com.suraengine.core.models.ModelTemplate3D.entries
        assertTrue("v3.0 ships at least 14 editable mesh templates", templates.size >= 14)
        for (template in templates) {
            val mesh = com.suraengine.core.models.ProceduralMesh3D.createTemplate(template)
            assertTrue("${template.name} must have vertices", mesh.vertices.isNotEmpty())
            assertTrue("${template.name} must have faces", mesh.faces.isNotEmpty())
            assertTrue("${template.name} must export OBJ", mesh.toObj().contains("f "))
        }

        val sculpted = com.suraengine.core.models.ProceduralMesh3D.createTemplate(com.suraengine.core.models.ModelTemplate3D.CUBE)
        val facesBefore = sculpted.faces.size
        sculpted.subdivide()
        assertTrue("Subdivide must add faces", sculpted.faces.size > facesBefore)
        sculpted.extrudeTopFaces(0.4f, 0.8f)
        sculpted.taperY(0.7f)
        sculpted.twistY(45f)
        sculpted.bendZ(20f)
        sculpted.sculptNoise(0.02f)
        sculpted.mirrorX()
        sculpted.flipNormals()
        sculpted.scale(1.2f, 1.2f, 1.2f)
        sculpted.translate(0f, 0.5f, 0f)
        sculpted.snapToGround()
        sculpted.generateBoxUVs()

        val objText = sculpted.toObj()
        val reimported = com.suraengine.core.models.ProceduralMesh3D.fromObj(objText, "Reimported")
        assertEquals(sculpted.vertices.size, reimported.vertices.size)
        // OBJ export fan-triangulates n-gons, so compare triangles rather than raw faces.
        assertEquals(sculpted.triangleCount, reimported.triangleCount)
        val bounds = reimported.computeBounds()
        assertTrue(bounds.max.y >= bounds.min.y)
    }

    @Test
    fun testFlagshipAssetPackCoversDeadZoneAndApexDrift() {
        val catalog = com.suraengine.core.assets.BuiltInAssetPackGenerator.catalog
        assertTrue("v3.0 catalog should exceed 75 assets, was ${catalog.size}", catalog.size >= 75)
        val ids = catalog.map { it.id }.toSet()
        for (required in listOf(
            "survivor_topdown", "zombie_walker", "zombie_runner", "zombie_brute",
            "deadzone_asphalt", "muzzle_flash", "tracer_bullet", "blood_splatter",
            "medkit_pickup", "ammo_crate_pickup", "bg_deadzone_night",
            "sports_car_3d", "racing_wheel_3d", "start_gantry_3d", "ramp_jump_3d",
            "road_barrel_3d", "city_building_3d", "mat_asphalt", "mat_racing_stripe",
            "mat_carbon_fiber", "mat_neon_glow",
            "sfx_gunshot", "sfx_zombie_hit", "sfx_zombie_groan", "sfx_pickup",
            "sfx_boost_nitro", "sfx_car_engine",
        )) {
            assertTrue("Missing flagship asset: $required", ids.contains(required))
        }

        // Generated 3D car model must be a valid OBJ produced by ProceduralMesh3D
        val carObj = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("sports_car_3d")
        assertNotNull(carObj)
        val text = String(carObj!!, java.nio.charset.StandardCharsets.UTF_8)
        assertTrue(text.contains("v "))
        assertTrue(text.contains("f "))

        // Engine loop WAV must be RIFF/WAVE with 16-bit PCM
        val engineWav = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("sfx_car_engine")
        assertNotNull(engineWav)
        assertEquals('R'.code.toByte(), engineWav!![0])
        assertEquals('I'.code.toByte(), engineWav[1])
        assertEquals('F'.code.toByte(), engineWav[2])
        assertEquals('F'.code.toByte(), engineWav[3])
        assertEquals(0x10.toByte(), engineWav[34]) // 16 bits per sample

        // Muzzle flash must be an RGBA PNG (alpha channel present)
        val flash = com.suraengine.core.assets.BuiltInAssetPackGenerator.generateBytes("muzzle_flash")
        assertNotNull(flash)
        assertEquals(6.toByte(), flash!![25]) // PNG color type 6 = RGBA
        assertTrue(flash.size > 200)
    }

    @Test
    fun testFlagshipProjectTemplatesCreatePlayableScenes() {
        val root = Files.createTempDirectory("sura-v3-flagships-")
        val pm = ProjectManager(root)
        try {
            val (carProject, carScene) = pm.createProject("ApexDrift3D", ProjectTemplate.CAR_RACING_3D)
            assertEquals(DimensionMode.MODE_3D, carProject.config.defaultDimensionMode)
            for (name in listOf(
                "GT_Racer", "Track_Segment_0", "Track_Segment_9", "TrackCorner_0",
                "Barrier_0_L", "Barrier_9_R", "StartFinish", "Checkpoint_1", "Checkpoint_9",
                "StartGantry_Beam", "PitBuilding", "PitLane", "Grandstand_0",
                "Floodlight_5_Head", "BoostPad_1", "BoostPad_6", "StuntRamp_1", "StuntRamp_2",
                "CityTower_23", "RoadsidePine_9", "Billboard_3",
                "Opponent_Vex", "Opponent_Nova", "Opponent_Rook",
                "CarHeadlight_L", "CarHeadlight_R", "MainCamera3D",
            )) {
                assertNotNull("Apex Drift scene missing $name", carScene.findByName(name))
            }
            val car = carScene.findByName("GT_Racer")!!
            // The race runtime owns the car transform; it must not fight the 3D physics world.
            assertEquals(null, car.getComponent<Rigidbody3DComponent>())
            val engineAudio = car.getComponent<AudioSourceComponent>()
            assertNotNull(engineAudio)
            assertTrue(engineAudio!!.spatial3D)
            assertTrue(engineAudio.loop)
            assertEquals(AudioBus.VEHICLE, engineAudio.bus)
            assertTrue(carScene.shadowsEnabled)
            assertTrue(carScene.fogEnabled)
            // Every gate the runtime needs is authored in the scene.
            assertEquals(9, carScene.objects.values.count { it.name.startsWith("Checkpoint_") })
            val gateObjects = carScene.objects.values.filter { it.name == "StartFinish" || it.name.startsWith("Checkpoint_") }
            assertEquals(10, gateObjects.size)
            val carAssets = AssetDatabase(carProject.rootDir)
            carAssets.refresh()
            assertEquals(0, carAssets.findMissingAssets(carScene).size)
        } finally {
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test
    fun testSkyPresetsEnvironmentSerializationAndShadingModes() {
        for (preset in SkyPreset.entries) {
            val scene = Scene(name = "Sky_${preset.name}")
            scene.applySkyPreset(preset)
            assertEquals(preset, scene.skyPreset)
            val restored = SceneSerializer.fromJson(SceneSerializer.toJson(scene))
            assertEquals(preset, restored.skyPreset)
        }

        val scene = Scene(name = "EnvRoundTrip", dimensionMode = DimensionMode.MODE_3D)
        scene.applySkyPreset(SkyPreset.CYBERPUNK_NEON)
        scene.gravity3D = Vec3(0f, -30f, 0f)
        scene.fogEnabled = true
        scene.fogStart = 12f
        scene.fogEnd = 240f
        scene.sunAzimuthDeg = 210f
        scene.sunElevationDeg = 12f
        scene.shadowsEnabled = false
        scene.createObject(
            name = "NeonCube",
            components = listOf(
                MeshRendererComponent(
                    primitiveType = PrimitiveMeshType.TORUS,
                    metallic = 0.85f,
                    roughness = 0.18f,
                    emissiveIntensity = 2.5f,
                    shadingMode = MaterialShadingMode.LIT_PBR,
                ),
                Rigidbody3DComponent(bodyType = PhysicsBodyType.DYNAMIC, freezeRotationY = true),
                AudioSourceComponent(
                    audioAssetPath = "Assets/Audio/sfx_car_engine.wav",
                    spatial3D = true,
                    loop = true,
                    bus = AudioBus.VEHICLE,
                    minDistance = 3f,
                    maxDistance = 80f,
                ),
                AudioListenerComponent(masterVolume = 0.8f, vehicleVolume = 0.65f),
            ),
        )
        val restored = SceneSerializer.fromJson(SceneSerializer.toJson(scene))
        assertEquals(SkyPreset.CYBERPUNK_NEON, restored.skyPreset)
        assertEquals(-30f, restored.gravity3D.y, 0.001f)
        assertEquals(12f, restored.fogStart, 0.001f)
        assertEquals(240f, restored.fogEnd, 0.001f)
        assertEquals(210f, restored.sunAzimuthDeg, 0.001f)
        assertFalse(restored.shadowsEnabled)

        val cube = restored.findByName("NeonCube")!!
        val mesh = cube.getComponent<MeshRendererComponent>()!!
        assertEquals(PrimitiveMeshType.TORUS, mesh.primitiveType)
        assertEquals(0.85f, mesh.metallic, 0.001f)
        assertEquals(0.18f, mesh.roughness, 0.001f)
        assertNotNull(cube.getComponent<Rigidbody3DComponent>())
        val src = cube.getComponent<AudioSourceComponent>()!!
        assertTrue(src.spatial3D)
        assertTrue(src.loop)
        assertEquals(AudioBus.VEHICLE, src.bus)
        assertEquals(80f, src.maxDistance, 0.001f)
        assertEquals(0.65f, cube.getComponent<AudioListenerComponent>()!!.vehicleVolume, 0.001f)
    }

    @Test
    fun testApexDriftRaceSystemsAreWiredToTheTemplate() {
        val root = Files.createTempDirectory("sura-apex-race-")
        val pm = ProjectManager(root)
        try {
            val (project, scene) = pm.createProject("ApexDriftRace", ProjectTemplate.CAR_RACING_3D)

            // Gate authoring feeds the race track exactly as the runtime reads it.
            val track = com.suraengine.core.vehicle.TrackDefinitionReader(scene).read()
            assertEquals("scene gates should be used when the template authors them", 10, track.gates.size)
            assertTrue(track.gates.first().isStartFinish)
            assertEquals(ProjectManager.SCENE_NAME, track.name)
            assertTrue(track.totalLengthMeters() > 600f)

            // Every checkpoint marker sits on the racing surface.
            for (gate in track.gates) {
                assertTrue("gate ${gate.index} is off track", track.isOnTrack(gate.position, tolerance = 6f))
            }

            // The car starts on the grid and the spec reaches supercar performance.
            val session = com.suraengine.core.vehicle.RaceSession(track)
            val (grid, heading) = session.gridPose()
            assertTrue(track.isOnTrack(grid, tolerance = 12f))
            val dynamics = com.suraengine.core.vehicle.CarDynamics(
                com.suraengine.core.vehicle.CarSpec.GT3,
                com.suraengine.core.math.Vec3(grid.x, 0f, grid.z),
                heading,
            )
            repeat(600) { dynamics.step(1f / 120f, 1f, 0f, 0f) }
            assertTrue("5 s of full throttle should be well over 100 km/h, was ${dynamics.speedKph}", dynamics.speedKph > 100f)

            // Rivals are part of the scene the runtime animates.
            assertEquals(3, scene.objects.values.count { it.name.startsWith("Opponent_") })

            // Career progress saves inside the project.
            val store = com.suraengine.core.vehicle.RaceProgressStore(project.rootDir)
            assertTrue(store.save(com.suraengine.core.vehicle.RaceProgress(credits = 4321, xp = 900)))
            assertEquals(4321, com.suraengine.core.vehicle.RaceProgressStore(project.rootDir).load().credits)
        } finally {
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

}
