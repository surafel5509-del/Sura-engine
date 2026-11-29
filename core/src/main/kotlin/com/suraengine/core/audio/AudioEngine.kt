package com.suraengine.core.audio

import com.suraengine.core.components.AudioBus
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene

interface AudioEngine {
    fun playSound(assetPath: String, volume: Float = 1f, pitch: Float = 1f, loop: Boolean = false)
    fun playSoundSpatial3D(
        assetPath: String,
        sourcePos: Vec3,
        volume: Float = 1f,
        pitch: Float = 1f,
        minDistance: Float = 2f,
        maxDistance: Float = 45f,
        rolloff: Float = 1f,
        bus: AudioBus = AudioBus.SFX,
        loop: Boolean = false,
    ) = playSound(assetPath, volume, pitch, loop)

    /**
     * Plays a 3D-positioned source that is owned by a specific GameObject, so live pitch changes
     * ([setLoopingPitch]) can be routed back to the exact voice (engine RPM, sirens, ...).
     */
    fun playSpatialForObject(
        objectId: String,
        assetPath: String,
        sourcePos: Vec3,
        volume: Float = 1f,
        pitch: Float = 1f,
        minDistance: Float = 2f,
        maxDistance: Float = 45f,
        rolloff: Float = 1f,
        bus: AudioBus = AudioBus.SFX,
        loop: Boolean = false,
    ) = playSoundSpatial3D(assetPath, sourcePos, volume, pitch, minDistance, maxDistance, rolloff, bus, loop)

    fun updateSpatial3D(scene: Scene, listenerPos: Vec3, listenerForward: Vec3, listenerRight: Vec3) = Unit
    fun setLoopingPitch(objectId: String, pitch: Float) = Unit
    fun playMusic(assetPath: String, volume: Float = 1f, loop: Boolean = true)
    fun stopAll()
    fun pauseAll()
    fun resumeAll()
    fun dispose()
}

class NoOpAudioEngine : AudioEngine {
    val playedEvents = mutableListOf<String>()
    override fun playSound(assetPath: String, volume: Float, pitch: Float, loop: Boolean) {
        playedEvents.add("sound:$assetPath")
    }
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
        playedEvents.add("sound3d:$assetPath")
    }
    override fun playMusic(assetPath: String, volume: Float, loop: Boolean) {
        playedEvents.add("music:$assetPath")
    }
    override fun stopAll() = Unit
    override fun pauseAll() = Unit
    override fun resumeAll() = Unit
    override fun dispose() = Unit
}
