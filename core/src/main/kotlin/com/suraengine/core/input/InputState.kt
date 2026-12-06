package com.suraengine.core.input

import com.suraengine.core.math.Vec2

data class InputSnapshot(
    var axisX: Float = 0f,
    var axisY: Float = 0f,
    var jumpPressed: Boolean = false,
    var actionPressed: Boolean = false,
    var pointerDown: Boolean = false,
    var pointerScreenPos: Vec2 = Vec2.ZERO,
    var pointerWorldPos: Vec2 = Vec2.ZERO,
    // ---- Driving inputs (Apex Drift) -----------------------------------------
    /** Touch steering pad, -1 = left, +1 = right. Analogue keyboards/gamepads keep using [axisX]. */
    var steerLeftHeld: Boolean = false,
    var steerRightHeld: Boolean = false,
    var throttleHeld: Boolean = false,
    var brakeHeld: Boolean = false,
    var handbrakeHeld: Boolean = false,
    var boostHeld: Boolean = false,
    /** Keyboard variants, OR-ed with the touch/gamepad flags by the race runtime. */
    var handbrakeKeyHeld: Boolean = false,
    var boostKeyHeld: Boolean = false,
    /** One-shot actions, cleared by [consumeActionFlags]. */
    var respawnPressed: Boolean = false,
    var restartPressed: Boolean = false,
    var modeTogglePressed: Boolean = false,
    var cameraTogglePressed: Boolean = false,
) {
    fun resetPerFrame() {
        // Continuous virtual axes remain until released by touch/gamepad handlers
    }

    /** Clears the one-shot driving actions after the runtime has handled them. */
    fun consumeActionFlags() {
        respawnPressed = false
        restartPressed = false
        modeTogglePressed = false
        cameraTogglePressed = false
    }

    fun clearAll() {
        axisX = 0f
        axisY = 0f
        jumpPressed = false
        actionPressed = false
        pointerDown = false
        steerLeftHeld = false
        steerRightHeld = false
        throttleHeld = false
        brakeHeld = false
        handbrakeHeld = false
        boostHeld = false
        handbrakeKeyHeld = false
        boostKeyHeld = false
        consumeActionFlags()
    }
}
