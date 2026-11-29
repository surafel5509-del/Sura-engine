package com.suraengine.runtime.gdx.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.suraengine.core.audio.AudioEngine
import com.suraengine.core.components.AudioBus
import com.suraengine.core.components.AudioListenerComponent
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * SURA ENGINE v3.0 libGDX audio engine.
 *
 *  - Streaming Sound & Music playback with clean disposal
 *  - 3D positional voices with inverse-distance rolloff and stereo panning
 *  - Per-bus mixing (Master / SFX / Music / Ambient / Vehicle) driven by [AudioListenerComponent]
 *  - Live looping pitch control (engine RPM, sirens) via [setLoopingPitch]
 */
class GdxAudioEngine(
    private val assetCache: GdxAssetCache,
) : AudioEngine {

    private class Voice(
        val objectId: String?,
        val assetPath: String,
        val sound: Sound,
        val soundId: Long,
        var sourcePos: Vec3,
        var minDistance: Float,
        var maxDistance: Float,
        var rolloff: Float,
        var basePitch: Float,
        var bus: AudioBus,
        var loop: Boolean,
        var baseVolume: Float,
    )

    private val sounds = LinkedHashMap<String, Sound>()
    private val musicTracks = LinkedHashMap<String, Music>()
    private val voices = mutableListOf<Voice>()

    private var listenerPos = Vec3(0f, 0f, 0f)
    private var listenerRight = Vec3(1f, 0f, 0f)
    private var listenerForward = Vec3(0f, 0f, -1f)

    private val busGains = LinkedHashMap<AudioBus, Float>().apply {
        AudioBus.entries.forEach { put(it, 1f) }
    }

    // ------------------------------------------------------------------ sounds

    override fun playSound(assetPath: String, volume: Float, pitch: Float, loop: Boolean) {
        playSoundInternal(assetPath, volume, pitch, loop, 0f, AudioBus.SFX)
    }

    private fun playSoundInternal(
        assetPath: String,
        volume: Float,
        pitch: Float,
        loop: Boolean,
        pan: Float,
        bus: AudioBus,
    ): Long {
        val sound = loadSound(assetPath) ?: return -1L
        val v = (volume.coerceIn(0f, 1f) * busGain(bus)).coerceIn(0f, 1f)
        val p = pitch.coerceIn(0.5f, 2f)
        val panClamped = pan.coerceIn(-1f, 1f)
        return if (loop) sound.loop(v, p, panClamped) else sound.play(v, p, panClamped)
    }

    private fun loadSound(assetPath: String): Sound? {
        sounds[assetPath]?.let { return it }
        val handle = assetCache.resolveFileHandle(assetPath) ?: return null
        return runCatching { Gdx.audio.newSound(handle) }.getOrNull()?.also { sounds[assetPath] = it }
    }

    // ----------------------------------------------------------------- 3D voices

    override fun playSoundSpatial3D(
        assetPath: String,
        sourcePos: Vec3,
        volume: Float,
        pitch: Float,
        minDistance: Float,
        maxDistance: Float,
        rolloff: Float,
        bus: AudioBus,
        loop: Boolean,
    ) {
        playSpatialForObject("", assetPath, sourcePos, volume, pitch, minDistance, maxDistance, rolloff, bus, loop)
    }

    override fun playSpatialForObject(
        objectId: String,
        assetPath: String,
        sourcePos: Vec3,
        volume: Float,
        pitch: Float,
        minDistance: Float,
        maxDistance: Float,
        rolloff: Float,
        bus: AudioBus,
        loop: Boolean,
    ) {
        // Replace an existing voice for the same object to avoid stacking loops.
        if (objectId.isNotEmpty()) {
            voices.filter { it.objectId == objectId }.forEach { stopVoice(it) }
        }
        val sound = loadSound(assetPath) ?: return
        val gain = spatialGain(sourcePos, minDistance, maxDistance, rolloff)
        val pan = spatialPan(sourcePos)
        val finalVolume = (volume.coerceIn(0f, 1f) * gain * busGain(bus)).coerceIn(0f, 1f)
        val p = pitch.coerceIn(0.5f, 2f)
        val id = if (loop) sound.loop(finalVolume, p, pan) else sound.play(finalVolume, p, pan)
        if (id == -1L) return
        val voice = Voice(
            objectId = objectId.ifEmpty { null },
            assetPath = assetPath,
            sound = sound,
            soundId = id,
            sourcePos = sourcePos.copyOf(),
            minDistance = minDistance,
            maxDistance = maxDistance,
            rolloff = rolloff,
            basePitch = p,
            bus = bus,
            loop = loop,
            baseVolume = volume.coerceIn(0f, 1f),
        )
        // Short one-shots are tracked only so buses can duck them; keep the list bounded.
        voices.add(voice)
        if (voices.size > 24) voices.removeAt(0)
    }

    private fun stopVoice(voice: Voice) {
        runCatching { voice.sound.stop(voice.soundId) }
        voices.remove(voice)
    }

    /** Inverse-distance rolloff with a soft floor so distant sources stay audible but quiet. */
    private fun spatialGain(pos: Vec3, minDistance: Float, maxDistance: Float, rolloff: Float): Float {
        val dx = pos.x - listenerPos.x
        val dy = pos.y - listenerPos.y
        val dz = pos.z - listenerPos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val minD = minDistance.coerceAtLeast(0.1f)
        val maxD = maxDistance.coerceAtLeast(minD + 0.1f)
        if (dist <= minD) return 1f
        if (dist >= maxD) return 0f
        val t = (dist - minD) / (maxD - minD)
        val roll = rolloff.coerceAtLeast(0f)
        return (1f / (1f + roll * t * 3.4f)) * (1f - t * t)
    }

    /** Stereo pan from the listener's right vector (dot / distance). */
    private fun spatialPan(pos: Vec3): Float {
        val dx = pos.x - listenerPos.x
        val dy = pos.y - listenerPos.y
        val dz = pos.z - listenerPos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.001f)
        val rightDot = (dx * listenerRight.x + dy * listenerRight.y + dz * listenerRight.z) / dist
        return (rightDot * 0.9f).coerceIn(-1f, 1f)
    }

    override fun updateSpatial3D(scene: Scene, listenerPos: Vec3, listenerForward: Vec3, listenerRight: Vec3) {
        this.listenerPos = listenerPos
        this.listenerForward = listenerForward
        this.listenerRight = listenerRight

        // Refresh bus gains from whichever AudioListener component is active in the scene.
        refreshBusGains(scene)

        if (voices.isEmpty()) return
        val iterator = voices.iterator()
        while (iterator.hasNext()) {
            val voice = iterator.next()
            val gain = spatialGain(voice.sourcePos, voice.minDistance, voice.maxDistance, voice.rolloff)
            val vol = (voice.baseVolume * gain * busGain(voice.bus)).coerceIn(0f, 1f)
            val pan = spatialPan(voice.sourcePos)
            runCatching {
                voice.sound.setPan(voice.soundId, pan, vol)
                voice.sound.setPitch(voice.soundId, (voice.basePitch).coerceIn(0.5f, 2f))
            }
            if (!voice.loop && gain <= 0.001f && abs(vol) < 0.002f) {
                iterator.remove()
            }
        }
    }

    private fun refreshBusGains(scene: Scene) {
        val listener = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .firstNotNullOfOrNull { it.getComponent<AudioListenerComponent>() }
        if (listener == null) {
            busGains[AudioBus.MASTER] = 1f
            return
        }
        val master = listener.masterVolume.coerceIn(0f, 1f)
        busGains[AudioBus.MASTER] = master
        busGains[AudioBus.SFX] = listener.sfxVolume.coerceIn(0f, 1f) * master
        busGains[AudioBus.MUSIC] = listener.musicVolume.coerceIn(0f, 1f) * master
        busGains[AudioBus.AMBIENT] = listener.ambientVolume.coerceIn(0f, 1f) * master
        busGains[AudioBus.VEHICLE] = listener.vehicleVolume.coerceIn(0f, 1f) * master
    }

    private fun busGain(bus: AudioBus): Float = when (bus) {
        AudioBus.MASTER -> busGains[AudioBus.MASTER] ?: 1f
        else -> (busGains[bus] ?: 1f)
    }

    override fun setLoopingPitch(objectId: String, pitch: Float) {
        val p = pitch.coerceIn(0.5f, 2f)
        for (voice in voices) {
            if (voice.objectId != objectId) continue
            voice.basePitch = p
            runCatching { voice.sound.setPitch(voice.soundId, p) }
        }
    }

    // ------------------------------------------------------------------- music

    override fun playMusic(assetPath: String, volume: Float, loop: Boolean) {
        val music = musicTracks[assetPath] ?: run {
            val handle = assetCache.resolveFileHandle(assetPath) ?: return
            runCatching { Gdx.audio.newMusic(handle) }.getOrNull()?.also { musicTracks[assetPath] = it } ?: return
        }
        music.volume = (volume.coerceIn(0f, 1f) * busGain(AudioBus.MUSIC)).coerceIn(0f, 1f)
        music.isLooping = loop
        music.play()
    }

    // ------------------------------------------------------------- transport

    override fun stopAll() {
        sounds.values.forEach { it.stop() }
        musicTracks.values.forEach { it.stop() }
        voices.clear()
    }

    override fun pauseAll() {
        sounds.values.forEach { it.pause() }
        musicTracks.values.forEach { if (it.isPlaying) it.pause() }
    }

    override fun resumeAll() {
        sounds.values.forEach { it.resume() }
        musicTracks.values.forEach { it.play() }
    }

    override fun dispose() {
        stopAll()
        sounds.values.forEach { it.dispose() }
        sounds.clear()
        musicTracks.values.forEach { it.dispose() }
        musicTracks.clear()
    }
}
