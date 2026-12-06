package com.suraengine.core.animation

import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * SURA STUDIO v4.0 3D animation authoring helpers.
 *
 * The editor's 3D Animation window and the runtime both speak [AnimationClip], so everything here is
 * pure data manipulation that can be unit tested without libGDX or Android:
 *
 *  - [createTransformClip] builds an empty looping transform clip
 *  - [keyframeTransform] stamps all nine transform channels at a time (Unity's "Add Key")
 *  - [captureTransform] records the object's current pose at the playhead
 *  - [sampleTransform] evaluates the clip into a transform pose for live scrubbing
 *  - [summarize] renders the compact "9 tracks · 24 keys · 2.0 s" label
 */
object AnimationAuthoring {

    /** All transform channels used by the 3D animation editor, in timeline row order. */
    val TRANSFORM_CHANNELS: List<TrackTargetProperty> = listOf(
        TrackTargetProperty.POSITION_X,
        TrackTargetProperty.POSITION_Y,
        TrackTargetProperty.POSITION_Z,
        TrackTargetProperty.ROTATION_X,
        TrackTargetProperty.ROTATION_Y,
        TrackTargetProperty.ROTATION_Z,
        TrackTargetProperty.SCALE_X,
        TrackTargetProperty.SCALE_Y,
        TrackTargetProperty.SCALE_Z,
    )

    fun createTransformClip(
        name: String = "NewAnimation",
        durationSeconds: Float = 2f,
        loop: Boolean = true,
        sampleRateFps: Int = 30,
    ): AnimationClip = AnimationClip(
        name = name.ifBlank { "NewAnimation" },
        durationSeconds = durationSeconds.coerceIn(0.05f, 600f),
        sampleRateFps = sampleRateFps.coerceIn(1, 120),
        loop = loop,
    )

    fun keyframeProperty(
        clip: AnimationClip,
        property: TrackTargetProperty,
        timeSeconds: Float,
        value: Float,
        interpolation: InterpolationMode = InterpolationMode.LINEAR,
    ): AnimationClip {
        val t = timeSeconds.coerceIn(0f, clip.durationSeconds)
        clip.getOrCreateTrack(property).upsertKeyframe(t, value, interpolation)
        if (t > clip.durationSeconds) clip.durationSeconds = t
        return clip
    }

    /**
     * Stamps a keyframe for every supplied component at [timeSeconds]. Passing `null` for a
     * channel set means "leave that axis untouched".
     */
    fun keyframeTransform(
        clip: AnimationClip,
        timeSeconds: Float,
        position: Vec3? = null,
        rotationDegrees: Vec3? = null,
        scale: Vec3? = null,
        interpolation: InterpolationMode = InterpolationMode.LINEAR,
    ): AnimationClip {
        position?.let {
            keyframeProperty(clip, TrackTargetProperty.POSITION_X, timeSeconds, it.x, interpolation)
            keyframeProperty(clip, TrackTargetProperty.POSITION_Y, timeSeconds, it.y, interpolation)
            keyframeProperty(clip, TrackTargetProperty.POSITION_Z, timeSeconds, it.z, interpolation)
        }
        rotationDegrees?.let {
            keyframeProperty(clip, TrackTargetProperty.ROTATION_X, timeSeconds, it.x, interpolation)
            keyframeProperty(clip, TrackTargetProperty.ROTATION_Y, timeSeconds, it.y, interpolation)
            keyframeProperty(clip, TrackTargetProperty.ROTATION_Z, timeSeconds, it.z, interpolation)
        }
        scale?.let {
            keyframeProperty(clip, TrackTargetProperty.SCALE_X, timeSeconds, it.x, interpolation)
            keyframeProperty(clip, TrackTargetProperty.SCALE_Y, timeSeconds, it.y, interpolation)
            keyframeProperty(clip, TrackTargetProperty.SCALE_Z, timeSeconds, it.z, interpolation)
        }
        return clip
    }

    /** Records the object's current pose at the playhead. */
    fun captureTransform(
        clip: AnimationClip,
        timeSeconds: Float,
        gameObject: GameObject,
        interpolation: InterpolationMode = InterpolationMode.LINEAR,
    ): AnimationClip {
        val t = gameObject.transform
        return keyframeTransform(
            clip = clip,
            timeSeconds = timeSeconds,
            position = t.position,
            rotationDegrees = t.rotationEuler,
            scale = t.scale,
            interpolation = interpolation,
        )
    }

    /**
     * Evaluates the clip at [timeSeconds] and returns the resulting pose, falling back to the
     * supplied base pose for channels without any keyframes.
     */
    fun sampleTransform(
        clip: AnimationClip,
        timeSeconds: Float,
        basePosition: Vec3 = Vec3.ZERO,
        baseRotation: Vec3 = Vec3.ZERO,
        baseScale: Vec3 = Vec3(1f, 1f, 1f),
    ): SampledTransform {
        val values = clip.evaluateAt(timeSeconds.coerceIn(0f, clip.durationSeconds))
        fun v(property: TrackTargetProperty, fallback: Float): Float = values[property] ?: fallback
        return SampledTransform(
            position = Vec3(
                v(TrackTargetProperty.POSITION_X, basePosition.x),
                v(TrackTargetProperty.POSITION_Y, basePosition.y),
                v(TrackTargetProperty.POSITION_Z, basePosition.z),
            ),
            rotation = Vec3(
                v(TrackTargetProperty.ROTATION_X, baseRotation.x),
                v(TrackTargetProperty.ROTATION_Y, baseRotation.y),
                v(TrackTargetProperty.ROTATION_Z, baseRotation.z),
            ),
            scale = Vec3(
                v(TrackTargetProperty.SCALE_X, baseScale.x),
                v(TrackTargetProperty.SCALE_Y, baseScale.y),
                v(TrackTargetProperty.SCALE_Z, baseScale.z),
            ),
        )
    }

    /** Applies the sampled pose onto a live object (used by the editor's scrub preview). */
    fun applySample(gameObject: GameObject, sampled: SampledTransform) {
        gameObject.transform.position = sampled.position
        gameObject.transform.rotationEuler = sampled.rotation
        gameObject.transform.scale = sampled.scale
    }

    fun keyframeCount(clip: AnimationClip): Int = clip.tracks.sumOf { it.keyframes.size }

    /** Timeline row for a playhead position, clamped to the clip range. */
    fun timeFromFraction(clip: AnimationClip, fraction: Float): Float =
        (clip.durationSeconds * fraction.coerceIn(0f, 1f)).let { (it * 100f).roundToInt() / 100f }

    fun fractionOf(clip: AnimationClip, timeSeconds: Float): Float =
        if (clip.durationSeconds <= 0f) 0f else (timeSeconds / clip.durationSeconds).coerceIn(0f, 1f)

    /** Nearest existing keyframe time on the clip, or null when nothing is close enough. */
    fun nearestKeyframeTime(clip: AnimationClip, timeSeconds: Float, tolerance: Float = 0.08f): Float? {
        var best: Float? = null
        var bestDelta = Float.MAX_VALUE
        for (track in clip.tracks) {
            for (kf in track.keyframes) {
                val d = abs(kf.timeSeconds - timeSeconds)
                if (d < bestDelta) {
                    bestDelta = d
                    best = kf.timeSeconds
                }
            }
        }
        return if (bestDelta <= tolerance) best else null
    }

    fun summarize(clip: AnimationClip): String {
        val tracks = clip.tracks.count { it.keyframes.isNotEmpty() }
        val keys = keyframeCount(clip)
        val loopLabel = if (clip.loop) " · loop" else ""
        return "$tracks tracks · $keys keys · ${"%.2f".format(clip.durationSeconds)} s$loopLabel"
    }

    /** Deterministic default file path for a clip authored in the editor. */
    fun clipAssetPath(clipName: String): String {
        val safe = clipName.trim().ifBlank { "NewAnimation" }
            .replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        return "Assets/Animations/$safe.suraanim.json"
    }
}

/** Pose evaluated from a clip at a specific time. */
data class SampledTransform(
    val position: Vec3,
    val rotation: Vec3,
    val scale: Vec3,
)
