package com.suraengine.runtime.gdx.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.suraengine.core.audio.AudioEngine
import com.suraengine.runtime.gdx.assets.GdxAssetCache

/**
 * Real libGDX Sound & Music playback engine with clean disposal.
 */
class GdxAudioEngine(
    private val assetCache: GdxAssetCache,
) : AudioEngine {
    private val sounds = LinkedHashMap<String, Sound>()
    private val musicTracks = LinkedHashMap<String, Music>()

    override fun playSound(assetPath: String, volume: Float, pitch: Float, loop: Boolean) {
        val sound = sounds[assetPath] ?: run {
            val handle = assetCache.resolveFileHandle(assetPath) ?: return
            runCatching { Gdx.audio.newSound(handle) }.getOrNull()?.also { sounds[assetPath] = it } ?: return
        }
        val v = volume.coerceIn(0f, 1f)
        val p = pitch.coerceIn(0.5f, 2f)
        if (loop) sound.loop(v, p, 0f) else sound.play(v, p, 0f)
    }

    override fun playMusic(assetPath: String, volume: Float, loop: Boolean) {
        val music = musicTracks[assetPath] ?: run {
            val handle = assetCache.resolveFileHandle(assetPath) ?: return
            runCatching { Gdx.audio.newMusic(handle) }.getOrNull()?.also { musicTracks[assetPath] = it } ?: return
        }
        music.volume = volume.coerceIn(0f, 1f)
        music.isLooping = loop
        music.play()
    }

    override fun stopAll() {
        sounds.values.forEach { it.stop() }
        musicTracks.values.forEach { it.stop() }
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
