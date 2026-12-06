package com.suraengine.core.components

import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Rect2
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3

enum class PrimitiveMeshType {
    BOX,
    SPHERE,
    CYLINDER,
    CONE,
    PLANE,
    CAPSULE,
    TORUS,
    PYRAMID,
    CUSTOM_MODEL,
}

enum class MaterialShadingMode {
    LIT_PBR,
    UNLIT,
    FLAT,
    WIREFRAME,
}

enum class SkyPreset(val displayName: String) {
    SUNNY_DAY("Sunny Day"),
    GOLDEN_SUNSET("Golden Sunset"),
    NIGHT_STARFIELD("Night Starfield"),
    OVERCAST_STUDIO("Overcast Studio"),
    CYBERPUNK_NEON("Cyberpunk Neon"),
}

enum class AudioBus {
    MASTER,
    SFX,
    MUSIC,
    AMBIENT,
    VEHICLE,
}

enum class CameraProjection {
    ORTHOGRAPHIC,
    PERSPECTIVE,
}

enum class LightType {
    DIRECTIONAL,
    POINT,
    SPOT,
    LIGHT_2D_RADIAL,
}

enum class PhysicsBodyType {
    DYNAMIC,
    KINEMATIC,
    STATIC,
}

enum class ColliderShape2D {
    BOX,
    CIRCLE,
    POLYGON,
}

enum class ColliderShape3D {
    BOX,
    SPHERE,
    CAPSULE,
    MESH_BOUNDS,
}

enum class TextureFilterMode {
    NEAREST,
    LINEAR,
    MIPMAP_LINEAR,
}

enum class TextureWrapMode {
    CLAMP,
    REPEAT,
    MIRRORED_REPEAT,
}

data class TileLayer(
    var name: String = "Ground",
    var visible: Boolean = true,
    var opacity: Float = 1f,
    var tiles: MutableMap<String, Int> = LinkedHashMap(), // key: "col,row" -> tileId
) {
    fun setTile(col: Int, row: Int, tileId: Int) {
        val key = "$col,$row"
        if (tileId < 0) tiles.remove(key) else tiles[key] = tileId
    }

    fun getTile(col: Int, row: Int): Int = tiles["$col,$row"] ?: -1

    fun deepCopy(): TileLayer = TileLayer(
        name = name,
        visible = visible,
        opacity = opacity,
        tiles = LinkedHashMap(tiles),
    )
}

sealed class SuraComponent {
    abstract val typeId: String
    abstract var enabled: Boolean
    abstract fun deepCopy(): SuraComponent
}

data class TransformComponent(
    var position: Vec3 = Vec3.ZERO,
    var rotationEuler: Vec3 = Vec3.ZERO,
    var scale: Vec3 = Vec3.ONE,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): TransformComponent = TransformComponent(
        position = position.copyOf(),
        rotationEuler = rotationEuler.copyOf(),
        scale = scale.copyOf(),
        enabled = enabled,
    )

    companion object {
        const val TYPE_ID = "Transform"
    }
}

data class SpriteRendererComponent(
    var textureAssetPath: String = "",
    var atlasAssetPath: String = "",
    var atlasRegionName: String = "",
    var color: ColorRgba = ColorRgba.WHITE,
    var width: Float = 1f,
    var height: Float = 1f,
    var flipX: Boolean = false,
    var flipY: Boolean = false,
    var sortingLayer: String = "Default",
    var sortingOrder: Int = 0,
    var spriteSheetRows: Int = 1,
    var spriteSheetCols: Int = 1,
    var frameIndex: Int = 0,
    var filterMode: TextureFilterMode = TextureFilterMode.NEAREST,
    var wrapMode: TextureWrapMode = TextureWrapMode.CLAMP,
    var tilingX: Float = 1f,
    var tilingY: Float = 1f,
    var offsetX: Float = 0f,
    var offsetY: Float = 0f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): SpriteRendererComponent = copy(color = color.copyOf())

    companion object {
        const val TYPE_ID = "SpriteRenderer"
    }
}

data class MeshRendererComponent(
    var primitiveType: PrimitiveMeshType = PrimitiveMeshType.BOX,
    var modelAssetPath: String = "",
    var diffuseColor: ColorRgba = ColorRgba.fromHex("#7D8DA3"),
    var specularColor: ColorRgba = ColorRgba.fromHex("#C8D2DE"),
    var emissiveColor: ColorRgba = ColorRgba(0f, 0f, 0f, 1f),
    var emissiveIntensity: Float = 0f,
    var metallic: Float = 0.15f,
    var roughness: Float = 0.55f,
    var shininess: Float = 24f,
    var diffuseTexturePath: String = "",
    var normalMapPath: String = "",
    var filterMode: TextureFilterMode = TextureFilterMode.MIPMAP_LINEAR,
    var wrapMode: TextureWrapMode = TextureWrapMode.REPEAT,
    var tilingX: Float = 1f,
    var tilingY: Float = 1f,
    var uvOffsetX: Float = 0f,
    var uvOffsetY: Float = 0f,
    var opacity: Float = 1f,
    var castShadows: Boolean = true,
    var receiveShadows: Boolean = true,
    var doubleSided: Boolean = false,
    var shadingMode: MaterialShadingMode = MaterialShadingMode.LIT_PBR,
    var wireframe: Boolean = false,
    var animationName: String = "",
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): MeshRendererComponent = copy(
        diffuseColor = diffuseColor.copyOf(),
        specularColor = specularColor.copyOf(),
        emissiveColor = emissiveColor.copyOf(),
    )

    companion object {
        const val TYPE_ID = "MeshRenderer"
    }
}

data class CameraComponent(
    var projection: CameraProjection = CameraProjection.ORTHOGRAPHIC,
    var orthographicSize: Float = 10f,
    var fieldOfView: Float = 60f,
    var nearClip: Float = 0.1f,
    var farClip: Float = 500f,
    var clearColor: ColorRgba = ColorRgba.CHARCOAL_BG,
    var isMainCamera: Boolean = true,
    var viewportRect: Rect2 = Rect2(0f, 0f, 1f, 1f),
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): CameraComponent = copy(
        clearColor = clearColor.copyOf(),
        viewportRect = viewportRect.copyOf(),
    )

    companion object {
        const val TYPE_ID = "Camera"
    }
}

data class LightComponent(
    var lightType: LightType = LightType.DIRECTIONAL,
    var color: ColorRgba = ColorRgba.fromHex("#FFF6E5"),
    var intensity: Float = 1.2f,
    var range: Float = 18f,
    var spotAngle: Float = 45f,
    var innerSpotAngle: Float = 25f,
    var direction: Vec3 = Vec3(-0.45f, -1.0f, -0.35f),
    var castShadows: Boolean = true,
    var shadowBias: Float = 0.004f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): LightComponent = copy(
        color = color.copyOf(),
        direction = direction.copyOf(),
    )

    companion object {
        const val TYPE_ID = "Light"
    }
}

data class Rigidbody2DComponent(
    var bodyType: PhysicsBodyType = PhysicsBodyType.DYNAMIC,
    var mass: Float = 1f,
    var gravityScale: Float = 1f,
    var linearDamping: Float = 0.05f,
    var angularDamping: Float = 0.05f,
    var fixedRotation: Boolean = false,
    var bullet: Boolean = false,
    var linearVelocity: Vec2 = Vec2.ZERO,
    var angularVelocity: Float = 0f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): Rigidbody2DComponent = copy(
        linearVelocity = linearVelocity.copyOf(),
    )

    companion object {
        const val TYPE_ID = "Rigidbody2D"
    }
}

data class Collider2DComponent(
    var shape: ColliderShape2D = ColliderShape2D.BOX,
    var size: Vec2 = Vec2(1f, 1f),
    var radius: Float = 0.5f,
    var offset: Vec2 = Vec2.ZERO,
    var density: Float = 1f,
    var friction: Float = 0.4f,
    var restitution: Float = 0.1f,
    var isSensor: Boolean = false,
    var polygonVertices: MutableList<Vec2> = mutableListOf(
        Vec2(-0.5f, -0.5f),
        Vec2(0.5f, -0.5f),
        Vec2(0f, 0.5f),
    ),
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): Collider2DComponent = copy(
        size = size.copyOf(),
        offset = offset.copyOf(),
        polygonVertices = polygonVertices.map { it.copyOf() }.toMutableList(),
    )

    companion object {
        const val TYPE_ID = "Collider2D"
    }
}

data class Rigidbody3DComponent(
    var bodyType: PhysicsBodyType = PhysicsBodyType.DYNAMIC,
    var mass: Float = 1f,
    var drag: Float = 0.08f,
    var angularDrag: Float = 0.15f,
    var gravityScale: Float = 1f,
    var useGravity: Boolean = true,
    var freezeRotationX: Boolean = false,
    var freezeRotationY: Boolean = false,
    var freezeRotationZ: Boolean = false,
    var linearVelocity: Vec3 = Vec3.ZERO,
    var angularVelocity: Vec3 = Vec3.ZERO,
    var friction: Float = 0.45f,
    var bounciness: Float = 0.12f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): Rigidbody3DComponent = copy(
        linearVelocity = linearVelocity.copyOf(),
        angularVelocity = angularVelocity.copyOf(),
    )

    companion object {
        const val TYPE_ID = "Rigidbody3D"
    }
}

data class Collider3DComponent(
    var shape: ColliderShape3D = ColliderShape3D.BOX,
    var size: Vec3 = Vec3(1f, 1f, 1f),
    var radius: Float = 0.5f,
    var offset: Vec3 = Vec3.ZERO,
    var friction: Float = 0.45f,
    var restitution: Float = 0.1f,
    var isTrigger: Boolean = false,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): Collider3DComponent = copy(
        size = size.copyOf(),
        offset = offset.copyOf(),
    )

    companion object {
        const val TYPE_ID = "Collider3D"
    }
}

data class AudioSourceComponent(
    var audioAssetPath: String = "",
    var isMusic: Boolean = false,
    var volume: Float = 1f,
    var pitch: Float = 1f,
    var loop: Boolean = false,
    var playOnAwake: Boolean = false,
    var spatial2D: Boolean = false,
    var spatial3D: Boolean = false,
    var minDistance: Float = 2f,
    var maxDistance: Float = 45f,
    var rolloffFactor: Float = 1.0f,
    var dopplerLevel: Float = 0.4f,
    var pan: Float = 0f,
    var bus: AudioBus = AudioBus.SFX,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): AudioSourceComponent = copy()

    companion object {
        const val TYPE_ID = "AudioSource"
    }
}

data class AudioListenerComponent(
    var masterVolume: Float = 1.0f,
    var sfxVolume: Float = 1.0f,
    var musicVolume: Float = 0.8f,
    var ambientVolume: Float = 0.7f,
    var vehicleVolume: Float = 0.9f,
    var dopplerScale: Float = 1.0f,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): AudioListenerComponent = copy()

    companion object {
        const val TYPE_ID = "AudioListener"
    }
}

data class AnimatorComponent(
    /** 2D timeline clip (`Assets/Animations/*.suraanim.json`) applied to the object transform. */
    var animationClipPath: String = "",
    var defaultClipName: String = "",
    var speed: Float = 1f,
    var loop: Boolean = true,
    var playOnAwake: Boolean = true,
    var currentTime: Float = 0f,
    var isPlaying: Boolean = false,
    override var enabled: Boolean = true,
    /**
     * 3D skeletal clip assets (`Assets/Animations3D/*.suraanim3d.json`) this animator owns.
     * When the object also has a custom model, the first clip starts on awake and every clip is
     * addressable by name at runtime (state machine or script).
     */
    var skeletalClipPaths: List<String> = emptyList(),
    /**
     * Optional animation state machine (`Assets/Animations3D/<name>.states.json`). When present the
     * animator evaluates transitions (idle → walk → run, …) instead of looping one clip.
     */
    var stateMachinePath: String = "",
    /** Seconds spent cross-fading into a newly requested clip. 0 = hard cut. */
    var crossFadeSeconds: Float = 0.2f,
    /** Move the game object by the root bone's animated translation (locomotion without root-motion drift). */
    var applyRootMotion: Boolean = false,
    /** Bone (node name) that carries locomotion motion for [applyRootMotion]. */
    var rootMotionBone: String = "Hips",
    /** Normalised speed that drives the state machine's `speed` parameter. */
    var locomotionSpeedScale: Float = 1f,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): AnimatorComponent = copy(skeletalClipPaths = skeletalClipPaths.toList())

    /** All clip paths, 2D first, de-duplicated; empty entries dropped. */
    fun allClipPaths(): List<String> = buildList {
        if (animationClipPath.isNotBlank()) add(animationClipPath)
        addAll(skeletalClipPaths.filter { it.isNotBlank() })
    }.distinct()

    val hasSkeletalClips: Boolean get() = skeletalClipPaths.any { it.isNotBlank() }

    companion object {
        const val TYPE_ID = "Animator"
    }
}

data class ParticleEmitterComponent(
    var maxParticles: Int = 64,
    var emissionRate: Float = 16f,
    var lifetime: Float = 1.2f,
    var startSize: Float = 0.25f,
    var endSize: Float = 0.02f,
    var startColor: ColorRgba = ColorRgba.fromHex("#E0A85C", 0.9f),
    var endColor: ColorRgba = ColorRgba.fromHex("#4A7AB5", 0.0f),
    var velocityMin: Vec2 = Vec2(-1.5f, 1.0f),
    var velocityMax: Vec2 = Vec2(1.5f, 3.5f),
    var gravity: Vec2 = Vec2(0f, -2.5f),
    var textureAssetPath: String = "",
    var looping: Boolean = true,
    var playing: Boolean = true,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): ParticleEmitterComponent = copy(
        startColor = startColor.copyOf(),
        endColor = endColor.copyOf(),
        velocityMin = velocityMin.copyOf(),
        velocityMax = velocityMax.copyOf(),
        gravity = gravity.copyOf(),
    )

    companion object {
        const val TYPE_ID = "ParticleEmitter"
    }
}

data class ScriptComponent(
    var scriptAssetPath: String = "",
    var className: String = "",
    var properties: MutableMap<String, String> = LinkedHashMap(),
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): ScriptComponent = copy(
        properties = LinkedHashMap(properties),
    )

    companion object {
        const val TYPE_ID = "Script"
    }
}

data class TileMapComponent(
    var tileWidth: Float = 1f,
    var tileHeight: Float = 1f,
    var columns: Int = 32,
    var rows: Int = 18,
    var tilesetAssetPath: String = "",
    var tilesetCols: Int = 8,
    var tilesetRows: Int = 8,
    var layers: MutableList<TileLayer> = mutableListOf(TileLayer("Ground")),
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): TileMapComponent = copy(
        layers = layers.map { it.deepCopy() }.toMutableList(),
    )

    companion object {
        const val TYPE_ID = "TileMap"
    }
}

data class ParallaxComponent(
    var textureAssetPath: String = "",
    var scrollFactorX: Float = 0.5f,
    var scrollFactorY: Float = 0.2f,
    var repeatX: Boolean = true,
    var repeatY: Boolean = false,
    var sortingOrder: Int = -10,
    var tint: ColorRgba = ColorRgba.WHITE,
    override var enabled: Boolean = true,
) : SuraComponent() {
    override val typeId: String = TYPE_ID

    override fun deepCopy(): ParallaxComponent = copy(tint = tint.copyOf())

    companion object {
        const val TYPE_ID = "Parallax"
    }
}
