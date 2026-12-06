package com.suraengine.core

import com.suraengine.core.animation3d.Animation3DImporter
import com.suraengine.core.animation3d.AnimationClip3D
import com.suraengine.core.animation3d.AnimationLibrary3D
import com.suraengine.core.animation3d.AnimationState3D
import com.suraengine.core.animation3d.AnimationStateMachine
import com.suraengine.core.animation3d.AnimationStateMachineStore
import com.suraengine.core.animation3d.AnimationTransition3D
import com.suraengine.core.animation3d.ChannelPath3D
import com.suraengine.core.animation3d.CpuSkinner
import com.suraengine.core.animation3d.InterpMode3D
import com.suraengine.core.animation3d.Mat4f
import com.suraengine.core.animation3d.NodeChannel3D
import com.suraengine.core.animation3d.Pose3DBlender
import com.suraengine.core.animation3d.RootMotion3D
import com.suraengine.core.animation3d.Skeleton3D
import com.suraengine.core.animation3d.SkeletonPoseEvaluator
import com.suraengine.core.assets.gltf.DemoGlbFactory
import com.suraengine.core.assets.gltf.GlbPrimitive
import com.suraengine.core.assets.gltf.GlbReader
import com.suraengine.core.math.Vec3
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Covers the v5 3D animation system: clip sampling, blending, state machines, the generated demo
 * GLB, the glTF → engine clip importer, CPU skinning, project asset round-trips and the two new
 * project templates.
 */
class Animation3DTest {

    private lateinit var tempRoot: Path

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("sura-anim3d-test")
    }

    @After
    fun tearDown() {
        tempRoot.toFile().deleteRecursively()
    }

    // ---- Clip sampling ------------------------------------------------------------------------

    private fun translationClip(): AnimationClip3D = AnimationClip3D(
        name = "Move",
        durationSeconds = 2f,
        loop = true,
        channels = listOf(
            NodeChannel3D(
                nodeName = "Hips",
                path = ChannelPath3D.TRANSLATION,
                times = floatArrayOf(0f, 2f),
                values = floatArrayOf(0f, 0f, 0f, 4f, 0f, 0f),
                interpolation = InterpMode3D.LINEAR,
            ),
        ),
    )

    @Test
    fun channelSamplesLinearlyBetweenKeys() {
        val clip = translationClip()
        assertEquals(0f, clip.sample(0f).node("Hips").translation.x, 0.0001f)
        assertEquals(2f, clip.sample(1f).node("Hips").translation.x, 0.0001f)
        assertEquals(3f, clip.sample(1.5f).node("Hips").translation.x, 0.0001f)
        // Looping wraps instead of clamping past the end.
        assertEquals(1f, clip.sample(2.5f).node("Hips").translation.x, 0.0001f)
    }

    @Test
    fun stepInterpolationHoldsPreviousKey() {
        val clip = AnimationClip3D(
            name = "Step",
            durationSeconds = 1f,
            channels = listOf(
                NodeChannel3D(
                    "Hips",
                    ChannelPath3D.SCALE,
                    floatArrayOf(0f, 0.5f, 1f),
                    floatArrayOf(1f, 1f, 1f, 2f, 2f, 2f, 3f, 3f, 3f),
                    InterpMode3D.STEP,
                ),
            ),
        )
        assertEquals(1f, clip.sample(0.49f).node("Hips").scale.x, 0.0001f)
        // STEP holds the previous key until the next key time is reached.
        assertEquals(2f, clip.sample(0.99f).node("Hips").scale.x, 0.0001f)
    }

    @Test
    fun cubicSplineUsesHermiteTangents() {
        val clip = AnimationClip3D(
            name = "Spline",
            durationSeconds = 1f,
            channels = listOf(
                NodeChannel3D(
                    nodeName = "Hips",
                    path = ChannelPath3D.TRANSLATION,
                    times = floatArrayOf(0f, 1f),
                    // (inTangent, value, outTangent) per key, 3 components each.
                    values = floatArrayOf(
                        0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f,
                        0f, 0f, 0f, 4f, 0f, 0f, 0f, 0f, 0f,
                    ),
                    interpolation = InterpMode3D.CUBICSPLINE,
                ),
            ),
        )
        // Hermite with v0=0, v1=4, out-tangent 1, in-tangent 0 at t=0.5 → 2.125
        assertEquals(2.125f, clip.sample(0.5f).node("Hips").translation.x, 0.001f)
    }

    @Test
    fun clipJsonRoundTrips() {
        val clip = translationClip()
        val restored = AnimationClip3D.fromJsonString(clip.toJsonString())
        assertEquals(clip.name, restored.name)
        assertEquals(clip.durationSeconds, restored.durationSeconds, 0.0001f)
        assertEquals(1, restored.channels.size)
        assertEquals("Hips", restored.channels[0].nodeName)
        // Duration 2s with loop=true: t=1 samples the middle of the ramp.
        assertEquals(2f, restored.sample(1f).node("Hips").translation.x, 0.0001f)
    }

    // ---- Blending -----------------------------------------------------------------------------

    @Test
    fun blendInterpolatesTranslationAndRotation() {
        val a = AnimationClip3D("A", 1f, channels = listOf(
            NodeChannel3D("Arm", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(0f, 0f, 0f)),
        )).sample(0f)
        val b = AnimationClip3D("B", 1f, channels = listOf(
            NodeChannel3D("Arm", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(10f, 0f, 0f)),
        )).sample(0f)
        val mid = Pose3DBlender.blend(a, b, 0.5f)
        assertEquals(5f, mid.node("Arm").translation.x, 0.0001f)
        val quarter = Pose3DBlender.blend(a, b, 0.25f)
        assertEquals(2.5f, quarter.node("Arm").translation.x, 0.0001f)
    }

    @Test
    fun maskKeepsOnlyRequestedBones() {
        val pose = AnimationClip3D("Clip", 1f, channels = listOf(
            NodeChannel3D("Spine", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(1f, 2f, 3f)),
            NodeChannel3D("Leg", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(4f, 5f, 6f)),
        )).sample(0f)
        val masked = Pose3DBlender.mask(pose, setOf("Spine"))
        assertNotNull(masked.nodes["Spine"])
        assertNull(masked.nodes["Leg"])
    }

    // ---- State machine ------------------------------------------------------------------------

    @Test
    fun stateMachineCrossFadesOnSpeedParameter() {
        val idle = AnimationClip3D("idle", 1f, channels = listOf(
            NodeChannel3D("Root", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(0f, 0f, 0f)),
        ))
        val walk = AnimationClip3D("walk", 1f, channels = listOf(
            NodeChannel3D("Root", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(5f, 0f, 0f)),
        ))
        val run = AnimationClip3D("run", 1f, channels = listOf(
            NodeChannel3D("Root", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(9f, 0f, 0f)),
        ))
        val machine = AnimationStateMachine.locomotion(idle, walk, run)
        assertEquals("idle", machine.currentStateName)
        assertEquals(0f, machine.update(0.05f).node("Root").translation.x, 0.001f)

        // Idle → walk once the speed parameter rises, then walk → run above 0.55.
        machine.setParameter("speed", 2f)
        machine.update(0.1f)
        assertTrue("idle → walk transition should start", machine.isTransitioning)
        // Hold below the 0.55 run threshold while the cross-fade completes.
        machine.setParameter("speed", 0.3f)
        val pose = advanceUntil(machine, "walk")
        assertEquals("walk", machine.currentStateName)
        assertEquals(5f, pose.node("Root").translation.x, 0.001f)

        machine.setParameter("speed", 3f)
        val runPose = advanceUntil(machine, "run")
        assertEquals("run", machine.currentStateName)
        assertEquals(9f, runPose.node("Root").translation.x, 0.001f)

        machine.setParameter("speed", 0f)
        advanceUntil(machine, "idle")
        assertEquals("idle", machine.currentStateName)
        assertFalse(machine.isTransitioning)
    }

    /** Advances a machine in 50 ms steps until [expected] is the active state (3 s timeout). */
    private fun advanceUntil(machine: AnimationStateMachine, expected: String): com.suraengine.core.animation3d.Pose3D {
        var pose = machine.update(0.05f)
        var elapsed = 0.05f
        while (machine.currentStateName != expected && elapsed < 3f) {
            pose = machine.update(0.05f)
            elapsed += 0.05f
        }
        // Let any in-flight cross-fade settle so the returned pose is pure [expected].
        var settle = 0f
        while (machine.isTransitioning && settle < 1f) {
            pose = machine.update(0.05f)
            settle += 0.05f
        }
        return pose
    }

    @Test
    fun stateMachineReportsClipEvents() {
        val clip = AnimationClip3D(
            name = "Jump",
            durationSeconds = 1f,
            loop = false,
            channels = listOf(NodeChannel3D("Root", ChannelPath3D.TRANSLATION, floatArrayOf(0f), floatArrayOf(0f, 0f, 0f))),
            events = listOf(com.suraengine.core.animation3d.AnimationEvent3D(0.2f, "footstep")),
        )
        val machine = AnimationStateMachine(listOf(AnimationState3D("jump", clip)), emptyList(), "jump")
        machine.update(0.1f)
        assertTrue(machine.consumeEvents().isEmpty())
        machine.update(0.15f)
        assertEquals(listOf("footstep"), machine.consumeEvents().map { it.name })
    }

    @Test
    fun stateMachineStoreRoundTrips() {
        val idle = AnimationClip3D("idle", 1f, channels = listOf(
            NodeChannel3D("Root", ChannelPath3D.SCALE, floatArrayOf(0f), floatArrayOf(1f, 1f, 1f)),
        ))
        val walk = AnimationClip3D("walk", 1f, channels = listOf(
            NodeChannel3D("Root", ChannelPath3D.SCALE, floatArrayOf(0f), floatArrayOf(2f, 2f, 2f)),
        ))
        val machine = AnimationStateMachine(
            states = listOf(AnimationState3D("idle", idle), AnimationState3D("walk", walk)),
            transitions = listOf(AnimationTransition3D("idle", "walk", 0.2f, parameter = "speed", minValue = 0.2f)),
            defaultState = "idle",
        )
        val file = tempRoot.resolve("test.states.json")
        AnimationStateMachineStore.save(file, machine)
        assertTrue(Files.exists(file))

        val loaded = AnimationStateMachineStore.loadReport(file, listOf(idle, walk))
        val restored = loaded.machine
        assertNotNull("state machine failed to load: ${loaded.warnings}", restored)
        assertEquals("idle", restored!!.currentStateName)
        assertEquals(2, restored.states.size)
        assertEquals(1, restored.transitions.size)
        assertEquals("speed", restored.transitions[0].parameter)
    }

    // ---- Generated demo GLB + importer ---------------------------------------------------------

    @Test
    fun demoGlbParsesWithRigAndClips() {
        val asset = GlbReader.read(DemoGlbFactory.buildBytes(), DemoGlbFactory.FILE_NAME)
        assertTrue("expected nodes", asset.nodes.size >= 7)
        assertEquals(2, asset.animations.size)
        assertEquals(DemoGlbFactory.CLIP_NAMES, asset.animations.map { it.displayName })
        assertTrue(asset.meshes.isNotEmpty())
        assertTrue(asset.errorCount == 0)
        val wave = asset.animations.first { it.name == "Wave" }
        assertTrue("Wave clip should have channels", wave.channels.size >= 2)
        assertTrue(wave.durationSeconds > 1f)
    }

    @Test
    fun importerConvertsDemoGlbToEngineClips() {
        val asset = GlbReader.read(DemoGlbFactory.buildBytes(), DemoGlbFactory.FILE_NAME)
        val result = Animation3DImporter.import(asset, namePrefix = "warden_")
        assertEquals(2, result.clips.size)
        assertEquals(listOf("warden_Idle", "warden_Wave"), result.clips.map { it.name })
        assertNotNull(result.skeleton)
        val idle = result.clips.first()
        assertTrue(idle.trackNodeNames.any { it.contains("Arm_L") })
        assertTrue(idle.trackNodeNames.any { it.contains("Arm_R") })
        assertTrue("animation import report should be ok", result.report.ok)
        assertEquals(6, result.report.channelsImported)
        assertEquals(0, result.report.channelsDropped)
        // The arm pose actually changes over time.
        val q0 = idle.sample(0f).node("Arm_L_Pivot").rotationZ
        val q1 = idle.sample(0.7f).node("Arm_L_Pivot").rotationZ
        assertTrue("arm should rotate", kotlin.math.abs(q0 - q1) > 0.01f)
    }

    @Test
    fun skeletonPoseEvaluatorBuildsWorldPalette() {
        val skeleton = Skeleton3D(
            "rig",
            listOf(
                com.suraengine.core.animation3d.Bone3D("Root", -1, floatArrayOf(0f, 0f, 0f)),
                com.suraengine.core.animation3d.Bone3D("Child", 0, floatArrayOf(0f, 2f, 0f)),
            ),
        )
        val evaluator = SkeletonPoseEvaluator(skeleton)
        val restPose = skeleton.restPose()
        val palette = evaluator.evaluate(restPose)
        assertEquals(2, palette.size)
        val childWorld = evaluator.worldMatrix(1)
        assertEquals(2f, childWorld[13], 0.0001f)
        // A bind-space point at the child's bind position stays put in the rest pose.
        assertEquals(2f, Mat4f.transformPoint(palette[1], 0f, 2f, 0f)[1], 0.0001f)
        // Rotating the root 90° about Z swings the child from +Y to -X.
        val rotated = skeleton.restPose()
        rotated.node("Root").setQuat(0f, 0f, kotlin.math.sin(0.7853982f), kotlin.math.cos(0.7853982f))
        evaluator.evaluate(rotated)
        val head = evaluator.boneHeadPosition(1)
        assertTrue("child should swing towards -X, was $head", head.x < -1.5f)
    }

    @Test
    fun cpuSkinnerMovesVertexWithPalette() {
        val primitive = GlbPrimitive(
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            joints = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            weights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
            indices = intArrayOf(0, 1, 2),
        )
        val skeleton = Skeleton3D("rig", listOf(com.suraengine.core.animation3d.Bone3D("Root", -1)))
        val evaluator = SkeletonPoseEvaluator(skeleton)
        val pose = skeleton.restPose()
        pose.node("Root").translation = Vec3(0f, 3f, 0f)
        val palette = evaluator.evaluate(pose)
        val skinned = CpuSkinner.skin(primitive, palette)
        assertEquals(3, skinned.vertexCount)
        assertEquals(3f, skinned.positions[1], 0.0001f)
        assertEquals(3f, skinned.positions[4], 0.0001f)
    }

    @Test
    fun rootMotionExtractionMeasuresDisplacement() {
        val clip = translationClip()
        val delta = RootMotion3D.delta(clip, "Hips", 0f, 1f)
        assertEquals(2f, delta.x, 0.0001f)
        assertEquals(4f, RootMotion3D.totalDistance(clip, "Hips"), 0.0001f)
    }

    // ---- Project asset library ----------------------------------------------------------------

    @Test
    fun libraryWritesClipsAndReloadsThem() {
        val asset = GlbReader.read(DemoGlbFactory.buildBytes(), DemoGlbFactory.FILE_NAME)
        val library = AnimationLibrary3D()
        val result = library.importFromModel(tempRoot, asset, prefix = DemoGlbFactory.MODEL_NAME)
        assertEquals(2, result.clips.size)
        assertEquals(2, library.size)

        val manifest = tempRoot.resolve(AnimationLibrary3D.DEFAULT_FOLDER)
            .resolve(AnimationLibrary3D.MANIFEST_NAME)
        assertTrue("manifest must exist", Files.exists(manifest))
        for (clipAsset in library.assets) {
            assertTrue("clip file missing: ${clipAsset.relativePath}", Files.exists(tempRoot.resolve(clipAsset.relativePath)))
        }

        val reloaded = AnimationLibrary3D()
        val problems = mutableListOf<String>()
        reloaded.loadFromProject(tempRoot, problems)
        assertTrue("reload problems: $problems", problems.isEmpty())
        assertEquals(2, reloaded.size)
        assertTrue(reloaded.names.any { it.endsWith("Idle") })
        assertTrue(reloaded.names.any { it.endsWith("Wave") })
        val idle = reloaded.assets.first { it.name.endsWith("Idle") }.clip
        assertTrue(idle.channels.isNotEmpty())
    }

    @Test
    fun glbImportWritesAnimationClipAssets() {
        val result = com.suraengine.core.assets.gltf.GlbImporter.import(
            tempRoot,
            DemoGlbFactory.FILE_NAME,
            DemoGlbFactory.buildBytes(),
        )
        assertEquals(2, result.animationClipPaths.size)
        result.animationClipPaths.forEach { path ->
            assertTrue("missing imported clip $path", Files.exists(tempRoot.resolve(path)))
        }
        assertTrue(result.manifest.animationsImported)
        assertTrue(result.report().contains("animation clip"))
    }

    // ---- Templates ----------------------------------------------------------------------------

    @Test
    fun neonRunnerTemplateShipsAnimatedRunner() {
        val manager = ProjectManager(tempRoot)
        val (project, scene) = manager.createProject("NeonRunnerCheck", ProjectTemplate.NEON_RUNNER_2D)
        val runner = scene.objects.values.firstOrNull { it.name == "Runner" }
        assertNotNull("Runner object missing", runner)
        val animator = runner!!.getComponent<com.suraengine.core.components.AnimatorComponent>()
        assertNotNull("Runner needs a 2D AnimatorComponent", animator)
        assertTrue("Runner clip asset missing", Files.exists(project.rootDir.resolve(animator!!.animationClipPath)))
        assertTrue(
            "Runner script missing",
            Files.exists(project.rootDir.resolve(runner.getComponent<com.suraengine.core.components.ScriptComponent>()!!.scriptAssetPath)),
        )
        assertTrue(scene.objects.values.any { it.name == "Ground" })
    }

    @Test
    fun crystalValleyTemplateImportsClipsAndWiresAnimator() {
        val manager = ProjectManager(tempRoot)
        val (project, scene) = manager.createProject("CrystalValleyCheck", ProjectTemplate.CRYSTAL_VALLEY_3D)
        val warden = scene.objects.values.firstOrNull { it.name == "Warden" }
        assertNotNull("Warden object missing", warden)
        val mesh = warden!!.getComponent<com.suraengine.core.components.MeshRendererComponent>()
        assertNotNull(mesh)
        assertTrue("Warden must use the imported GLB", mesh!!.modelAssetPath.endsWith(".glb"))
        assertTrue(Files.exists(project.rootDir.resolve(mesh.modelAssetPath)))

        val animator = warden.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()
        assertNotNull("Warden needs a SkeletalAnimatorComponent", animator)
        assertEquals("two clips should be imported", 2, animator!!.clipPaths.size)
        animator.clipPaths.forEach { path ->
            assertTrue("missing 3D clip $path", Files.exists(project.rootDir.resolve(path)))
        }
        assertEquals("warden_robot_Idle", animator.defaultClip)
        assertTrue(scene.objects.values.count { it.name.startsWith("Crystal_") } == 6)
        assertTrue(scene.objects.values.any { it.name == "Moonlight" })
    }

    @Test
    fun sceneRoundTripsSkeletalAnimatorFields() {
        val manager = ProjectManager(tempRoot)
        val (project, scene) = manager.createProject("AnimatorSaveCheck", ProjectTemplate.CRYSTAL_VALLEY_3D)
        val warden = scene.objects.values.first { it.name == "Warden" }
        val animator = warden.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()!!
        animator.crossFadeSeconds = 0.4f
        animator.applyRootMotion = true
        manager.saveScene(project, scene)

        val (_, reopened) = manager.openProject(project.rootDir)
        val reopenedWarden = reopened.objects.values.first { it.name == "Warden" }
        val reopenedAnimator = reopenedWarden.getComponent<com.suraengine.core.components.SkeletalAnimatorComponent>()
        assertNotNull(reopenedAnimator)
        assertEquals(2, reopenedAnimator!!.clipPaths.size)
        assertEquals(0.4f, reopenedAnimator.crossFadeSeconds, 0.0001f)
        assertTrue(reopenedAnimator.applyRootMotion)
        assertEquals("warden_robot_Idle", reopenedAnimator.defaultClip)
        assertFalse(reopenedAnimator.clipPaths.any { it.isBlank() })
    }
}
