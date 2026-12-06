package com.suraengine.core.animation3d

/**
 * A node of the engine skeleton (one bone / joint). [parentIndex] is -1 for roots.
 */
data class Bone3D(
    val name: String,
    val parentIndex: Int,
    val restTranslation: FloatArray = floatArrayOf(0f, 0f, 0f),
    val restRotation: FloatArray = floatArrayOf(0f, 0f, 0f, 1f),
    val restScale: FloatArray = floatArrayOf(1f, 1f, 1f),
) {
    val isRoot: Boolean get() = parentIndex < 0
}

/**
 * Engine skeleton: bones in parent-before-child order plus the inverse bind pose (16 floats per bone
 * when imported from glTF). Used for retargeting and for the CPU skinner.
 */
class Skeleton3D(
    val name: String,
    val bones: List<Bone3D>,
    val inverseBindMatrices: FloatArray? = null,
) {
    private val indexByName: Map<String, Int> =
        bones.mapIndexed { index, bone -> normalizeName(bone.name) to index }.toMap()

    val boneCount: Int get() = bones.size
    val rootCount: Int get() = bones.count { it.isRoot }

    fun indexOf(nodeName: String): Int = indexByName[normalizeName(nodeName)] ?: -1

    fun bone(nodeName: String): Bone3D? = indexOf(nodeName).takeIf { it >= 0 }?.let { bones[it] }

    fun childrenOf(index: Int): List<Int> = bones.indices.filter { bones[it].parentIndex == index }

    fun hierarchyDepth(index: Int): Int {
        var depth = 0
        var current = index
        while (current >= 0 && depth < bones.size) {
            current = bones[current].parentIndex
            depth++
        }
        return depth
    }

    /** Rest pose of the whole skeleton. */
    fun restPose(): Pose3D {
        val pose = Pose3D()
        for (bone in bones) {
            val node = pose.node(bone.name)
            node.translation = com.suraengine.core.math.Vec3(
                bone.restTranslation[0], bone.restTranslation[1], bone.restTranslation[2],
            )
            node.setQuat(bone.restRotation[0], bone.restRotation[1], bone.restRotation[2], bone.restRotation[3])
            node.scale = com.suraengine.core.math.Vec3(bone.restScale[0], bone.restScale[1], bone.restScale[2])
        }
        return pose
    }

    companion object {
        /**
         * Blender/Mixamo/3ds Max exports decorate bone names (`mixamorig:Hips`, `Armature|Spine`,
         * `Bip01 L Thigh`). Normalising lets clips bind across tools.
         */
        fun normalizeName(raw: String): String {
            var name = raw.substringAfterLast('|')
            name = name.substringAfterLast(':')
            name = name.replace('_', ' ').replace('.', ' ')
            return name.trim().lowercase()
        }
    }
}

/**
 * Maps an imported clip onto a target skeleton by (normalised) bone names, with optional manual
 * overrides and a prefix to strip.
 */
class AnimationRetargeter(
    val overrides: Map<String, String> = emptyMap(),
    val prefixToStrip: String = "",
) {
    /** Returns a copy of [clip] whose node names match [skeleton], or a list of unmatched bones. */
    fun retarget(clip: AnimationClip3D, skeleton: Skeleton3D): RetargetResult {
        val channels = mutableListOf<NodeChannel3D>()
        val unmatched = linkedSetOf<String>()
        for (channel in clip.channels) {
            val source = stripPrefix(channel.nodeName)
            val override = overrides[channel.nodeName] ?: overrides[source]
            val targetName = override ?: skeleton.bone(source)?.name
            if (targetName == null) {
                unmatched.add(channel.nodeName)
                continue
            }
            channels.add(
                NodeChannel3D(
                    nodeName = targetName,
                    path = channel.path,
                    times = channel.times.copyOf(),
                    values = channel.values.copyOf(),
                    interpolation = channel.interpolation,
                ),
            )
        }
        val bound = channels.map { Skeleton3D.normalizeName(it.nodeName) }.toSet()
        for (bone in skeleton.bones) {
            if (Skeleton3D.normalizeName(bone.name) !in bound) unmatched.add(bone.name)
        }
        return RetargetResult(
            clip = clip.copy(channels = channels, name = clip.name, source = "retargeted"),
            unmatchedBones = unmatched.toList(),
            boundChannels = channels.size,
        )
    }

    private fun stripPrefix(name: String): String =
        if (prefixToStrip.isNotEmpty() && name.startsWith(prefixToStrip)) name.removePrefix(prefixToStrip) else name

    data class RetargetResult(
        val clip: AnimationClip3D,
        val unmatchedBones: List<String>,
        val boundChannels: Int,
    ) {
        val fullyBound: Boolean get() = unmatchedBones.isEmpty()
    }
}

/**
 * A named animation state with speed, loop mode and an optional playback offset (useful for
 * randomised idle variations).
 */
data class AnimationState3D(
    val name: String,
    val clip: AnimationClip3D,
    val speed: Float = 1f,
    val loop: Boolean = clip.loop,
    val startOffset: Float = 0f,
) {
    val duration: Float get() = clip.durationSeconds
}

/**
 * Transition between two states. [parameter] refers to a float/bool parameter; when null the
 * transition is available any time (use [hasExitTime] to gate it on clip progress).
 */
data class AnimationTransition3D(
    val from: String,
    val to: String,
    val duration: Float = 0.25f,
    val parameter: String? = null,
    val minValue: Float = Float.NEGATIVE_INFINITY,
    val maxValue: Float = Float.MAX_VALUE,
    val hasExitTime: Boolean = false,
    val exitTime: Float = 0.85f,
    val interruptible: Boolean = true,
)

/**
 * A compact, deterministic animation state machine with cross-fades, additive layers and events.
 *
 * The machine is pure logic: feed it `dt` and parameter values, get a blended [Pose3D] back.
 */
class AnimationStateMachine(
    states: List<AnimationState3D>,
    val transitions: List<AnimationTransition3D> = emptyList(),
    defaultState: String? = null,
) {
    private val stateByName: LinkedHashMap<String, AnimationState3D> = LinkedHashMap()
    private val transitionsByFrom: Map<String, List<AnimationTransition3D>>
    val parameters: MutableMap<String, Float> = LinkedHashMap()

    /** State the machine starts in (serialised as the clip graph's entry point). */
    val defaultStateName: String = defaultState ?: states.firstOrNull()?.name.orEmpty()

    var currentStateName: String = defaultStateName
        private set
    var targetStateName: String? = null
        private set
    var blendWeight: Float = 1f
        private set
    var speedMultiplier: Float = 1f
    var paused: Boolean = false

    private var currentTime = 0f
    private var targetTime = 0f
    private var transitionDuration = 0.25f
    private var currentTransition: AnimationTransition3D? = null
    private val firedEvents = mutableListOf<AnimationEvent3D>()

    init {
        states.forEach { stateByName[it.name] = it }
        transitionsByFrom = this.transitions.groupBy { it.from }
        if (currentStateName.isNotBlank()) {
            val state = stateByName[currentStateName]
            if (state != null) currentTime = state.startOffset
        }
    }

    val states: List<AnimationState3D> get() = stateByName.values.toList()

    val currentState: AnimationState3D? get() = stateByName[currentStateName]

    val isTransitioning: Boolean get() = targetStateName != null

    val activeTransition: AnimationTransition3D? get() = currentTransition

    fun state(name: String): AnimationState3D? = stateByName[name]

    fun setParameter(name: String, value: Float) {
        parameters[name] = value
    }

    fun trigger(name: String) {
        parameters[name] = 1f
    }

    fun resetParameter(name: String) {
        parameters[name] = 0f
    }

    /** Forces a state. */
    fun play(name: String) {
        val state = stateByName[name] ?: return
        currentStateName = name
        targetStateName = null
        blendWeight = 1f
        currentTime = state.startOffset
        currentTransition = null
    }

    /** Fires events whose time falls in the window sampled this update (cleared on read). */
    fun consumeEvents(): List<AnimationEvent3D> {
        val out = firedEvents.toList()
        firedEvents.clear()
        return out
    }

    fun update(dt: Float): Pose3D {
        val step = if (paused) 0f else dt * speedMultiplier
        val current = currentState ?: return Pose3D()

        val windowStart = currentTime
        currentTime = advance(current, currentTime, step)
        firedEvents += current.clip.eventsBetween(windowStart, currentTime)

        // ---- Evaluate transitions ------------------------------------------------
        if (targetStateName == null) {
            val next = pickTransition(current)
            if (next != null) {
                val toState = stateByName[next.to]
                if (toState != null) {
                    targetStateName = next.to
                    targetTime = toState.startOffset
                    transitionDuration = next.duration.coerceAtLeast(0.0001f)
                    blendWeight = 0f
                    currentTransition = next
                }
            }
            return current.clip.sample(currentTime)
        }

        val target = stateByName[targetStateName!!] ?: return current.clip.sample(currentTime)
        targetTime = advance(target, targetTime, step)
        blendWeight = (blendWeight + step / transitionDuration).coerceIn(0f, 1f)

        val poseA = current.clip.sample(currentTime)
        val poseB = target.clip.sample(targetTime)
        val blended = Pose3DBlender.blend(poseA, poseB, blendWeight)

        if (blendWeight >= 1f) {
            currentStateName = target.name
            currentTime = targetTime
            targetStateName = null
            currentTransition = null
            blendWeight = 1f
        }
        return blended
    }

    private fun advance(state: AnimationState3D, time: Float, step: Float): Float {
        val duration = state.duration
        if (duration <= 0f) return 0f
        val next = time + step * state.speed
        return if (state.loop) ((next % duration) + duration) % duration else next.coerceIn(0f, duration)
    }

    private fun pickTransition(current: AnimationState3D): AnimationTransition3D? {
        val candidates = transitionsByFrom[current.name] ?: return null
        for (transition in candidates) {
            val param = transition.parameter
            if (param != null) {
                val value = parameters[param] ?: 0f
                if (value < transition.minValue || value > transition.maxValue) continue
            }
            if (transition.hasExitTime && current.duration > 0f) {
                val progress = currentTime / current.duration
                if (progress < transition.exitTime) continue
            }
            if (transition.to == current.name) continue
            return transition
        }
        return null
    }

    companion object {
        /** Convenience: build a locomotion machine (idle/walk/run) driven by a `speed` parameter. */
        fun locomotion(idle: AnimationClip3D, walk: AnimationClip3D, run: AnimationClip3D): AnimationStateMachine {
            val machine = AnimationStateMachine(
                states = listOf(
                    AnimationState3D("idle", idle),
                    AnimationState3D("walk", walk),
                    AnimationState3D("run", run),
                ),
                transitions = listOf(
                    AnimationTransition3D("idle", "walk", duration = 0.2f, parameter = "speed", minValue = 0.15f),
                    AnimationTransition3D("walk", "run", duration = 0.18f, parameter = "speed", minValue = 0.55f),
                    AnimationTransition3D("run", "walk", duration = 0.2f, parameter = "speed", maxValue = 0.54f),
                    AnimationTransition3D("run", "idle", duration = 0.25f, parameter = "speed", maxValue = 0.14f),
                    AnimationTransition3D("walk", "idle", duration = 0.25f, parameter = "speed", maxValue = 0.14f),
                ),
                defaultState = "idle",
            )
            machine.setParameter("speed", 0f)
            return machine
        }
    }
}
