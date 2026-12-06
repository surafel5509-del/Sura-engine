package com.suraengine.android

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.DragEvent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.badlogic.gdx.backends.android.AndroidFragmentApplication
import com.suraengine.core.engine.DebugStats
import com.suraengine.editor.console.LogCategory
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
    var onTransformLiveUpdated: (() -> Unit)? = null

    private var gdxInitialized: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val app = requireActivity().application as SuraApplication
        val config = AndroidApplicationConfiguration().apply {
            // SURA STUDIO v4.0: request an OpenGL ES 3.0 core context (falls back to GLES 2.0
            // automatically on the handful of legacy devices that lack it).
            useGL30 = true
            useAccelerometer = false
            useCompass = false
            useGyroscope = false
            useImmersiveMode = false
            useWakelock = false
            r = 8
            g = 8
            b = 8
            a = 0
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
            onTransformLiveUpdated = {
                activity?.runOnUiThread { onTransformLiveUpdated?.invoke() }
            },
        )
        gdxApp = listener

        val glView = try {
            initializeForView(listener, config).also { gdxInitialized = true }
        } catch (primaryErr: Throwable) {
            Log.e(TAG, "Primary libGDX viewport initialization failed, trying safe RGB565 fallback", primaryErr)
            try {
                val safeConfig = AndroidApplicationConfiguration().apply {
                    useGL30 = false
                    useAccelerometer = false
                    useCompass = false
                    useGyroscope = false
                    useImmersiveMode = false
                    useWakelock = false
                    r = 5
                    g = 6
                    b = 5
                    a = 0
                    depth = 16
                    stencil = 0
                    numSamples = 0
                }
                initializeForView(listener, safeConfig).also { gdxInitialized = true }
            } catch (fallbackErr: Throwable) {
                gdxInitialized = false
                Log.e(TAG, "libGDX viewport initialization failed", fallbackErr)
                app.workspace.console.error(
                    LogCategory.ENGINE,
                    "OpenGL ES Viewport initialization failed: ${fallbackErr.javaClass.simpleName}: ${fallbackErr.message}",
                )
                return TextView(requireContext()).apply {
                    setBackgroundColor(Color.parseColor("#202329"))
                    setTextColor(Color.parseColor("#E0E5EC"))
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(24, 24, 24, 24)
                    text = "SURA STUDIO Viewport Diagnostic\n\n" +
                        "OpenGL ES / libGDX could not start on this surface:\n" +
                        "${fallbackErr.javaClass.simpleName}: ${fallbackErr.message}"
                }
            }
        }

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

    override fun onResume() {
        if (gdxInitialized) {
            super.onResume()
        } else {
            // Avoid NPE inside AndroidFragmentApplication.onResume when GL view failed to initialize
            try {
                val field = androidx.fragment.app.Fragment::class.java.getDeclaredField("mCalled")
                field.isAccessible = true
                field.setBoolean(this, true)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onPause() {
        if (gdxInitialized) {
            super.onPause()
        } else {
            try {
                val field = androidx.fragment.app.Fragment::class.java.getDeclaredField("mCalled")
                field.isAccessible = true
                field.setBoolean(this, true)
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val TAG = "GdxViewportFragment"
    }
}
