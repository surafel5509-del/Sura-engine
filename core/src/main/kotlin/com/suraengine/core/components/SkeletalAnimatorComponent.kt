package com.suraengine.core.components

import com.suraengine.core.animation3d.AnimationClip3D

/**
 * Drives a **3D skeletal animation rig** on a `MeshRendererComponent(CUSTOM_MODEL)` object.
 *
 * The 2D/timeline [AnimatorComponent] animates the object's own transform. This component animates
 * the *bones of the imported model* instead: it owns a list of clip assets
 * (`Assets/Animations3D/<name>.suraanim3d.json`), an optional state machine
 * (`Assets/Animations3D/<name>.states.json`), cross-fade timing and root-motion settings.
 *
 * Playback happens in the viewport (edit mode preview) and in PLAY mode through
 * `Animation3DPlayer`, which writes the sampled node TRS onto the libGDX model instance.
 */
data class SkeletalAnimatorComponent(
    /** Project-relative `.suraanim3d.json` clip assets owned by this rig. */
    var clipPaths: List<String> = emptyList(),
    /** Clip played on awake / when no state machine is set. */
    var defaultClip: String = "",
    var speed: Float = 1f,
    var loop: Boolean = true,
    var playOnAwake: Boolean = true,
    var isPlaying: Boolean = true,
    /** Seconds spent cross-fading into a newly requested clip. 0 = hard cut. */
    var crossFadeSeconds: Float = 0.25f,
    /** Optional state machine asset; when set the animator evaluates transitions. */
    var stateMachinePath: String = "",
    /** Move this game object by the root bone's animated translation. */
    var applyRootMotion: Boolean = false,
    /** Bone (glTF node name) that carries locomotion motion for [applyRootMotion]. */
    var rootMotionBone: String = "Hips",
    /** Multiplier applied to the measured horizontal speed before it feeds `speed`. */
    var locomotionSpeedScale: Float = 1f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): SkeletalAnimatorComponent {
        val result = copy()
        result.clipPaths = ArrayList(clipPaths)
        return result
    }

    val hasClips: Boolean get() = clipPaths.any { it.isNotBlank() }

    /** Resolves [name] against the clip names embedded in [clips] (`Idle` matches `rig_Idle`). */
    fun resolveClipName(name: String, clips: List<AnimationClip3D>): String? {
        if (clips.any { it.name == name }) return name
        val normalized = name.trim().lowercase()
        return clips.firstOrNull { clip ->
            val clipName = clip.name.lowercase()
            clipName == normalized ||
                clipName.substringAfterLast('_') == normalized ||
                clipName.substringAfterLast('/') == normalized
        }?.name
    }

    /** All clip paths, de-duplicated and without blanks. */
    fun validClipPaths(): List<String> = clipPaths.filter { it.isNotBlank() }.distinct()

    companion object {
        const val TYPE_ID = "SkeletalAnimator"
    }
}
