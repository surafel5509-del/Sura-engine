package com.suraengine.editor.timeline

import com.suraengine.core.animation.AnimationClip
import com.suraengine.core.animation.AnimationSerializer
import com.suraengine.core.animation.InterpolationMode
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.components.AnimatorComponent
import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.project.SuraProject
import com.suraengine.core.scene.GameObject
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class TimelineController {
    var activeClip: AnimationClip = AnimationClip(name = "UntitledClip", durationSeconds = 2.0f)
        private set
    var activeClipRelativePath: String? = null
        private set
    var currentTimeSeconds: Float = 0f
        private set
    var isPlaying: Boolean = false
        private set
    var selectedProperty: TrackTargetProperty = TrackTargetProperty.POSITION_X

    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun newClip(name: String = "NewClip", duration: Float = 2.0f) {
        activeClip = AnimationClip(name = name, durationSeconds = duration)
        activeClipRelativePath = null
        currentTimeSeconds = 0f
        isPlaying = false
        notifyChanged()
    }

    fun loadClip(project: SuraProject, relativePath: String): AnimationClip {
        val file = project.resolve(relativePath)
        val clip = AnimationSerializer.fromJson(String(Files.readAllBytes(file), StandardCharsets.UTF_8))
        activeClip = clip
        activeClipRelativePath = relativePath
        currentTimeSeconds = 0f
        isPlaying = false
        notifyChanged()
        return clip
    }

    fun saveClip(project: SuraProject, relativePath: String = activeClipRelativePath ?: "Assets/Animations/${activeClip.name}.suraanim.json"): String {
        val file = project.resolve(relativePath)
        Files.createDirectories(file.parent)
        Files.write(file, (AnimationSerializer.toJson(activeClip)).toByteArray(StandardCharsets.UTF_8))
        activeClipRelativePath = relativePath
        notifyChanged()
        return relativePath
    }

    fun togglePlay() {
        isPlaying = !isPlaying
        notifyChanged()
    }

    fun pause() {
        isPlaying = false
        notifyChanged()
    }

    fun seekTo(timeSeconds: Float, targetObject: GameObject? = null) {
        currentTimeSeconds = timeSeconds.coerceIn(0f, activeClip.durationSeconds)
        targetObject?.let { activeClip.applyTo(it, currentTimeSeconds) }
        notifyChanged()
    }

    fun tick(deltaSeconds: Float, targetObject: GameObject?) {
        if (!isPlaying) return
        currentTimeSeconds += deltaSeconds
        if (currentTimeSeconds > activeClip.durationSeconds) {
            if (activeClip.loop) {
                currentTimeSeconds %= activeClip.durationSeconds.coerceAtLeast(0.05f)
            } else {
                currentTimeSeconds = activeClip.durationSeconds
                isPlaying = false
            }
        }
        targetObject?.let { activeClip.applyTo(it, currentTimeSeconds) }
        notifyChanged()
    }

    /**
     * Captures the selected object's current property value at the playhead time as a keyframe.
     */
    fun recordKeyframeFromObject(target: GameObject, property: TrackTargetProperty = selectedProperty, interpolation: InterpolationMode = InterpolationMode.LINEAR) {
        val t = target.transform
        val value = when (property) {
            TrackTargetProperty.POSITION_X -> t.position.x
            TrackTargetProperty.POSITION_Y -> t.position.y
            TrackTargetProperty.POSITION_Z -> t.position.z
            TrackTargetProperty.ROTATION_X -> t.rotationEuler.x
            TrackTargetProperty.ROTATION_Y -> t.rotationEuler.y
            TrackTargetProperty.ROTATION_Z -> t.rotationEuler.z
            TrackTargetProperty.SCALE_X -> t.scale.x
            TrackTargetProperty.SCALE_Y -> t.scale.y
            TrackTargetProperty.SCALE_Z -> t.scale.z
            TrackTargetProperty.SPRITE_FRAME -> (target.getComponent<SpriteRendererComponent>()?.frameIndex ?: 0).toFloat()
        }
        activeClip.getOrCreateTrack(property).upsertKeyframe(currentTimeSeconds, value, interpolation)
        notifyChanged()
    }

    fun addManualKeyframe(property: TrackTargetProperty, timeSeconds: Float, value: Float, interpolation: InterpolationMode = InterpolationMode.LINEAR) {
        activeClip.getOrCreateTrack(property).upsertKeyframe(timeSeconds, value, interpolation)
        notifyChanged()
    }

    fun deleteKeyframeAtPlayhead(property: TrackTargetProperty = selectedProperty): Boolean {
        val removed = activeClip.tracks.firstOrNull { it.property == property }?.removeKeyframeNear(currentTimeSeconds) ?: false
        if (removed) notifyChanged()
        return removed
    }

    fun attachClipToObject(project: SuraProject, target: GameObject) {
        val path = saveClip(project)
        val animator = target.getComponent<AnimatorComponent>() ?: AnimatorComponent().also { target.addComponent(it) }
        animator.animationClipPath = path
        animator.defaultClipName = activeClip.name
        animator.loop = activeClip.loop
    }

    private fun notifyChanged() {
        for (l in listeners) l()
    }
}
