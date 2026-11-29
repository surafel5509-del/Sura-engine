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
) {
    fun resetPerFrame() {
        // Continuous virtual axes remain until released by touch/gamepad handlers
    }

    fun clearAll() {
        axisX = 0f
        axisY = 0f
        jumpPressed = false
        actionPressed = false
        pointerDown = false
    }
}
