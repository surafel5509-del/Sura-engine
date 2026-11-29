package com.suraengine.core.audio

interface AudioEngine {
    fun playSound(assetPath: String, volume: Float = 1f, pitch: Float = 1f, loop: Boolean = false)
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
    override fun playMusic(assetPath: String, volume: Float, loop: Boolean) {
        playedEvents.add("music:$assetPath")
    }
    override fun stopAll() = Unit
    override fun pauseAll() = Unit
    override fun resumeAll() = Unit
    override fun dispose() = Unit
}
