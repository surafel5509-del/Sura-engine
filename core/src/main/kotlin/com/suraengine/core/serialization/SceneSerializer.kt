package com.suraengine.core.serialization

import com.suraengine.core.components.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Rect2
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.PrefabAsset
import com.suraengine.core.scene.Scene
import com.suraengine.core.scene.SceneTransitionType

object SceneSerializer {
    fun toJson(scene: Scene, pretty: Boolean = true): String =
        JsonCodec.stringify(encodeScene(scene), pretty)

    fun fromJson(json: String): Scene {
        val root = JsonCodec.parseObject(json)
        return decodeScene(root)
    }

    fun prefabToJson(prefab: PrefabAsset, pretty: Boolean = true): String {
        val obj = JsonValue.JObject()
            .put("format", "sura-prefab")
            .put("schemaVersion", Scene.CURRENT_SCHEMA_VERSION)
            .put("name", prefab.name)
            .put("rootObjectId", prefab.rootObjectId)
        val arr = JsonValue.JArray()
        for (go in prefab.objects) arr.add(encodeGameObject(go))
        obj.put("objects", arr)
        return JsonCodec.stringify(obj, pretty)
    }

    fun prefabFromJson(json: String): PrefabAsset {
        val obj = JsonCodec.parseObject(json)
        val name = obj.string("name", "Prefab")
        val rootId = obj.string("rootObjectId")
        val list = obj.array("objects")?.items?.mapNotNull { it as? JsonValue.JObject }?.map { decodeGameObject(it) }
            ?: emptyList()
        return PrefabAsset(name = name, rootObjectId = rootId, objects = list)
    }

    fun encodeScene(scene: Scene): JsonValue.JObject {
        val root = JsonValue.JObject()
            .put("format", "sura-scene")
            .put("schemaVersion", scene.schemaVersion)
            .put("id", scene.id)
            .put("name", scene.name)
            .put("dimensionMode", scene.dimensionMode.name)
            .put("gravity2D", encodeVec2(scene.gravity2D))
            .put("ambientLight", encodeColor(scene.ambientLight))
            .put("clearColor", encodeColor(scene.clearColor))
            .put("transitionType", scene.transitionType.name)
            .put("transitionDuration", scene.transitionDuration)

        val rootsArr = JsonValue.JArray()
        scene.rootIds.forEach { rootsArr.add(it) }
        root.put("rootIds", rootsArr)

        val objsArr = JsonValue.JArray()
        scene.allInHierarchyOrder().forEach { objsArr.add(encodeGameObject(it)) }
        root.put("objects", objsArr)
        return root
    }

    fun decodeScene(obj: JsonValue.JObject): Scene {
        val version = obj.int("schemaVersion", 1)
        require(version in 1..Scene.CURRENT_SCHEMA_VERSION) {
            "Unsupported SURA scene schema version: $version (max supported ${Scene.CURRENT_SCHEMA_VERSION})"
        }
        val scene = Scene(
            id = obj.string("id", "scene-root"),
            name = obj.string("name", "UntitledScene"),
            schemaVersion = version,
            dimensionMode = runCatching { DimensionMode.valueOf(obj.string("dimensionMode", "MODE_2D")) }
                .getOrDefault(DimensionMode.MODE_2D),
            gravity2D = obj.obj("gravity2D")?.let { decodeVec2(it) } ?: Vec2(0f, -9.81f),
            ambientLight = obj.obj("ambientLight")?.let { decodeColor(it) } ?: ColorRgba(0.35f, 0.37f, 0.42f, 1f),
            clearColor = obj.obj("clearColor")?.let { decodeColor(it) } ?: ColorRgba.CHARCOAL_BG,
            transitionType = runCatching { SceneTransitionType.valueOf(obj.string("transitionType", "FADE_BLACK")) }
                .getOrDefault(SceneTransitionType.FADE_BLACK),
            transitionDuration = obj.float("transitionDuration", 0.35f),
        )

        val decodedObjects = obj.array("objects")?.items
            ?.mapNotNull { it as? JsonValue.JObject }
            ?.map { decodeGameObject(it) }
            ?: emptyList()

        for (go in decodedObjects) {
            scene.objects[go.id] = go
        }

        val roots = obj.array("rootIds")?.items?.mapNotNull { (it as? JsonValue.JString)?.value } ?: emptyList()
        if (roots.isNotEmpty()) {
            roots.filter { scene.objects.containsKey(it) }.forEach { scene.rootIds.add(it) }
        } else {
            decodedObjects.filter { it.parentId == null }.forEach { scene.rootIds.add(it.id) }
        }
        return scene
    }

    fun encodeGameObject(go: GameObject): JsonValue.JObject {
        val obj = JsonValue.JObject()
            .put("id", go.id)
            .put("name", go.name)
            .put("active", go.active)
            .put("tag", go.tag)
            .put("layer", go.layer)
            .put("parentId", go.parentId)
            .put("prefabSourcePath", go.prefabSourcePath)

        val childrenArr = JsonValue.JArray()
        go.childIds.forEach { childrenArr.add(it) }
        obj.put("childIds", childrenArr)

        val compsArr = JsonValue.JArray()
        go.components.forEach { compsArr.add(encodeComponent(it)) }
        obj.put("components", compsArr)
        return obj
    }

    fun decodeGameObject(obj: JsonValue.JObject): GameObject {
        val children = obj.array("childIds")?.items
            ?.mapNotNull { (it as? JsonValue.JString)?.value }
            ?.toMutableList() ?: mutableListOf()
        val comps = obj.array("components")?.items
            ?.mapNotNull { it as? JsonValue.JObject }
            ?.mapNotNull { decodeComponent(it) }
            ?.toMutableList() ?: mutableListOf()

        return GameObject(
            id = obj.string("id"),
            name = obj.string("name", "GameObject"),
            active = obj.bool("active", true),
            tag = obj.string("tag", "Untagged"),
            layer = obj.int("layer", 0),
            parentId = obj.nullableString("parentId"),
            childIds = children,
            components = comps,
            prefabSourcePath = obj.nullableString("prefabSourcePath"),
        )
    }

    fun encodeComponent(c: SuraComponent): JsonValue.JObject {
        val o = JsonValue.JObject()
            .put("type", c.typeId)
            .put("enabled", c.enabled)
        when (c) {
            is TransformComponent -> {
                o.put("position", encodeVec3(c.position))
                o.put("rotationEuler", encodeVec3(c.rotationEuler))
                o.put("scale", encodeVec3(c.scale))
            }
            is SpriteRendererComponent -> {
                o.put("textureAssetPath", c.textureAssetPath)
                o.put("atlasAssetPath", c.atlasAssetPath)
                o.put("atlasRegionName", c.atlasRegionName)
                o.put("color", encodeColor(c.color))
                o.put("width", c.width)
                o.put("height", c.height)
                o.put("flipX", c.flipX)
                o.put("flipY", c.flipY)
                o.put("sortingLayer", c.sortingLayer)
                o.put("sortingOrder", c.sortingOrder)
                o.put("spriteSheetRows", c.spriteSheetRows)
                o.put("spriteSheetCols", c.spriteSheetCols)
                o.put("frameIndex", c.frameIndex)
                o.put("filterMode", c.filterMode.name)
                o.put("wrapMode", c.wrapMode.name)
                o.put("tilingX", c.tilingX)
                o.put("tilingY", c.tilingY)
                o.put("offsetX", c.offsetX)
                o.put("offsetY", c.offsetY)
            }
            is MeshRendererComponent -> {
                o.put("primitiveType", c.primitiveType.name)
                o.put("modelAssetPath", c.modelAssetPath)
                o.put("diffuseColor", encodeColor(c.diffuseColor))
                o.put("specularColor", encodeColor(c.specularColor))
                o.put("shininess", c.shininess)
                o.put("diffuseTexturePath", c.diffuseTexturePath)
                o.put("filterMode", c.filterMode.name)
                o.put("tilingX", c.tilingX)
                o.put("tilingY", c.tilingY)
                o.put("opacity", c.opacity)
                o.put("castShadows", c.castShadows)
                o.put("wireframe", c.wireframe)
                o.put("animationName", c.animationName)
            }
            is CameraComponent -> {
                o.put("projection", c.projection.name)
                o.put("orthographicSize", c.orthographicSize)
                o.put("fieldOfView", c.fieldOfView)
                o.put("nearClip", c.nearClip)
                o.put("farClip", c.farClip)
                o.put("clearColor", encodeColor(c.clearColor))
                o.put("isMainCamera", c.isMainCamera)
                o.put("viewportRect", encodeRect(c.viewportRect))
            }
            is LightComponent -> {
                o.put("lightType", c.lightType.name)
                o.put("color", encodeColor(c.color))
                o.put("intensity", c.intensity)
                o.put("range", c.range)
                o.put("spotAngle", c.spotAngle)
                o.put("direction", encodeVec3(c.direction))
            }
            is Rigidbody2DComponent -> {
                o.put("bodyType", c.bodyType.name)
                o.put("mass", c.mass)
                o.put("gravityScale", c.gravityScale)
                o.put("linearDamping", c.linearDamping)
                o.put("angularDamping", c.angularDamping)
                o.put("fixedRotation", c.fixedRotation)
                o.put("bullet", c.bullet)
                o.put("linearVelocity", encodeVec2(c.linearVelocity))
                o.put("angularVelocity", c.angularVelocity)
            }
            is Collider2DComponent -> {
                o.put("shape", c.shape.name)
                o.put("size", encodeVec2(c.size))
                o.put("radius", c.radius)
                o.put("offset", encodeVec2(c.offset))
                o.put("density", c.density)
                o.put("friction", c.friction)
                o.put("restitution", c.restitution)
                o.put("isSensor", c.isSensor)
                val verts = JsonValue.JArray()
                c.polygonVertices.forEach { verts.add(encodeVec2(it)) }
                o.put("polygonVertices", verts)
            }
            is Collider3DComponent -> {
                o.put("shape", c.shape.name)
                o.put("size", encodeVec3(c.size))
                o.put("radius", c.radius)
                o.put("offset", encodeVec3(c.offset))
                o.put("isTrigger", c.isTrigger)
            }
            is AudioSourceComponent -> {
                o.put("audioAssetPath", c.audioAssetPath)
                o.put("isMusic", c.isMusic)
                o.put("volume", c.volume)
                o.put("pitch", c.pitch)
                o.put("loop", c.loop)
                o.put("playOnAwake", c.playOnAwake)
                o.put("spatial2D", c.spatial2D)
                o.put("maxDistance", c.maxDistance)
            }
            is AnimatorComponent -> {
                o.put("animationClipPath", c.animationClipPath)
                o.put("defaultClipName", c.defaultClipName)
                o.put("speed", c.speed)
                o.put("loop", c.loop)
                o.put("playOnAwake", c.playOnAwake)
            }
            is ParticleEmitterComponent -> {
                o.put("maxParticles", c.maxParticles)
                o.put("emissionRate", c.emissionRate)
                o.put("lifetime", c.lifetime)
                o.put("startSize", c.startSize)
                o.put("endSize", c.endSize)
                o.put("startColor", encodeColor(c.startColor))
                o.put("endColor", encodeColor(c.endColor))
                o.put("velocityMin", encodeVec2(c.velocityMin))
                o.put("velocityMax", encodeVec2(c.velocityMax))
                o.put("gravity", encodeVec2(c.gravity))
                o.put("textureAssetPath", c.textureAssetPath)
                o.put("looping", c.looping)
                o.put("playing", c.playing)
            }
            is ScriptComponent -> {
                o.put("scriptAssetPath", c.scriptAssetPath)
                o.put("className", c.className)
                val props = JsonValue.JObject()
                c.properties.forEach { (k, v) -> props.put(k, v) }
                o.put("properties", props)
            }
            is TileMapComponent -> {
                o.put("tileWidth", c.tileWidth)
                o.put("tileHeight", c.tileHeight)
                o.put("columns", c.columns)
                o.put("rows", c.rows)
                o.put("tilesetAssetPath", c.tilesetAssetPath)
                o.put("tilesetCols", c.tilesetCols)
                o.put("tilesetRows", c.tilesetRows)
                val layersArr = JsonValue.JArray()
                for (layer in c.layers) {
                    val lo = JsonValue.JObject()
                        .put("name", layer.name)
                        .put("visible", layer.visible)
                        .put("opacity", layer.opacity)
                    val tilesObj = JsonValue.JObject()
                    layer.tiles.forEach { (k, v) -> tilesObj.put(k, v) }
                    lo.put("tiles", tilesObj)
                    layersArr.add(lo)
                }
                o.put("layers", layersArr)
            }
            is ParallaxComponent -> {
                o.put("textureAssetPath", c.textureAssetPath)
                o.put("scrollFactorX", c.scrollFactorX)
                o.put("scrollFactorY", c.scrollFactorY)
                o.put("repeatX", c.repeatX)
                o.put("repeatY", c.repeatY)
                o.put("sortingOrder", c.sortingOrder)
                o.put("tint", encodeColor(c.tint))
            }
        }
        return o
    }

    fun decodeComponent(o: JsonValue.JObject): SuraComponent? {
        val enabled = o.bool("enabled", true)
        return when (o.string("type")) {
            TransformComponent.TYPE_ID -> TransformComponent(
                position = o.obj("position")?.let { decodeVec3(it) } ?: Vec3.ZERO,
                rotationEuler = o.obj("rotationEuler")?.let { decodeVec3(it) } ?: Vec3.ZERO,
                scale = o.obj("scale")?.let { decodeVec3(it) } ?: Vec3.ONE,
                enabled = enabled,
            )
            SpriteRendererComponent.TYPE_ID -> SpriteRendererComponent(
                textureAssetPath = o.string("textureAssetPath"),
                atlasAssetPath = o.string("atlasAssetPath"),
                atlasRegionName = o.string("atlasRegionName"),
                color = o.obj("color")?.let { decodeColor(it) } ?: ColorRgba.WHITE,
                width = o.float("width", 1f),
                height = o.float("height", 1f),
                flipX = o.bool("flipX", false),
                flipY = o.bool("flipY", false),
                sortingLayer = o.string("sortingLayer", "Default"),
                sortingOrder = o.int("sortingOrder", 0),
                spriteSheetRows = o.int("spriteSheetRows", 1).coerceAtLeast(1),
                spriteSheetCols = o.int("spriteSheetCols", 1).coerceAtLeast(1),
                frameIndex = o.int("frameIndex", 0).coerceAtLeast(0),
                filterMode = runCatching { TextureFilterMode.valueOf(o.string("filterMode", "NEAREST")) }
                    .getOrDefault(TextureFilterMode.NEAREST),
                wrapMode = runCatching { TextureWrapMode.valueOf(o.string("wrapMode", "CLAMP")) }
                    .getOrDefault(TextureWrapMode.CLAMP),
                tilingX = o.float("tilingX", 1f).coerceAtLeast(0.05f),
                tilingY = o.float("tilingY", 1f).coerceAtLeast(0.05f),
                offsetX = o.float("offsetX", 0f),
                offsetY = o.float("offsetY", 0f),
                enabled = enabled,
            )
            MeshRendererComponent.TYPE_ID -> MeshRendererComponent(
                primitiveType = runCatching { PrimitiveMeshType.valueOf(o.string("primitiveType", "BOX")) }
                    .getOrDefault(PrimitiveMeshType.BOX),
                modelAssetPath = o.string("modelAssetPath"),
                diffuseColor = o.obj("diffuseColor")?.let { decodeColor(it) } ?: ColorRgba.fromHex("#7D8DA3"),
                specularColor = o.obj("specularColor")?.let { decodeColor(it) } ?: ColorRgba.fromHex("#C8D2DE"),
                shininess = o.float("shininess", 16f),
                diffuseTexturePath = o.string("diffuseTexturePath"),
                filterMode = runCatching { TextureFilterMode.valueOf(o.string("filterMode", "LINEAR")) }
                    .getOrDefault(TextureFilterMode.LINEAR),
                tilingX = o.float("tilingX", 1f).coerceAtLeast(0.05f),
                tilingY = o.float("tilingY", 1f).coerceAtLeast(0.05f),
                opacity = o.float("opacity", 1f),
                castShadows = o.bool("castShadows", true),
                wireframe = o.bool("wireframe", false),
                animationName = o.string("animationName"),
                enabled = enabled,
            )
            CameraComponent.TYPE_ID -> CameraComponent(
                projection = runCatching { CameraProjection.valueOf(o.string("projection", "ORTHOGRAPHIC")) }
                    .getOrDefault(CameraProjection.ORTHOGRAPHIC),
                orthographicSize = o.float("orthographicSize", 10f),
                fieldOfView = o.float("fieldOfView", 60f),
                nearClip = o.float("nearClip", 0.1f),
                farClip = o.float("farClip", 300f),
                clearColor = o.obj("clearColor")?.let { decodeColor(it) } ?: ColorRgba.CHARCOAL_BG,
                isMainCamera = o.bool("isMainCamera", true),
                viewportRect = o.obj("viewportRect")?.let { decodeRect(it) } ?: Rect2(0f, 0f, 1f, 1f),
                enabled = enabled,
            )
            LightComponent.TYPE_ID -> LightComponent(
                lightType = runCatching { LightType.valueOf(o.string("lightType", "DIRECTIONAL")) }
                    .getOrDefault(LightType.DIRECTIONAL),
                color = o.obj("color")?.let { decodeColor(it) } ?: ColorRgba.fromHex("#FFF6E5"),
                intensity = o.float("intensity", 1f),
                range = o.float("range", 12f),
                spotAngle = o.float("spotAngle", 45f),
                direction = o.obj("direction")?.let { decodeVec3(it) } ?: Vec3(-0.4f, -1f, -0.3f),
                enabled = enabled,
            )
            Rigidbody2DComponent.TYPE_ID -> Rigidbody2DComponent(
                bodyType = runCatching { PhysicsBodyType.valueOf(o.string("bodyType", "DYNAMIC")) }
                    .getOrDefault(PhysicsBodyType.DYNAMIC),
                mass = o.float("mass", 1f),
                gravityScale = o.float("gravityScale", 1f),
                linearDamping = o.float("linearDamping", 0.05f),
                angularDamping = o.float("angularDamping", 0.05f),
                fixedRotation = o.bool("fixedRotation", false),
                bullet = o.bool("bullet", false),
                linearVelocity = o.obj("linearVelocity")?.let { decodeVec2(it) } ?: Vec2.ZERO,
                angularVelocity = o.float("angularVelocity", 0f),
                enabled = enabled,
            )
            Collider2DComponent.TYPE_ID -> Collider2DComponent(
                shape = runCatching { ColliderShape2D.valueOf(o.string("shape", "BOX")) }
                    .getOrDefault(ColliderShape2D.BOX),
                size = o.obj("size")?.let { decodeVec2(it) } ?: Vec2(1f, 1f),
                radius = o.float("radius", 0.5f),
                offset = o.obj("offset")?.let { decodeVec2(it) } ?: Vec2.ZERO,
                density = o.float("density", 1f),
                friction = o.float("friction", 0.4f),
                restitution = o.float("restitution", 0.1f),
                isSensor = o.bool("isSensor", false),
                polygonVertices = o.array("polygonVertices")?.items
                    ?.mapNotNull { it as? JsonValue.JObject }
                    ?.map { decodeVec2(it) }
                    ?.toMutableList() ?: mutableListOf(Vec2(-0.5f, -0.5f), Vec2(0.5f, -0.5f), Vec2(0f, 0.5f)),
                enabled = enabled,
            )
            Collider3DComponent.TYPE_ID -> Collider3DComponent(
                shape = runCatching { ColliderShape3D.valueOf(o.string("shape", "BOX")) }
                    .getOrDefault(ColliderShape3D.BOX),
                size = o.obj("size")?.let { decodeVec3(it) } ?: Vec3(1f, 1f, 1f),
                radius = o.float("radius", 0.5f),
                offset = o.obj("offset")?.let { decodeVec3(it) } ?: Vec3.ZERO,
                isTrigger = o.bool("isTrigger", false),
                enabled = enabled,
            )
            AudioSourceComponent.TYPE_ID -> AudioSourceComponent(
                audioAssetPath = o.string("audioAssetPath"),
                isMusic = o.bool("isMusic", false),
                volume = o.float("volume", 1f),
                pitch = o.float("pitch", 1f),
                loop = o.bool("loop", false),
                playOnAwake = o.bool("playOnAwake", false),
                spatial2D = o.bool("spatial2D", false),
                maxDistance = o.float("maxDistance", 20f),
                enabled = enabled,
            )
            AnimatorComponent.TYPE_ID -> AnimatorComponent(
                animationClipPath = o.string("animationClipPath"),
                defaultClipName = o.string("defaultClipName"),
                speed = o.float("speed", 1f),
                loop = o.bool("loop", true),
                playOnAwake = o.bool("playOnAwake", true),
                enabled = enabled,
            )
            ParticleEmitterComponent.TYPE_ID -> ParticleEmitterComponent(
                maxParticles = o.int("maxParticles", 64),
                emissionRate = o.float("emissionRate", 16f),
                lifetime = o.float("lifetime", 1.2f),
                startSize = o.float("startSize", 0.25f),
                endSize = o.float("endSize", 0.02f),
                startColor = o.obj("startColor")?.let { decodeColor(it) } ?: ColorRgba.fromHex("#E0A85C", 0.9f),
                endColor = o.obj("endColor")?.let { decodeColor(it) } ?: ColorRgba.fromHex("#4A7AB5", 0.0f),
                velocityMin = o.obj("velocityMin")?.let { decodeVec2(it) } ?: Vec2(-1.5f, 1f),
                velocityMax = o.obj("velocityMax")?.let { decodeVec2(it) } ?: Vec2(1.5f, 3.5f),
                gravity = o.obj("gravity")?.let { decodeVec2(it) } ?: Vec2(0f, -2.5f),
                textureAssetPath = o.string("textureAssetPath"),
                looping = o.bool("looping", true),
                playing = o.bool("playing", true),
                enabled = enabled,
            )
            ScriptComponent.TYPE_ID -> {
                val map = LinkedHashMap<String, String>()
                o.obj("properties")?.fields?.forEach { (k, v) ->
                    if (v is JsonValue.JString) map[k] = v.value
                }
                ScriptComponent(
                    scriptAssetPath = o.string("scriptAssetPath"),
                    className = o.string("className"),
                    properties = map,
                    enabled = enabled,
                )
            }
            TileMapComponent.TYPE_ID -> {
                val layers = o.array("layers")?.items?.mapNotNull { it as? JsonValue.JObject }?.map { lo ->
                    val tiles = LinkedHashMap<String, Int>()
                    lo.obj("tiles")?.fields?.forEach { (k, v) ->
                        if (v is JsonValue.JNumber) tiles[k] = v.value.toInt()
                    }
                    TileLayer(
                        name = lo.string("name", "Layer"),
                        visible = lo.bool("visible", true),
                        opacity = lo.float("opacity", 1f),
                        tiles = tiles,
                    )
                }?.toMutableList() ?: mutableListOf(TileLayer("Ground"))
                TileMapComponent(
                    tileWidth = o.float("tileWidth", 1f),
                    tileHeight = o.float("tileHeight", 1f),
                    columns = o.int("columns", 32),
                    rows = o.int("rows", 18),
                    tilesetAssetPath = o.string("tilesetAssetPath"),
                    tilesetCols = o.int("tilesetCols", 8),
                    tilesetRows = o.int("tilesetRows", 8),
                    layers = layers,
                    enabled = enabled,
                )
            }
            ParallaxComponent.TYPE_ID -> ParallaxComponent(
                textureAssetPath = o.string("textureAssetPath"),
                scrollFactorX = o.float("scrollFactorX", 0.5f),
                scrollFactorY = o.float("scrollFactorY", 0.2f),
                repeatX = o.bool("repeatX", true),
                repeatY = o.bool("repeatY", false),
                sortingOrder = o.int("sortingOrder", -10),
                tint = o.obj("tint")?.let { decodeColor(it) } ?: ColorRgba.WHITE,
                enabled = enabled,
            )
            else -> null
        }
    }

    internal fun encodeVec2(v: Vec2): JsonValue.JObject =
        JsonValue.JObject().put("x", v.x).put("y", v.y)

    internal fun decodeVec2(o: JsonValue.JObject): Vec2 =
        Vec2(o.float("x", 0f), o.float("y", 0f))

    internal fun encodeVec3(v: Vec3): JsonValue.JObject =
        JsonValue.JObject().put("x", v.x).put("y", v.y).put("z", v.z)

    internal fun decodeVec3(o: JsonValue.JObject): Vec3 =
        Vec3(o.float("x", 0f), o.float("y", 0f), o.float("z", 0f))

    internal fun encodeColor(c: ColorRgba): JsonValue.JObject =
        JsonValue.JObject().put("r", c.r).put("g", c.g).put("b", c.b).put("a", c.a)

    internal fun decodeColor(o: JsonValue.JObject): ColorRgba =
        ColorRgba(o.float("r", 1f), o.float("g", 1f), o.float("b", 1f), o.float("a", 1f))

    internal fun encodeRect(r: Rect2): JsonValue.JObject =
        JsonValue.JObject().put("x", r.x).put("y", r.y).put("w", r.width).put("h", r.height)

    internal fun decodeRect(o: JsonValue.JObject): Rect2 =
        Rect2(o.float("x", 0f), o.float("y", 0f), o.float("w", 1f), o.float("h", 1f))
}
