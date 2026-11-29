package com.suraengine.android

import android.os.Bundle
import android.view.DragEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.badlogic.gdx.backends.android.AndroidFragmentApplication
import com.suraengine.core.engine.DebugStats
import com.suraengine.runtime.gdx.SuraGdxApplication

/**
 * Hosts the live libGDX OpenGL ES 2.0/3.0 viewport inside EditorActivity's Center Panel.
 * Receives native Android drag-and-drop events from the Asset Browser to spawn assets in world space.
 */
class GdxViewportFragment : AndroidFragmentApplication() {
    var gdxApp: SuraGdxApplication? = null
        private set

    var onObjectLongPressed: ((String, Float, Float) -> Unit)? = null
    var onTelemetryUpdated: ((DebugStats) -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val app = requireActivity().application as SuraApplication
        val config = AndroidApplicationConfiguration().apply {
            useAccelerometer = false
            useCompass = false
            useGyroscope = false
            useImmersiveMode = false
            useWakelock = false
            r = 8
            g = 8
            b = 8
            a = 8
            depth = 16
            stencil = 0
            numSamples = app.settings.graphics.msaaSamples.coerceIn(0, 4)
        }
        val listener = SuraGdxApplication(
            workspace = app.workspace,
            onLongPressObject = { id, x, y ->
                activity?.runOnUiThread { onObjectLongPressed?.invoke(id, x, y) }
            },
            onStatsUpdated = { stats ->
                activity?.runOnUiThread { onTelemetryUpdated?.invoke(stats) }
            },
        )
        gdxApp = listener

        val glView = initializeForView(listener, config)
        glView.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DROP -> {
                    val clip = event.clipData
                    if (clip != null && clip.itemCount > 0) {
                        val relPath = clip.getItemAt(0).text?.toString().orEmpty()
                        if (relPath.isNotBlank()) {
                            listener.handleAssetDrop(relPath, event.x, event.y)
                        }
                    }
                    true
                }
                else -> true
            }
        }
        return glView
    }
}
