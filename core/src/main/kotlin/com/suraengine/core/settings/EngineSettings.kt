package com.suraengine.core.settings

import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue

data class ThemeSettings(
    var presetName: String = "Sura Dark Charcoal",
    var mainBackgroundHex: String = "#202329",
    var panelBackgroundHex: String = "#292D34",
    var secondaryPanelHex: String = "#303640",
    var borderHex: String = "#414750",
    var primaryTextHex: String = "#E0E5EC",
    var secondaryTextHex: String = "#AAB5C2",
    var accentHex: String = "#4A7AB5",
    var compactUiScale: Float = 1.0f,
)

data class EditorLayoutSettings(
    var leftPanelWidthDp: Int = 220,
    var rightPanelWidthDp: Int = 240,
    var bottomPanelHeightDp: Int = 156,
    var leftPanelExpanded: Boolean = true,
    var rightPanelExpanded: Boolean = true,
    var bottomPanelExpanded: Boolean = true,
    var showGrid: Boolean = true,
    var gridSpacing: Float = 1.0f,
    var snapToGrid: Boolean = false,
    var snapStep: Float = 0.5f,
    var angleSnapDegrees: Float = 15f,
    var showCameraPreview: Boolean = true,
)

data class GraphicsSettings(
    var targetFps: Int = 60,
    var enableVsync: Boolean = true,
    var msaaSamples: Int = 0,
    var showFpsOverlay: Boolean = true,
    var batterySaverInEditMode: Boolean = true,
    var debugPhysicsOverlay: Boolean = false,
    var defaultPixelArtFilter: Boolean = true,
    // ---- v4.0 renderer performance ----
    var frustumCulling: Boolean = true,
    var drawDistance: Float = 260f,
    var shadowDistance: Float = 96f,
    var maxTextureSize: Int = 2048,
    // ---- v4.1 quality tiers ----
    var preset: String = "HIGH",
    var shadowResolution: Int = 1024,
    var renderScale: Float = 1f,
    var lodBias: Float = 1f,
    var autoPreset: Boolean = true,
)

data class InputSettings(
    var touchGizmoHitRadiusDp: Int = 44,
    var pinchZoomSensitivity: Float = 1.0f,
    var panSensitivity: Float = 1.0f,
    var orbitSensitivity3D: Float = 0.35f,
    var showVirtualControlsInPlay: Boolean = true,
    var enableGamepadControllers: Boolean = true,
)

data class AiSettings(
    var enabled: Boolean = true,
    var providerId: String = "offline", // "offline", "openai_compatible", "anthropic"
    var endpointUrl: String = "https://api.openai.com/v1/chat/completions",
    var modelName: String = "gpt-4o-mini",
    var requireReviewBeforeApply: Boolean = true,
    // API key is NEVER stored here in plain settings JSON; stored in Android Keystore via SecureCredentialStore.
)

data class BuildDefaultSettings(
    var defaultMinSdk: Int = 24,
    var defaultTargetSdk: Int = 35,
    var preferredBackend: String = "companion_export", // "companion_export" or "remote_service"
    var remoteBuildServerUrl: String = "",
)

data class StorageSettings(
    var workspaceRootPath: String = "",
    var autoSaveEnabled: Boolean = true,
    var autoSaveIntervalSeconds: Int = 60,
    var maxRecoverySnapshots: Int = 5,
)

data class EngineSettings(
    var schemaVersion: Int = 1,
    val theme: ThemeSettings = ThemeSettings(),
    val layout: EditorLayoutSettings = EditorLayoutSettings(),
    val graphics: GraphicsSettings = GraphicsSettings(),
    val input: InputSettings = InputSettings(),
    val ai: AiSettings = AiSettings(),
    val build: BuildDefaultSettings = BuildDefaultSettings(),
    val storage: StorageSettings = StorageSettings(),
) {
    companion object {
        const val ENGINE_NAME = "SURA STUDIO"
        const val ENGINE_VERSION = "4.1.0"
        const val RUNTIME_BACKEND = "libGDX 1.13.1 + OpenGL ES 3.0 + Box2D + 3D Physics + G3D Shadows + 3D Audio"
    }
}

object EngineSettingsSerializer {
    fun toJson(settings: EngineSettings, pretty: Boolean = true): String {
        val root = JsonValue.JObject()
            .put("format", "sura-settings")
            .put("schemaVersion", settings.schemaVersion)
            .put(
                "theme",
                JsonValue.JObject()
                    .put("presetName", settings.theme.presetName)
                    .put("mainBackgroundHex", settings.theme.mainBackgroundHex)
                    .put("panelBackgroundHex", settings.theme.panelBackgroundHex)
                    .put("secondaryPanelHex", settings.theme.secondaryPanelHex)
                    .put("borderHex", settings.theme.borderHex)
                    .put("primaryTextHex", settings.theme.primaryTextHex)
                    .put("secondaryTextHex", settings.theme.secondaryTextHex)
                    .put("accentHex", settings.theme.accentHex)
                    .put("compactUiScale", settings.theme.compactUiScale),
            )
            .put(
                "layout",
                JsonValue.JObject()
                    .put("leftPanelWidthDp", settings.layout.leftPanelWidthDp)
                    .put("rightPanelWidthDp", settings.layout.rightPanelWidthDp)
                    .put("bottomPanelHeightDp", settings.layout.bottomPanelHeightDp)
                    .put("leftPanelExpanded", settings.layout.leftPanelExpanded)
                    .put("rightPanelExpanded", settings.layout.rightPanelExpanded)
                    .put("bottomPanelExpanded", settings.layout.bottomPanelExpanded)
                    .put("showGrid", settings.layout.showGrid)
                    .put("gridSpacing", settings.layout.gridSpacing)
                    .put("snapToGrid", settings.layout.snapToGrid)
                    .put("snapStep", settings.layout.snapStep)
                    .put("angleSnapDegrees", settings.layout.angleSnapDegrees)
                    .put("showCameraPreview", settings.layout.showCameraPreview),
            )
            .put(
                "graphics",
                JsonValue.JObject()
                    .put("targetFps", settings.graphics.targetFps)
                    .put("enableVsync", settings.graphics.enableVsync)
                    .put("msaaSamples", settings.graphics.msaaSamples)
                    .put("showFpsOverlay", settings.graphics.showFpsOverlay)
                    .put("batterySaverInEditMode", settings.graphics.batterySaverInEditMode)
                    .put("debugPhysicsOverlay", settings.graphics.debugPhysicsOverlay)
                    .put("defaultPixelArtFilter", settings.graphics.defaultPixelArtFilter)
                    .put("frustumCulling", settings.graphics.frustumCulling)
                    .put("drawDistance", settings.graphics.drawDistance)
                    .put("shadowDistance", settings.graphics.shadowDistance)
                    .put("maxTextureSize", settings.graphics.maxTextureSize)
                    .put("preset", settings.graphics.preset)
                    .put("shadowResolution", settings.graphics.shadowResolution)
                    .put("renderScale", settings.graphics.renderScale.toDouble())
                    .put("lodBias", settings.graphics.lodBias.toDouble())
                    .put("autoPreset", settings.graphics.autoPreset),
            )
            .put(
                "input",
                JsonValue.JObject()
                    .put("touchGizmoHitRadiusDp", settings.input.touchGizmoHitRadiusDp)
                    .put("pinchZoomSensitivity", settings.input.pinchZoomSensitivity)
                    .put("panSensitivity", settings.input.panSensitivity)
                    .put("orbitSensitivity3D", settings.input.orbitSensitivity3D)
                    .put("showVirtualControlsInPlay", settings.input.showVirtualControlsInPlay)
                    .put("enableGamepadControllers", settings.input.enableGamepadControllers),
            )
            .put(
                "ai",
                JsonValue.JObject()
                    .put("enabled", settings.ai.enabled)
                    .put("providerId", settings.ai.providerId)
                    .put("endpointUrl", settings.ai.endpointUrl)
                    .put("modelName", settings.ai.modelName)
                    .put("requireReviewBeforeApply", settings.ai.requireReviewBeforeApply),
            )
            .put(
                "build",
                JsonValue.JObject()
                    .put("defaultMinSdk", settings.build.defaultMinSdk)
                    .put("defaultTargetSdk", settings.build.defaultTargetSdk)
                    .put("preferredBackend", settings.build.preferredBackend)
                    .put("remoteBuildServerUrl", settings.build.remoteBuildServerUrl),
            )
            .put(
                "storage",
                JsonValue.JObject()
                    .put("workspaceRootPath", settings.storage.workspaceRootPath)
                    .put("autoSaveEnabled", settings.storage.autoSaveEnabled)
                    .put("autoSaveIntervalSeconds", settings.storage.autoSaveIntervalSeconds)
                    .put("maxRecoverySnapshots", settings.storage.maxRecoverySnapshots),
            )
        return JsonCodec.stringify(root, pretty)
    }

    fun fromJson(json: String): EngineSettings {
        val root = JsonCodec.parseObject(json)
        val s = EngineSettings(schemaVersion = root.int("schemaVersion", 1))
        root.obj("theme")?.let { t ->
            s.theme.presetName = t.string("presetName", s.theme.presetName)
            s.theme.mainBackgroundHex = t.string("mainBackgroundHex", s.theme.mainBackgroundHex)
            s.theme.panelBackgroundHex = t.string("panelBackgroundHex", s.theme.panelBackgroundHex)
            s.theme.secondaryPanelHex = t.string("secondaryPanelHex", s.theme.secondaryPanelHex)
            s.theme.borderHex = t.string("borderHex", s.theme.borderHex)
            s.theme.primaryTextHex = t.string("primaryTextHex", s.theme.primaryTextHex)
            s.theme.secondaryTextHex = t.string("secondaryTextHex", s.theme.secondaryTextHex)
            s.theme.accentHex = t.string("accentHex", s.theme.accentHex)
            s.theme.compactUiScale = t.float("compactUiScale", s.theme.compactUiScale)
        }
        root.obj("layout")?.let { l ->
            s.layout.leftPanelWidthDp = l.int("leftPanelWidthDp", s.layout.leftPanelWidthDp)
            s.layout.rightPanelWidthDp = l.int("rightPanelWidthDp", s.layout.rightPanelWidthDp)
            s.layout.bottomPanelHeightDp = l.int("bottomPanelHeightDp", s.layout.bottomPanelHeightDp)
            s.layout.leftPanelExpanded = l.bool("leftPanelExpanded", s.layout.leftPanelExpanded)
            s.layout.rightPanelExpanded = l.bool("rightPanelExpanded", s.layout.rightPanelExpanded)
            s.layout.bottomPanelExpanded = l.bool("bottomPanelExpanded", s.layout.bottomPanelExpanded)
            s.layout.showGrid = l.bool("showGrid", s.layout.showGrid)
            s.layout.gridSpacing = l.float("gridSpacing", s.layout.gridSpacing)
            s.layout.snapToGrid = l.bool("snapToGrid", s.layout.snapToGrid)
            s.layout.snapStep = l.float("snapStep", s.layout.snapStep)
            s.layout.angleSnapDegrees = l.float("angleSnapDegrees", s.layout.angleSnapDegrees)
            s.layout.showCameraPreview = l.bool("showCameraPreview", s.layout.showCameraPreview)
        }
        root.obj("graphics")?.let { g ->
            s.graphics.targetFps = g.int("targetFps", s.graphics.targetFps)
            s.graphics.enableVsync = g.bool("enableVsync", s.graphics.enableVsync)
            s.graphics.msaaSamples = g.int("msaaSamples", s.graphics.msaaSamples)
            s.graphics.showFpsOverlay = g.bool("showFpsOverlay", s.graphics.showFpsOverlay)
            s.graphics.batterySaverInEditMode = g.bool("batterySaverInEditMode", s.graphics.batterySaverInEditMode)
            s.graphics.debugPhysicsOverlay = g.bool("debugPhysicsOverlay", s.graphics.debugPhysicsOverlay)
            s.graphics.defaultPixelArtFilter = g.bool("defaultPixelArtFilter", s.graphics.defaultPixelArtFilter)
            s.graphics.frustumCulling = g.bool("frustumCulling", s.graphics.frustumCulling)
            s.graphics.drawDistance = g.float("drawDistance", s.graphics.drawDistance).coerceIn(40f, 4000f)
            s.graphics.shadowDistance = g.float("shadowDistance", s.graphics.shadowDistance).coerceIn(10f, 600f)
            s.graphics.maxTextureSize = g.int("maxTextureSize", s.graphics.maxTextureSize).coerceIn(256, 4096)
            s.graphics.preset = g.string("preset", s.graphics.preset)
            s.graphics.shadowResolution = g.int("shadowResolution", s.graphics.shadowResolution).coerceIn(256, 4096)
            s.graphics.renderScale = g.float("renderScale", s.graphics.renderScale).coerceIn(0.5f, 1f)
            s.graphics.lodBias = g.float("lodBias", s.graphics.lodBias).coerceIn(0.5f, 3f)
            s.graphics.autoPreset = g.bool("autoPreset", s.graphics.autoPreset)
        }
        root.obj("input")?.let { i ->
            s.input.touchGizmoHitRadiusDp = i.int("touchGizmoHitRadiusDp", s.input.touchGizmoHitRadiusDp)
            s.input.pinchZoomSensitivity = i.float("pinchZoomSensitivity", s.input.pinchZoomSensitivity)
            s.input.panSensitivity = i.float("panSensitivity", s.input.panSensitivity)
            s.input.orbitSensitivity3D = i.float("orbitSensitivity3D", s.input.orbitSensitivity3D)
            s.input.showVirtualControlsInPlay = i.bool("showVirtualControlsInPlay", s.input.showVirtualControlsInPlay)
            s.input.enableGamepadControllers = i.bool("enableGamepadControllers", s.input.enableGamepadControllers)
        }
        root.obj("ai")?.let { a ->
            s.ai.enabled = a.bool("enabled", s.ai.enabled)
            s.ai.providerId = a.string("providerId", s.ai.providerId)
            s.ai.endpointUrl = a.string("endpointUrl", s.ai.endpointUrl)
            s.ai.modelName = a.string("modelName", s.ai.modelName)
            s.ai.requireReviewBeforeApply = a.bool("requireReviewBeforeApply", s.ai.requireReviewBeforeApply)
        }
        root.obj("build")?.let { b ->
            s.build.defaultMinSdk = b.int("defaultMinSdk", s.build.defaultMinSdk)
            s.build.defaultTargetSdk = b.int("defaultTargetSdk", s.build.defaultTargetSdk)
            s.build.preferredBackend = b.string("preferredBackend", s.build.preferredBackend)
            s.build.remoteBuildServerUrl = b.string("remoteBuildServerUrl", s.build.remoteBuildServerUrl)
        }
        root.obj("storage")?.let { st ->
            s.storage.workspaceRootPath = st.string("workspaceRootPath", s.storage.workspaceRootPath)
            s.storage.autoSaveEnabled = st.bool("autoSaveEnabled", s.storage.autoSaveEnabled)
            s.storage.autoSaveIntervalSeconds = st.int("autoSaveIntervalSeconds", s.storage.autoSaveIntervalSeconds)
            s.storage.maxRecoverySnapshots = st.int("maxRecoverySnapshots", s.storage.maxRecoverySnapshots)
        }
        return s
    }
}

/**
 * Unity-style graphics tiers. `applyPreset` only touches knobs the renderer actually honours
 * (MSAA at surface creation, shadow-map size, draw/shadow distance, texture budget, culling),
 * so the presets cannot promise effects the pipeline does not implement.
 */
enum class GraphicsPreset(val displayName: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
    ULTRA("Ultra"),
    CUSTOM("Custom"),
}

fun GraphicsSettings.applyPreset(preset: GraphicsPreset): GraphicsSettings = apply {
    when (preset) {
        GraphicsPreset.LOW -> {
            msaaSamples = 0
            drawDistance = 140f
            shadowDistance = 48f
            maxTextureSize = 1024
            shadowResolution = 512
            frustumCulling = true
            renderScale = 0.75f
            lodBias = 1.6f
        }
        GraphicsPreset.MEDIUM -> {
            msaaSamples = 0
            drawDistance = 200f
            shadowDistance = 72f
            maxTextureSize = 2048
            shadowResolution = 1024
            frustumCulling = true
            renderScale = 0.9f
            lodBias = 1.3f
        }
        GraphicsPreset.HIGH -> {
            msaaSamples = 2
            drawDistance = 300f
            shadowDistance = 110f
            maxTextureSize = 2048
            shadowResolution = 1024
            frustumCulling = true
            renderScale = 1f
            lodBias = 1f
        }
        GraphicsPreset.ULTRA -> {
            msaaSamples = 4
            drawDistance = 420f
            shadowDistance = 180f
            maxTextureSize = 4096
            shadowResolution = 2048
            frustumCulling = true
            renderScale = 1f
            lodBias = 0.8f
        }
        GraphicsPreset.CUSTOM -> Unit
    }
    this.preset = preset.name
}
