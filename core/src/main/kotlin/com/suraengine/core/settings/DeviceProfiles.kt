package com.suraengine.core.settings

/**
 * Coarse hardware buckets used to derive a starting [GraphicsPreset].
 *
 * The mapping is deliberately conservative: a wrong HIGH tier costs frames on a cheap phone,
 * while a wrong LOW tier only costs visual fidelity (and the user can always cycle presets by hand).
 */
enum class DeviceClass(val displayName: String, val description: String) {
    LOW_END("Low-end phone", "Entry-level GPU or < 3 GB RAM"),
    MID_RANGE("Mid-range phone/tablet", "3-6 GB RAM, 6-8 cores"),
    HIGH_END("High-end device", "6 GB+ RAM and a 3.x GPU"),
}

/**
 * Immutable snapshot of the facts Android can report about the device.
 *
 * [totalRamMb] is 0 when the platform could not answer; [glesMajor]/[glesMinor] come from
 * `ActivityManager.deviceConfigurationInfo.glEsVersion` (for example "3.2").
 */
data class DeviceProfile(
    val totalRamMb: Int,
    val cpuCores: Int,
    val glesMajor: Int,
    val glesMinor: Int,
) {
    val deviceClass: DeviceClass
        get() = classifyDevice(totalRamMb = totalRamMb, cpuCores = cpuCores, glesMajor = glesMajor)

    val recommendedPreset: GraphicsPreset
        get() = recommendPreset(
            totalRamMb = totalRamMb,
            cpuCores = cpuCores,
            glesMajor = glesMajor,
            glesMinor = glesMinor,
        )

    /** Short user-facing line, e.g. `LOW-END · 2.0 GB RAM · 4 cores · GLES 3.0`. */
    fun summary(): String {
        val ram = if (totalRamMb > 0) String.format("%.1f GB RAM", totalRamMb / 1024f) else "RAM unknown"
        return "${deviceClass.displayName} · $ram · $cpuCores cores · GLES $glesMajor.$glesMinor"
    }
}

/** Pure classification so it can be unit tested without an Android device. */
fun classifyDevice(totalRamMb: Int, cpuCores: Int, glesMajor: Int): DeviceClass {
    if (glesMajor in 1..2) return DeviceClass.LOW_END
    if (totalRamMb > 0) {
        if (totalRamMb < 3072) return DeviceClass.LOW_END
        if (totalRamMb >= 6144 && cpuCores >= 8 && glesMajor >= 3) return DeviceClass.HIGH_END
        return DeviceClass.MID_RANGE
    }
    // Unknown RAM: fall back to core count and GPU generation.
    return when {
        glesMajor >= 3 && cpuCores >= 8 -> DeviceClass.HIGH_END
        cpuCores >= 6 -> DeviceClass.MID_RANGE
        else -> DeviceClass.LOW_END
    }
}

/**
 * Maps a device snapshot to the closest quality tier.
 *
 * - Anything older than GLES 3.0 is pinned to [GraphicsPreset.LOW] (the renderer requires GLES 3
 *   features for shadows, so a low tier also keeps the shadow map cheap).
 * - LOW_END never gets MSAA (see [applyPreset]) which is the single biggest mobile bandwidth cost.
 */
fun recommendPreset(totalRamMb: Int, cpuCores: Int, glesMajor: Int, glesMinor: Int): GraphicsPreset {
    if (glesMajor < 3) return GraphicsPreset.LOW
    val deviceClass = classifyDevice(totalRamMb = totalRamMb, cpuCores = cpuCores, glesMajor = glesMajor)
    return when (deviceClass) {
        DeviceClass.LOW_END -> GraphicsPreset.LOW
        DeviceClass.MID_RANGE -> GraphicsPreset.MEDIUM
        DeviceClass.HIGH_END -> if (glesMinor >= 2) GraphicsPreset.ULTRA else GraphicsPreset.HIGH
    }
}

/**
 * Applies [profile]'s recommended tier to [settings] and marks the preset as device-managed.
 *
 * Returns the preset that was applied so callers can log it.
 */
fun autoTuneGraphics(settings: GraphicsSettings, profile: DeviceProfile): GraphicsPreset {
    val preset = profile.recommendedPreset
    settings.applyPreset(preset)
    settings.autoPreset = true
    return preset
}
