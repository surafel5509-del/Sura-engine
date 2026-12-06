package com.suraengine.core.assets

import com.suraengine.core.components.TextureFilterMode
import com.suraengine.core.components.TextureWrapMode
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Platform texture compression hint stored with the asset (applied by the build pipeline). */
enum class TextureCompression {
    AUTO,
    NONE,
    ETC2,
    ASTC,
}

/** How a PNG is interpreted when it is dragged into the scene. */
enum class SpriteImportMode {
    SINGLE,
    SPRITE_SHEET,
    MULTIPLE,
}

/**
 * SURA STUDIO v4.0 per-asset texture import settings (Unity-style import pipeline).
 *
 * `filterMode`, `wrapMode`, `generateMipMaps` and `maxSize` are enforced at runtime by
 * `GdxAssetCache`; `compression`, `spriteMode`, `pixelsPerUnit` and `sRGB` are authored metadata
 * consumed by the export pipeline and the sprite tooling.
 */
data class TextureImportSettings(
    var filterMode: TextureFilterMode = TextureFilterMode.MIPMAP_LINEAR,
    var wrapMode: TextureWrapMode = TextureWrapMode.REPEAT,
    var generateMipMaps: Boolean = true,
    var maxSize: Int = 2048,
    var compression: TextureCompression = TextureCompression.AUTO,
    var spriteMode: SpriteImportMode = SpriteImportMode.SINGLE,
    var pixelsPerUnit: Float = 100f,
    var sRGB: Boolean = true,
    var readable: Boolean = false,
) {
    /** Clamps every field into a hardware-safe range; always call before persisting. */
    fun normalized(): TextureImportSettings = copy(
        maxSize = maxSize.coerceIn(64, 4096),
        pixelsPerUnit = pixelsPerUnit.coerceIn(1f, 2048f),
    )

    /** Stable cache key so the runtime can detect a settings change without reloading blindly. */
    fun cacheKey(): String =
        "${filterMode.name}|${wrapMode.name}|$generateMipMaps|$maxSize|${compression.name}"

    /** Human summary used by the import dialog header and the asset browser tooltip. */
    fun summary(): String {
        val mip = if (generateMipMaps) " + mips" else ""
        return "${filterMode.name.lowercase().replace('_', ' ')}$mip · ${wrapMode.name.lowercase().replace('_', ' ')} · ≤${maxSize}px"
    }

    companion object {
        val DEFAULT = TextureImportSettings()

        /** Sensible defaults for crisp pixel art. */
        val PIXEL_ART = TextureImportSettings(
            filterMode = TextureFilterMode.NEAREST,
            wrapMode = TextureWrapMode.CLAMP,
            generateMipMaps = false,
            maxSize = 1024,
            compression = TextureCompression.NONE,
            sRGB = false,
        )
    }
}

object TextureImportSettingsSerializer {
    fun toJson(settingsByPath: Map<String, TextureImportSettings>, pretty: Boolean = true): String {
        val root = JsonValue.JObject()
            .put("format", "sura-texture-import")
            .put("schemaVersion", 1)
        val arr = JsonValue.JArray()
        for ((path, s) in settingsByPath.toSortedMap()) {
            arr.add(
                JsonValue.JObject()
                    .put("path", path)
                    .put("filterMode", s.filterMode.name)
                    .put("wrapMode", s.wrapMode.name)
                    .put("mipmaps", s.generateMipMaps)
                    .put("maxSize", s.maxSize)
                    .put("compression", s.compression.name)
                    .put("spriteMode", s.spriteMode.name)
                    .put("pixelsPerUnit", s.pixelsPerUnit)
                    .put("sRGB", s.sRGB)
                    .put("readable", s.readable),
            )
        }
        root.put("assets", arr)
        return JsonCodec.stringify(root, pretty)
    }

    fun fromJson(json: String): Map<String, TextureImportSettings> {
        if (json.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, TextureImportSettings>()
        runCatching {
            val root = JsonCodec.parseObject(json)
            root.array("assets")?.items?.forEach { item ->
                val o = item as? JsonValue.JObject ?: return@forEach
                val path = o.string("path", "")
                if (path.isBlank()) return@forEach
                out[path] = TextureImportSettings(
                    filterMode = runCatching { TextureFilterMode.valueOf(o.string("filterMode", "MIPMAP_LINEAR")) }
                        .getOrDefault(TextureFilterMode.MIPMAP_LINEAR),
                    wrapMode = runCatching { TextureWrapMode.valueOf(o.string("wrapMode", "REPEAT")) }
                        .getOrDefault(TextureWrapMode.REPEAT),
                    generateMipMaps = o.bool("mipmaps", true),
                    maxSize = o.int("maxSize", 2048),
                    compression = runCatching { TextureCompression.valueOf(o.string("compression", "AUTO")) }
                        .getOrDefault(TextureCompression.AUTO),
                    spriteMode = runCatching { SpriteImportMode.valueOf(o.string("spriteMode", "SINGLE")) }
                        .getOrDefault(SpriteImportMode.SINGLE),
                    pixelsPerUnit = o.float("pixelsPerUnit", 100f),
                    sRGB = o.bool("sRGB", true),
                    readable = o.bool("readable", false),
                ).normalized()
            }
        }
        return out
    }
}

/**
 * Project-scoped texture import database persisted to `Assets/ImportSettings.json`.
 * Load is lazy and cached; [save] writes atomically through a temp file.
 */
class TextureImportSettingsStore(private val projectRoot: Path) {
    private val cache = LinkedHashMap<String, TextureImportSettings>()
    private var loaded = false

    private val file: Path get() = projectRoot.resolve(FILE_NAME)

    fun load(): Map<String, TextureImportSettings> {
        if (!loaded) {
            loaded = true
            if (Files.exists(file)) {
                runCatching {
                    val text = String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                    cache.putAll(TextureImportSettingsSerializer.fromJson(text))
                }
            }
        }
        return cache
    }

    fun all(): Map<String, TextureImportSettings> = LinkedHashMap(load())

    fun get(relativePath: String): TextureImportSettings =
        load()[normalize(relativePath)] ?: TextureImportSettings.DEFAULT

    fun has(relativePath: String): Boolean = load().containsKey(normalize(relativePath))

    fun set(relativePath: String, settings: TextureImportSettings): TextureImportSettingsStore {
        load()
        cache[normalize(relativePath)] = settings.normalized()
        return this
    }

    fun remove(relativePath: String): Boolean {
        load()
        return cache.remove(normalize(relativePath)) != null
    }

    fun save(): Boolean = runCatching {
        load()
        Files.createDirectories(file.parent)
        val tmp = projectRoot.resolve("$FILE_NAME.tmp")
        Files.write(tmp, TextureImportSettingsSerializer.toJson(cache).toByteArray(StandardCharsets.UTF_8))
        Files.move(
            tmp,
            file,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
        true
    }.getOrDefault(false)

    private fun normalize(relativePath: String): String = relativePath.replace('\\', '/').trimStart('/')

    companion object {
        const val FILE_NAME = "Assets/ImportSettings.json"
    }
}
