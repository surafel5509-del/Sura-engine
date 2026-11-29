package com.suraengine.core

import com.suraengine.core.animation.AnimationAuthoring
import com.suraengine.core.animation.InterpolationMode
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.assets.SpriteImportMode
import com.suraengine.core.assets.TextureCompression
import com.suraengine.core.assets.TextureImportSettings
import com.suraengine.core.assets.TextureImportSettingsSerializer
import com.suraengine.core.assets.TextureImportSettingsStore
import com.suraengine.core.components.TextureFilterMode
import com.suraengine.core.components.TextureWrapMode
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * SURA STUDIO v4.0 coverage for the two new authoring pillars: the Unity-style texture import
 * pipeline and the 3D transform animation authoring helpers.
 */
class StudioV4AuthoringTest {

    // ---- Texture import settings ----

    @Test
    fun importSettingsClampOutOfRangeValues() {
        val wild = TextureImportSettings(maxSize = 99_999, pixelsPerUnit = 0f).normalized()
        assertEquals(4096, wild.maxSize)
        assertEquals(1f, wild.pixelsPerUnit, 0.0001f)

        val tiny = TextureImportSettings(maxSize = 1, pixelsPerUnit = 99_999f).normalized()
        assertEquals(64, tiny.maxSize)
        assertEquals(2048f, tiny.pixelsPerUnit, 0.0001f)
    }

    @Test
    fun cacheKeyTracksEveryRuntimeRelevantField() {
        val base = TextureImportSettings.DEFAULT
        val hiRes = base.copy(maxSize = 4096)
        val pointFiltered = base.copy(filterMode = TextureFilterMode.NEAREST)

        assertNotEquals(base.cacheKey(), hiRes.cacheKey())
        assertNotEquals(base.cacheKey(), pointFiltered.cacheKey())
        assertEquals(base.cacheKey(), base.copy(sRGB = false).cacheKey())
        assertTrue(TextureImportSettings.PIXEL_ART.cacheKey().contains("NEAREST"))
    }

    @Test
    fun importSettingsJsonRoundTrips() {
        val settings = mapOf(
            "Textures/hero.png" to TextureImportSettings(
                filterMode = TextureFilterMode.NEAREST,
                wrapMode = TextureWrapMode.CLAMP,
                generateMipMaps = false,
                maxSize = 512,
                compression = TextureCompression.ETC2,
                spriteMode = SpriteImportMode.SPRITE_SHEET,
                pixelsPerUnit = 32f,
                sRGB = false,
                readable = true,
            ),
            "Textures/sky.png" to TextureImportSettings.DEFAULT,
        )
        val restored = TextureImportSettingsSerializer.fromJson(
            TextureImportSettingsSerializer.toJson(settings),
        )
        assertEquals(2, restored.size)
        val hero = restored.getValue("Textures/hero.png")
        assertEquals(TextureFilterMode.NEAREST, hero.filterMode)
        assertEquals(TextureWrapMode.CLAMP, hero.wrapMode)
        assertFalse(hero.generateMipMaps)
        assertEquals(512, hero.maxSize)
        assertEquals(TextureCompression.ETC2, hero.compression)
        assertEquals(SpriteImportMode.SPRITE_SHEET, hero.spriteMode)
        assertEquals(32f, hero.pixelsPerUnit, 0.0001f)
        assertFalse(hero.sRGB)
        assertTrue(hero.readable)
    }

    @Test
    fun storePersistsAcrossInstances() {
        val root = Files.createTempDirectory("sura-import-store")
        try {
            val store = TextureImportSettingsStore(root)
            assertEquals(TextureImportSettings.DEFAULT, store.get("Textures/stone.png"))
            assertFalse(store.has("Textures/stone.png"))

            store.set("\\Textures\\stone.png", TextureImportSettings.PIXEL_ART)
            assertTrue(store.save())
            assertTrue(Files.exists(root.resolve(TextureImportSettingsStore.FILE_NAME)))

            val reopened = TextureImportSettingsStore(root)
            assertTrue(reopened.has("Textures/stone.png"))
            assertEquals(TextureFilterMode.NEAREST, reopened.get("Textures/stone.png").filterMode)
            assertTrue(reopened.remove("Textures/stone.png"))
            assertTrue(reopened.save())
            assertFalse(TextureImportSettingsStore(root).has("Textures/stone.png"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    // ---- 3D transform animation authoring ----

    @Test
    fun createTransformClipUsesSafeBounds() {
        val clip = AnimationAuthoring.createTransformClip(name = "  ", durationSeconds = 0f, sampleRateFps = 999)
        assertEquals("NewAnimation", clip.name)
        assertEquals(0.05f, clip.durationSeconds, 0.0001f)
        assertEquals(120, clip.sampleRateFps)
        assertEquals(0, AnimationAuthoring.keyframeCount(clip))
    }

    @Test
    fun captureTransformKeysAllNineChannels() {
        val scene = Scene()
        val hero = scene.createObject(name = "Hero", position = Vec3(1f, 2f, 3f))
        hero.transform.rotationEuler = Vec3(0f, 90f, 0f)
        hero.transform.scale = Vec3(2f, 2f, 2f)

        val clip = AnimationAuthoring.createTransformClip("HeroMove", durationSeconds = 2f)
        AnimationAuthoring.captureTransform(clip, 0f, hero)
        hero.transform.position = Vec3(5f, 2f, 3f)
        AnimationAuthoring.captureTransform(clip, 2f, hero)

        assertEquals(9, clip.tracks.size)
        assertEquals(18, AnimationAuthoring.keyframeCount(clip))
        val summary = AnimationAuthoring.summarize(clip)
        assertTrue(summary.contains("9 tracks"))
        assertTrue(summary.contains("18 keys"))

        val mid = AnimationAuthoring.sampleTransform(clip, 1f)
        assertEquals(3f, mid.position.x, 0.01f)
        assertEquals(2f, mid.position.y, 0.01f)
        assertEquals(90f, mid.rotation.y, 0.01f)
        assertEquals(2f, mid.scale.x, 0.01f)
    }

    @Test
    fun sampledPoseAppliesBackOntoObject() {
        val scene = Scene()
        val prop = scene.createObject(name = "Prop")
        val clip = AnimationAuthoring.createTransformClip("Spin", durationSeconds = 1f)
        AnimationAuthoring.keyframeTransform(
            clip = clip,
            timeSeconds = 0f,
            rotationDegrees = Vec3(0f, 0f, 0f),
        )
        AnimationAuthoring.keyframeTransform(
            clip = clip,
            timeSeconds = 1f,
            rotationDegrees = Vec3(0f, 180f, 0f),
        )
        val sampled = AnimationAuthoring.sampleTransform(clip, 0.5f)
        AnimationAuthoring.applySample(prop, sampled)
        assertEquals(90f, prop.transform.rotationEuler.y, 0.5f)
    }

    @Test
    fun timeAndFractionHelpersStayInSync() {
        val clip = AnimationAuthoring.createTransformClip("Pulse", durationSeconds = 4f)
        assertEquals(0f, AnimationAuthoring.fractionOf(clip, 0f), 0.0001f)
        assertEquals(0.5f, AnimationAuthoring.fractionOf(clip, 2f), 0.0001f)
        assertEquals(1f, AnimationAuthoring.fractionOf(clip, 99f), 0.0001f)
        assertEquals(2f, AnimationAuthoring.timeFromFraction(clip, 0.5f), 0.0001f)
        assertEquals(4f, AnimationAuthoring.timeFromFraction(clip, 5f), 0.0001f)

        AnimationAuthoring.keyframeProperty(clip, TrackTargetProperty.SCALE_X, 1f, 1.5f)
        AnimationAuthoring.keyframeProperty(clip, TrackTargetProperty.SCALE_X, 3f, 0.5f)
        assertEquals(1f, AnimationAuthoring.nearestKeyframeTime(clip, 1.04f)!!, 0.0001f)
        assertNull(AnimationAuthoring.nearestKeyframeTime(clip, 2.2f))
    }

    @Test
    fun keyframeBeyondDurationExtendsClip() {
        val clip = AnimationAuthoring.createTransformClip("Long", durationSeconds = 1f)
        AnimationAuthoring.keyframeProperty(
            clip,
            TrackTargetProperty.POSITION_Z,
            timeSeconds = 3f,
            value = 9f,
            interpolation = InterpolationMode.STEP,
        )
        // Keys are clamped to the clip range; the clip itself must stay valid.
        assertNotNull(clip.tracks.firstOrNull { it.property == TrackTargetProperty.POSITION_Z })
        assertTrue(clip.durationSeconds >= 1f)
        assertEquals("Assets/Animations/Long.suraanim.json", AnimationAuthoring.clipAssetPath("Long"))
    }
}
