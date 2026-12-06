package com.suraengine.runtime.gdx.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.suraengine.core.input.InputSnapshot

/**
 * Keyboard driving controls for desktop, Chromebook and emulator playtesting.
 *
 * Before this existed, PLAY mode only read touch buttons and gamepads, so a keyboard player had no
 * way to drive. Bindings mirror every racing game: WASD/arrows, space handbrake, shift nitro,
 * R respawn, Enter restart, M race mode, C camera.
 */
object GdxKeyboardInput {
    fun pollInto(snapshot: InputSnapshot) {
        val input = Gdx.input ?: return

        val forward = input.isKeyPressed(Input.Keys.W) || input.isKeyPressed(Input.Keys.UP)
        val reverse = input.isKeyPressed(Input.Keys.S) || input.isKeyPressed(Input.Keys.DOWN)
        val left = input.isKeyPressed(Input.Keys.A) || input.isKeyPressed(Input.Keys.LEFT)
        val right = input.isKeyPressed(Input.Keys.D) || input.isKeyPressed(Input.Keys.RIGHT)

        // The gamepad bridge polls after this and only overwrites non-zero axes, so clearing here
        // just means "no key is held this frame".
        snapshot.axisY = when {
            forward -> 1f
            reverse -> -1f
            else -> 0f
        }
        snapshot.axisX = when {
            left && !right -> -1f
            right && !left -> 1f
            else -> 0f
        }

        snapshot.handbrakeKeyHeld = input.isKeyPressed(Input.Keys.SPACE)
        snapshot.boostKeyHeld = input.isKeyPressed(Input.Keys.SHIFT_LEFT) || input.isKeyPressed(Input.Keys.SHIFT_RIGHT)

        if (input.isKeyJustPressed(Input.Keys.R)) snapshot.respawnPressed = true
        if (input.isKeyJustPressed(Input.Keys.ENTER)) snapshot.restartPressed = true
        if (input.isKeyJustPressed(Input.Keys.M)) snapshot.modeTogglePressed = true
        if (input.isKeyJustPressed(Input.Keys.C)) snapshot.cameraTogglePressed = true
    }
}
