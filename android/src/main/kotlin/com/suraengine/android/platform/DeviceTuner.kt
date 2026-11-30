package com.suraengine.android.platform

import android.app.ActivityManager
import android.content.Context
import com.suraengine.core.settings.DeviceProfile
import com.suraengine.core.settings.GraphicsPreset
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.autoTuneGraphics

/**
 * Reads the hardware facts Android exposes and turns them into a starting [GraphicsPreset].
 *
 * Everything here is best-effort: any failing probe degrades to a conservative value instead of
 * throwing, because this runs during `Application.onCreate` where a crash would brick the editor.
 */
object DeviceTuner {

    /** Snapshot of RAM, CPU cores and the reported GLES version. */
    fun profile(context: Context): DeviceProfile {
        val ramMb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            (info.totalMem / (1024L * 1024L)).toInt()
        }.getOrDefault(0)

        val cores = runCatching { Runtime.getRuntime().availableProcessors() }.getOrDefault(4)

        val (major, minor) = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val raw = am.deviceConfigurationInfo.glEsVersion ?: ""
            val parts = raw.split(".")
            val major = parts.getOrNull(0)?.toIntOrNull() ?: 3
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            major to minor
        }.getOrDefault(3 to 0)

        return DeviceProfile(
            totalRamMb = ramMb.coerceAtLeast(0),
            cpuCores = cores.coerceIn(1, 64),
            glesMajor = major.coerceIn(1, 4),
            glesMinor = minor.coerceIn(0, 9),
        )
    }

    /** Applies the recommended tier when [EngineSettings.GraphicsSettings.autoPreset] is on. */
    fun applyAutoPresetIfEnabled(context: Context, settings: EngineSettings): GraphicsPreset? {
        if (!settings.graphics.autoPreset) return null
        val profile = profile(context)
        return autoTuneGraphics(settings.graphics, profile)
    }

    /** Applies the recommended tier unconditionally and records the choice. */
    fun applyNow(context: Context, settings: EngineSettings): Pair<DeviceProfile, GraphicsPreset> {
        val profile = profile(context)
        return profile to autoTuneGraphics(settings.graphics, profile)
    }
}
