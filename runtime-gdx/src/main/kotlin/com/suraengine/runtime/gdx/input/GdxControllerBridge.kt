package com.suraengine.runtime.gdx.input

import com.badlogic.gdx.controllers.Controllers
import com.suraengine.core.input.InputSnapshot
import kotlin.math.abs

/**
 * Polls connected Android Bluetooth/USB gamepads via gdx-controllers 2.2.4
 * and merges them cleanly with virtual touch input.
 */
class GdxControllerBridge {
    private val deadzone = 0.15f

    fun pollInto(snapshot: InputSnapshot, enabled: Boolean) {
        if (!enabled) return
        val controller = runCatching { Controllers.getCurrent() }.getOrNull() ?: return
        val mapping = controller.mapping ?: return

        val lx = controller.getAxis(mapping.axisLeftX)
        val ly = -controller.getAxis(mapping.axisLeftY) // Invert Y so up is +1
        if (abs(lx) > deadzone) snapshot.axisX = lx.coerceIn(-1f, 1f)
        if (abs(ly) > deadzone) snapshot.axisY = ly.coerceIn(-1f, 1f)

        if (controller.getButton(mapping.buttonA)) snapshot.jumpPressed = true
        if (controller.getButton(mapping.buttonB) || controller.getButton(mapping.buttonX)) {
            snapshot.actionPressed = true
        }
    }
}
