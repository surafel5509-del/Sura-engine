package com.suraengine.core

import com.suraengine.core.settings.DeviceClass
import com.suraengine.core.settings.DeviceProfile
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.EngineSettingsSerializer
import com.suraengine.core.settings.GraphicsPreset
import com.suraengine.core.settings.applyPreset
import com.suraengine.core.settings.autoTuneGraphics
import com.suraengine.core.settings.classifyDevice
import com.suraengine.core.settings.recommendPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {

    @Test
    fun classifiesByMemoryCoresAndGlesGeneration() {
        assertEquals(DeviceClass.LOW_END, classifyDevice(totalRamMb = 2048, cpuCores = 8, glesMajor = 3))
        assertEquals(DeviceClass.LOW_END, classifyDevice(totalRamMb = 8192, cpuCores = 8, glesMajor = 2))
        assertEquals(DeviceClass.MID_RANGE, classifyDevice(totalRamMb = 4096, cpuCores = 8, glesMajor = 3))
        assertEquals(DeviceClass.MID_RANGE, classifyDevice(totalRamMb = 8192, cpuCores = 4, glesMajor = 3))
        assertEquals(DeviceClass.HIGH_END, classifyDevice(totalRamMb = 8192, cpuCores = 8, glesMajor = 3))
    }

    @Test
    fun unknownMemoryFallsBackToCoreCount() {
        assertEquals(DeviceClass.HIGH_END, classifyDevice(totalRamMb = 0, cpuCores = 8, glesMajor = 3))
        assertEquals(DeviceClass.MID_RANGE, classifyDevice(totalRamMb = 0, cpuCores = 6, glesMajor = 3))
        assertEquals(DeviceClass.LOW_END, classifyDevice(totalRamMb = 0, cpuCores = 2, glesMajor = 3))
    }

    @Test
    fun recommendedPresetsStayWithinTheRendererBudget() {
        assertEquals(GraphicsPreset.LOW, recommendPreset(totalRamMb = 1024, cpuCores = 4, glesMajor = 3, glesMinor = 2))
        assertEquals(GraphicsPreset.LOW, recommendPreset(totalRamMb = 8192, cpuCores = 8, glesMajor = 2, glesMinor = 0))
        assertEquals(GraphicsPreset.MEDIUM, recommendPreset(totalRamMb = 4096, cpuCores = 6, glesMajor = 3, glesMinor = 0))
        assertEquals(GraphicsPreset.HIGH, recommendPreset(totalRamMb = 8192, cpuCores = 8, glesMajor = 3, glesMinor = 0))
        assertEquals(GraphicsPreset.ULTRA, recommendPreset(totalRamMb = 8192, cpuCores = 8, glesMajor = 3, glesMinor = 2))
    }

    @Test
    fun autoTuneAppliesTierKnobsAndMarksPresetAsDeviceManaged() {
        val settings = EngineSettings()
        settings.graphics.preset = "ULTRA"
        settings.graphics.autoPreset = false

        val profile = DeviceProfile(totalRamMb = 2048, cpuCores = 4, glesMajor = 3, glesMinor = 0)
        val applied = autoTuneGraphics(settings.graphics, profile)

        assertEquals(GraphicsPreset.LOW, applied)
        assertEquals("LOW", settings.graphics.preset)
        assertEquals(0, settings.graphics.msaaSamples)
        assertEquals(512, settings.graphics.shadowResolution)
        assertTrue(settings.graphics.autoPreset)
        assertEquals(2048 / 1024f, profile.totalRamMb / 1024f, 0.001f)
        assertTrue(profile.summary().contains("GLES 3.0"))
    }

    @Test
    fun autoPresetFlagSurvivesSettingsRoundTrip() {
        val settings = EngineSettings()
        settings.graphics.applyPreset(GraphicsPreset.MEDIUM)
        settings.graphics.autoPreset = false

        val json = EngineSettingsSerializer.toJson(settings)
        val restored = EngineSettingsSerializer.fromJson(json)

        assertEquals("MEDIUM", restored.graphics.preset)
        assertFalse(restored.graphics.autoPreset)
        assertEquals(settings.graphics.shadowResolution, restored.graphics.shadowResolution)
        assertEquals(settings.graphics.lodBias, restored.graphics.lodBias, 0.0001f)
    }
}
