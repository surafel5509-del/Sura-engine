package com.suraengine.runtime.gdx.assets

import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.model.Node
import com.suraengine.core.animation3d.AnimationClip3D
import com.suraengine.core.animation3d.AnimationEvent3D
import com.suraengine.core.animation3d.AnimationState3D
import com.suraengine.core.animation3d.AnimationStateMachine
import com.suraengine.core.animation3d.AnimationTransition3D
import com.suraengine.core.animation3d.NodePose
import com.suraengine.core.animation3d.Pose3D
import com.suraengine.core.animation3d.Pose3DBlender
import com.suraengine.core.animation3d.RootMotion3D
import com.suraengine.core.animation3d.Skeleton3D

/**
 * Plays engine [AnimationClip3D]s on a libGDX [ModelInstance].
 *
 * Unlike the raw glTF player (which blindly loops the first clip in the file), this player is driven
 * by [AnimatorComponent][com.suraengine.core.components.AnimatorComponent]: it can cross-fade
 * between named clips, evaluate a state machine, expose bone lookups and extract root motion.
 *
 * Every frame the sampled pose is written onto the model's nodes and `calculateTransforms()` is
 * called so libGDX recomputes the world transforms that the skinning shader consumes — the same
 * path libGDX's own `AnimationController` uses, so CPU and GPU skinning both move.
 */
class Animation3DPlayer(
    clips: List<AnimationClip3D>,
    private val instance: ModelInstance,
    stateMachine: AnimationStateMachine? = null,
) {
    val clipNames: List<String> = clips.map { it.name }
    private val clipByName: Map<String, AnimationClip3D> = clips.associateBy { it.name }

    /** Optional state machine; when null a single clip loops. */
    var machine: AnimationStateMachine? = stateMachine
        private set

    /** Current clip (when no state machine is driving the player). */
    var currentClip: AnimationClip3D? = clips.firstOrNull()
        private set

    var speed: Float = 1f
    var loop: Boolean = true
    var playing: Boolean = false
        private set

    /** Time inside [currentClip] (seconds); advanced by [update]. */
    var timeSeconds: Float = 0f
        private set

    /** Root motion accumulated since the last [consumeRootMotion] call, in model space. */
    private var pendingRootMotionX = 0f
    private var pendingRootMotionZ = 0f
    private var rootMotionBone: String = "Hips"

    private var fadeFrom: Pose3D? = null
    private var fadeTime = 0f
    private var fadeDuration = 0f
    private val eventsThisFrame = mutableListOf<AnimationEvent3D>()
    private var lastPose = Pose3D()

    /**
     * Node lookup: normalised name plus the name with the importer's `_<index>` suffix removed
     * (the GLB builder names nodes `Arm_L_Pivot_3`, clips reference `Arm_L_Pivot`).
     */
    private val nodeByName: Map<String, Node> = buildMap {
        val nodes = instance.model.nodes
        for (i in 0 until nodes.size) {
            val node = nodes.get(i)
            // libGDX nodes only carry an id (the GLB builder writes the node's display name).
            for (raw in listOfNotNull(node.id)) {
                val normalized = Skeleton3D.normalizeName(raw)
                putIfAbsent(normalized, node)
                putIfAbsent(normalized.replace(Regex("\\s+\\d+$"), ""), node)
            }
        }
    }

    val boneNames: Set<String> get() = nodeByName.keys

    init {
        // Fill in missing pose entries from the model's rest pose so partial clips are safe.
        val rest = Pose3D()
        for ((name, node) in nodeByName) {
            val pose = rest.node(name)
            pose.translation = com.suraengine.core.math.Vec3(node.translation.x, node.translation.y, node.translation.z)
            pose.setQuat(node.rotation.x, node.rotation.y, node.rotation.z, node.rotation.w)
            pose.scale = com.suraengine.core.math.Vec3(node.scale.x, node.scale.y, node.scale.z)
        }
        lastPose = rest
    }

    /** Resolves a clip by exact name, then by suffix (`Idle` → `warden_robot_Idle`). */
    fun resolveClipName(name: String): String? {
        if (clipByName.containsKey(name)) return name
        val normalized = Skeleton3D.normalizeName(name)
        return clipByName.keys.firstOrNull { key ->
            val keyNorm = Skeleton3D.normalizeName(key)
            keyNorm == normalized || keyNorm.substringAfterLast(' ').equals(normalized, ignoreCase = true)
        }
    }

    fun hasClip(name: String): Boolean = resolveClipName(name) != null

    /** Starts a clip by name (cross-fading if a fade duration is configured). */
    fun play(name: String, fadeSeconds: Float = 0f): Boolean {
        val resolved = resolveClipName(name) ?: return false
        val clip = clipByName[resolved] ?: return false
        if (fadeSeconds > 0f && currentClip != null && playing) {
            fadeFrom = lastPose.copyOf()
            fadeDuration = fadeSeconds
            fadeTime = 0f
        }
        currentClip = clip
        machine = null
        timeSeconds = 0f
        playing = true
        return true
    }

    fun playIndex(index: Int, fadeSeconds: Float = 0f): Boolean =
        clipNames.getOrNull(index)?.let { play(it, fadeSeconds) } ?: false

    fun pause() {
        playing = false
    }

    fun resume() {
        playing = true
    }

    fun stop() {
        playing = false
        timeSeconds = 0f
    }

    fun seek(seconds: Float) {
        timeSeconds = (currentClip?.durationSeconds ?: 0f).let { seconds.coerceIn(0f, it) }
    }

    /** Installs a state machine built by the editor or by the game template. */
    fun useStateMachine(machine: AnimationStateMachine) {
        this.machine = machine
        this.playing = true
    }

    fun setStateMachineParameter(name: String, value: Float) {
        machine?.setParameter(name, value)
    }

    fun setRootMotionBone(bone: String) {
        if (bone.isNotBlank()) rootMotionBone = bone
    }

    /** Returns the root-motion displacement accumulated since the previous call (model space). */
    fun consumeRootMotion(): Pair<Float, Float> {
        val out = pendingRootMotionX to pendingRootMotionZ
        pendingRootMotionX = 0f
        pendingRootMotionZ = 0f
        return out
    }

    /** Animation events (footstep, impact, …) that fired during the last [update]. */
    fun consumeEvents(): List<AnimationEvent3D> = eventsThisFrame.toList().also { eventsThisFrame.clear() }

    fun update(deltaSeconds: Float) {
        if (!playing || deltaSeconds <= 0f) return
        val step = deltaSeconds * speed
        val pose: Pose3D = machine?.let { state ->
            val sampled = state.update(step)
            eventsThisFrame += state.consumeEvents()
            sampled
        } ?: run {
            val clip = currentClip ?: return
            val duration = clip.durationSeconds
            val from = timeSeconds
            timeSeconds = if (duration <= 0f) 0f else if (loop) {
                ((timeSeconds + step) % duration + duration) % duration
            } else {
                (timeSeconds + step).coerceIn(0f, duration)
            }
            // Root motion: accumulate the root bone's horizontal displacement between samples.
            // Skipped across the loop wrap so a looping clip never teleports the object.
            if (timeSeconds > from) accumulateRootMotion(clip, from, timeSeconds)
            val sampled = clip.sample(timeSeconds)
            eventsThisFrame += clip.eventsBetween(from, timeSeconds)
            sampled
        }

        if (fadeFrom != null && fadeDuration > 0f) {
            fadeTime += deltaSeconds
            val alpha = (fadeTime / fadeDuration).coerceIn(0f, 1f)
            val blended = Pose3DBlender.blend(fadeFrom!!, pose, alpha)
            if (alpha >= 1f) fadeFrom = null
            applyPose(blended)
        } else {
            applyPose(pose)
        }
        lastPose = pose
    }

    private fun accumulateRootMotion(clip: AnimationClip3D, from: Float, to: Float) {
        val normalized = Skeleton3D.normalizeName(rootMotionBone)
        val bone = clip.channels.firstOrNull {
            it.path == com.suraengine.core.animation3d.ChannelPath3D.TRANSLATION &&
                Skeleton3D.normalizeName(it.nodeName) == normalized
        }?.nodeName ?: return
        val delta = RootMotion3D.delta(clip, bone, from, to)
        pendingRootMotionX += delta.x
        pendingRootMotionZ += delta.z
    }

    private fun applyPose(pose: Pose3D) {
        for ((name, nodePose) in pose.nodes) {
            val node = nodeByName[name] ?: continue
            writeNode(node, nodePose)
        }
        instance.calculateTransforms()
    }

    private fun writeNode(node: Node, pose: NodePose) {
        node.translation.set(pose.translation.x, pose.translation.y, pose.translation.z)
        node.rotation.set(pose.rotationX, pose.rotationY, pose.rotationZ, pose.rotationW)
        node.scale.set(pose.scale.x, pose.scale.y, pose.scale.z)
    }

    /** Snapshots the pose at the current clip time (used by the editor scrubber). */
    fun samplePoseAt(clipName: String, seconds: Float): Pose3D? {
        val clip = clipByName[clipName] ?: return null
        return clip.sample(seconds)
    }

    /** Applies a scrubbed pose immediately (editor preview without advancing time). */
    fun previewPose(clipName: String, seconds: Float): Boolean {
        val clip = clipByName[clipName] ?: return false
        currentClip = clip
        playing = false
        timeSeconds = seconds.coerceIn(0f, clip.durationSeconds)
        applyPose(clip.sample(timeSeconds))
        return true
    }

    companion object {
        /** Builds a locomotion machine (idle/walk/run) from clips named accordingly. */
        fun locomotionMachine(clips: List<AnimationClip3D>): AnimationStateMachine? {
            val idle = clips.firstOrNull { it.name.contains("idle", ignoreCase = true) }
            val walk = clips.firstOrNull { it.name.contains("walk", ignoreCase = true) }
            val run = clips.firstOrNull {
                it.name.contains("run", ignoreCase = true) || it.name.contains("jog", ignoreCase = true)
            }
            if (idle == null || walk == null || run == null) return null
            return AnimationStateMachine.locomotion(idle, walk, run)
        }

        /** Builds a simple cross-fade machine that can reach every clip by name. */
        fun freeformMachine(clips: List<AnimationClip3D>, defaultClip: String? = null): AnimationStateMachine {
            val states = clips.map { AnimationState3D(it.name, it) }
            val transitions = clips.map { clip ->
                AnimationTransition3D(
                    from = states.first().name,
                    to = clip.name,
                    duration = 0.25f,
                    parameter = "clip_${clip.name}",
                    minValue = 0.5f,
                    interruptible = false,
                )
            }
            return AnimationStateMachine(states, transitions, defaultClip ?: states.firstOrNull()?.name)
        }

        /** Total horizontal root motion of a clip on a bone (for movement-speed demos). */
        fun clipRootDistance(clip: AnimationClip3D, bone: String): Float =
            RootMotion3D.totalDistance(clip, bone)
    }
}
