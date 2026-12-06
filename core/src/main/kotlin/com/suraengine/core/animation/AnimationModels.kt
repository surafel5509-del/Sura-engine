package com.suraengine.core.animation

import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.math.MathUtil
import com.suraengine.core.scene.GameObject
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue

enum class TrackTargetProperty {
    POSITION_X,
    POSITION_Y,
    POSITION_Z,
    ROTATION_X,
    ROTATION_Y,
    ROTATION_Z,
    SCALE_X,
    SCALE_Y,
    SCALE_Z,
    SPRITE_FRAME,
}

enum class InterpolationMode {
    LINEAR,
    STEP,
    EASE_IN_OUT,
}

data class Keyframe(
    var timeSeconds: Float,
    var value: Float,
    var interpolation: InterpolationMode = InterpolationMode.LINEAR,
)

data class AnimationTrack(
    val property: TrackTargetProperty,
    val keyframes: MutableList<Keyframe> = mutableListOf(),
) {
    fun upsertKeyframe(timeSeconds: Float, value: Float, interpolation: InterpolationMode = InterpolationMode.LINEAR) {
        val existing = keyframes.firstOrNull { kotlin.math.abs(it.timeSeconds - timeSeconds) < 0.001f }
        if (existing != null) {
            existing.value = value
            existing.interpolation = interpolation
        } else {
            keyframes.add(Keyframe(timeSeconds.coerceAtLeast(0f), value, interpolation))
            keyframes.sortBy { it.timeSeconds }
        }
    }

    fun removeKeyframeNear(timeSeconds: Float, tolerance: Float = 0.02f): Boolean =
        keyframes.removeAll { kotlin.math.abs(it.timeSeconds - timeSeconds) <= tolerance }

    fun evaluate(timeSeconds: Float): Float? {
        if (keyframes.isEmpty()) return null
        if (keyframes.size == 1 || timeSeconds <= keyframes.first().timeSeconds) {
            return keyframes.first().value
        }
        if (timeSeconds >= keyframes.last().timeSeconds) {
            return keyframes.last().value
        }
        for (i in 0 until keyframes.size - 1) {
            val k0 = keyframes[i]
            val k1 = keyframes[i + 1]
            if (timeSeconds >= k0.timeSeconds && timeSeconds <= k1.timeSeconds) {
                val span = (k1.timeSeconds - k0.timeSeconds).coerceAtLeast(1e-5f)
                val t = ((timeSeconds - k0.timeSeconds) / span).coerceIn(0f, 1f)
                return when (k0.interpolation) {
                    InterpolationMode.STEP -> k0.value
                    InterpolationMode.LINEAR -> MathUtil.lerp(k0.value, k1.value, t)
                    InterpolationMode.EASE_IN_OUT -> MathUtil.lerp(k0.value, k1.value, MathUtil.smoothStep(t))
                }
            }
        }
        return keyframes.last().value
    }
}

data class AnimationClip(
    var name: String = "NewAnimation",
    var durationSeconds: Float = 2.0f,
    var sampleRateFps: Int = 30,
    var loop: Boolean = true,
    val tracks: MutableList<AnimationTrack> = mutableListOf(),
) {
    fun getOrCreateTrack(property: TrackTargetProperty): AnimationTrack {
        return tracks.firstOrNull { it.property == property } ?: AnimationTrack(property).also { tracks.add(it) }
    }

    fun evaluateAt(timeSeconds: Float): Map<TrackTargetProperty, Float> {
        val effectiveTime = if (loop && durationSeconds > 0f) {
            ((timeSeconds % durationSeconds) + durationSeconds) % durationSeconds
        } else {
            timeSeconds.coerceIn(0f, durationSeconds)
        }
        val out = LinkedHashMap<TrackTargetProperty, Float>()
        for (track in tracks) {
            track.evaluate(effectiveTime)?.let { out[track.property] = it }
        }
        return out
    }

    fun applyTo(target: GameObject, timeSeconds: Float) {
        val values = evaluateAt(timeSeconds)
        val t = target.transform
        values[TrackTargetProperty.POSITION_X]?.let { t.position.x = it }
        values[TrackTargetProperty.POSITION_Y]?.let { t.position.y = it }
        values[TrackTargetProperty.POSITION_Z]?.let { t.position.z = it }
        values[TrackTargetProperty.ROTATION_X]?.let { t.rotationEuler.x = it }
        values[TrackTargetProperty.ROTATION_Y]?.let { t.rotationEuler.y = it }
        values[TrackTargetProperty.ROTATION_Z]?.let { t.rotationEuler.z = it }
        values[TrackTargetProperty.SCALE_X]?.let { t.scale.x = it }
        values[TrackTargetProperty.SCALE_Y]?.let { t.scale.y = it }
        values[TrackTargetProperty.SCALE_Z]?.let { t.scale.z = it }
        values[TrackTargetProperty.SPRITE_FRAME]?.let { frame ->
            target.getComponent<SpriteRendererComponent>()?.let { sprite ->
                val maxFrames = (sprite.spriteSheetRows * sprite.spriteSheetCols).coerceAtLeast(1)
                sprite.frameIndex = frame.toInt().coerceIn(0, maxFrames - 1)
            }
        }
    }
}

object AnimationSerializer {
    fun toJson(clip: AnimationClip, pretty: Boolean = true): String {
        val obj = JsonValue.JObject()
            .put("format", "sura-animation")
            .put("schemaVersion", 1)
            .put("name", clip.name)
            .put("durationSeconds", clip.durationSeconds)
            .put("sampleRateFps", clip.sampleRateFps)
            .put("loop", clip.loop)

        val tracksArr = JsonValue.JArray()
        for (track in clip.tracks) {
            val to = JsonValue.JObject().put("property", track.property.name)
            val kfArr = JsonValue.JArray()
            for (kf in track.keyframes) {
                kfArr.add(
                    JsonValue.JObject()
                        .put("time", kf.timeSeconds)
                        .put("value", kf.value)
                        .put("interpolation", kf.interpolation.name),
                )
            }
            to.put("keyframes", kfArr)
            tracksArr.add(to)
        }
        obj.put("tracks", tracksArr)
        return JsonCodec.stringify(obj, pretty)
    }

    fun fromJson(json: String): AnimationClip {
        val obj = JsonCodec.parseObject(json)
        val tracks = mutableListOf<AnimationTrack>()
        obj.array("tracks")?.items?.mapNotNull { it as? JsonValue.JObject }?.forEach { to ->
            val prop = runCatching { TrackTargetProperty.valueOf(to.string("property")) }.getOrNull() ?: return@forEach
            val kfs = to.array("keyframes")?.items?.mapNotNull { it as? JsonValue.JObject }?.map { ko ->
                Keyframe(
                    timeSeconds = ko.float("time", 0f),
                    value = ko.float("value", 0f),
                    interpolation = runCatching {
                        InterpolationMode.valueOf(ko.string("interpolation", "LINEAR"))
                    }.getOrDefault(InterpolationMode.LINEAR),
                )
            }?.sortedBy { it.timeSeconds }?.toMutableList() ?: mutableListOf()
            tracks.add(AnimationTrack(prop, kfs))
        }
        return AnimationClip(
            name = obj.string("name", "Animation"),
            durationSeconds = obj.float("durationSeconds", 2f).coerceAtLeast(0.05f),
            sampleRateFps = obj.int("sampleRateFps", 30).coerceIn(1, 120),
            loop = obj.bool("loop", true),
            tracks = tracks,
        )
    }
}
