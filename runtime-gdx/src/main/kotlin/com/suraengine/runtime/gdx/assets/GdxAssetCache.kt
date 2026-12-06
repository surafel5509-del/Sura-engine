package com.suraengine.runtime.gdx.assets

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureAtlas
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.loader.G3dModelLoader
import com.badlogic.gdx.graphics.g3d.loader.ObjLoader
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.JsonReader
import com.badlogic.gdx.utils.UBJsonReader
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.animation3d.AnimationClip3D
import com.suraengine.core.assets.TextureImportSettings
import com.suraengine.core.assets.gltf.GlbAsset
import com.suraengine.core.assets.gltf.GlbImportManifest
import com.suraengine.core.assets.gltf.GlbManifestStore
import com.suraengine.core.assets.gltf.GlbReader
import com.suraengine.core.assets.gltf.GlbTextureRef
import com.suraengine.core.assets.gltf.GlbFormatException
import com.suraengine.core.models.ProceduralMesh3D
import com.suraengine.core.components.TextureFilterMode
import com.suraengine.core.components.TextureWrapMode
import java.nio.file.Files
import java.nio.file.Path

/**
 * Memory-safe libGDX asset cache managing Textures (with per-sprite Filter/Wrap/MipMap settings),
 * TextureAtlases, FreeType BitmapFonts, procedural 3D primitives, and OBJ / G3DJ / G3DB models.
 */
class GdxAssetCache : Disposable {
    private var projectRoot: Path? = null

    private data class CachedTexture(
        val texture: Texture,
        val hasMipMaps: Boolean,
        var lastFilter: TextureFilterMode,
        var lastWrap: TextureWrapMode,
        var settingsKey: String = "legacy",
    )

    private val textures = LinkedHashMap<String, CachedTexture>()
    private val atlases = LinkedHashMap<String, TextureAtlas>()
    private val models = LinkedHashMap<String, Model>()
    private val glbModels = LinkedHashMap<String, GlbModelBuilder.BuiltGlbModel>()
    /** Textures decoded straight from a GLB's embedded image bufferViews. */
    private val embeddedTextures = LinkedHashMap<String, Texture>()
    /** GPU texture budget, pushed in from `EngineSettings.graphics.maxTextureSize`. */
    var textureSizeBudget: Int = 2048
    /** Last texture failure (path + reason) so the console can explain a missing texture. */
    var lastTextureError: String? = null
        private set
    private val glbAssets = LinkedHashMap<String, GlbAsset>()
    private var manifestStore: GlbManifestStore? = null
    /** Parsed 3D animation clips (`Assets/Animations3D/<name>.suraanim3d.json`), keyed by project path. */
    private val animationClips3D = LinkedHashMap<String, AnimationClip3D>()
    /** Human-readable reason the last 3D clip load failed (null when it succeeded). */
    var lastClip3DError: String? = null
        private set
    private val primitiveModels = LinkedHashMap<PrimitiveMeshType, Model>()
    private val fonts = LinkedHashMap<String, BitmapFont>()

    private val objLoader = ObjLoader()
    private val g3djLoader = G3dModelLoader(JsonReader())
    private val g3dbLoader = G3dModelLoader(UBJsonReader())
    private val modelBuilder = ModelBuilder()

    private var whitePixelTexture: Texture? = null
    private var defaultHudFont: BitmapFont? = null

    /** Project directory the cache reads assets from (null until a project is opened). */
    fun projectDirectory(): Path? = projectRoot

    /**
     * Loads an engine 3D clip from the project. Missing/malformed files return null and set
     * [lastClip3DError] so the console can explain the failure instead of silently freezing.
     */
    fun getAnimationClip3D(relativePath: String): AnimationClip3D? {
        animationClips3D[relativePath]?.let { return it }
        val root = projectRoot ?: return null
        val file = runCatching { root.resolve(relativePath) }.getOrNull() ?: return null
        if (!Files.exists(file)) {
            lastClip3DError = "Clip not found: $relativePath"
            return null
        }
        val parsed = runCatching {
            AnimationClip3D.fromJsonString(String(Files.readAllBytes(file), Charsets.UTF_8))
        }.getOrElse { ex ->
            lastClip3DError = "Clip '$relativePath' is invalid: ${ex.message}"
            return null
        }
        animationClips3D[relativePath] = parsed
        return parsed
    }

    fun getAnimationClips3D(paths: List<String>): List<AnimationClip3D> =
        paths.mapNotNull { path -> getAnimationClip3D(path) }

    fun invalidateAnimationClip(relativePath: String) {
        animationClips3D.remove(relativePath)
    }

    fun setProjectRoot(root: Path?) {
        if (projectRoot != root) {
            clearProjectResources()
            projectRoot = root
            manifestStore = root?.let { GlbManifestStore(it) }
        } else if (manifestStore == null) {
            manifestStore = root?.let { GlbManifestStore(it) }
        }
    }

    fun getLoadedTextureCount(): Int = textures.size

    fun getEstimatedTextureMemoryKb(): Int {
        var bytes = 0L
        for (entry in textures.values) {
            val t = entry.texture
            bytes += t.width.toLong() * t.height.toLong() * 4L
        }
        return (bytes / 1024L).toInt()
    }

    fun getWhitePixel(): Texture {
        return whitePixelTexture ?: run {
            val pixmap = Pixmap(1, 1, Pixmap.Format.RGBA8888).apply {
                setColor(Color.WHITE)
                fill()
            }
            Texture(pixmap).also {
                pixmap.dispose()
                whitePixelTexture = it
            }
        }
    }

    fun resolveFileHandle(relativePath: String): FileHandle? {
        if (relativePath.isBlank()) return null
        val root = projectRoot ?: return null
        val safeRoot = root.normalize()
        val cleaned = relativePath.replace('\\', '/').trimStart('/')
        val direct = safeRoot.resolve(cleaned).normalize()
        if (direct.startsWith(safeRoot)) {
            val directHandle = Gdx.files.absolute(direct.toAbsolutePath().toString())
            if (directHandle.exists()) return directHandle
        }
        // Android's filesystem is case-sensitive, but authored script/scene paths often
        // differ in case ("assets/audio/footstep.wav" vs "Assets/Audio/Footstep.wav").
        // Walk the tree segment by segment, preferring an exact match then a case-insensitive one.
        val resolved = resolveCaseInsensitive(safeRoot, cleaned) ?: return null
        val handle = Gdx.files.absolute(resolved.toAbsolutePath().toString())
        return if (handle.exists()) handle else null
    }

    private fun resolveCaseInsensitive(root: Path, relativePath: String): Path? {
        var current = root
        val segments = relativePath.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) return null
        for (segment in segments) {
            if (segment == "..") return null
            val exact = current.resolve(segment)
            current = when {
                exact.toFile().exists() -> exact
                else -> {
                    val children = current.toFile().listFiles() ?: return null
                    val match = children.firstOrNull { it.name.equals(segment, ignoreCase = true) } ?: return null
                    match.toPath()
                }
            }
        }
        val normalized = current.normalize()
        return if (normalized.startsWith(root)) normalized else null
    }

    /**
     * Optional per-project import-settings resolver installed by the runtime. When present every
     * texture load (2D sprites, 3D materials, thumbnails) automatically honours the asset's
     * import settings.
     */
    var importSettingsProvider: ((String) -> TextureImportSettings?)? = null

    fun getTexture(
        relativePath: String,
        filterMode: TextureFilterMode = TextureFilterMode.NEAREST,
        wrapMode: TextureWrapMode = TextureWrapMode.CLAMP,
    ): Texture? {
        if (relativePath.isBlank()) return null
        importSettingsProvider?.invoke(relativePath)?.let { imported ->
            return getTextureWithSettings(relativePath, imported)
        }
        val existing = textures[relativePath]
        if (existing != null) {
            if (existing.lastFilter != filterMode || existing.lastWrap != wrapMode) {
                applyTextureParams(existing.texture, existing.hasMipMaps, filterMode, wrapMode)
                existing.lastFilter = filterMode
                existing.lastWrap = wrapMode
            }
            return existing.texture
        }
        val handle = resolveFileHandle(relativePath)
        if (handle == null) {
            lastTextureError = "Texture not found in project: $relativePath"
            return null
        }
        val useMipMaps = filterMode == TextureFilterMode.MIPMAP_LINEAR
        val loaded = runCatching {
            // Decode through Pixmap so huge (4K) images can be downsampled to the GPU budget
            // instead of failing to upload, which used to leave 3D materials untextured.
            val pixmap = Pixmap(handle)
            val scaled = downsampleIfNeeded(pixmap, textureSizeBudget)
            val tex = try {
                Texture(scaled, useMipMaps)
            } finally {
                scaled.dispose()
            }
            applyTextureParams(tex, useMipMaps, filterMode, wrapMode)
            CachedTexture(tex, useMipMaps, filterMode, wrapMode)
        }.onFailure { lastTextureError = "Failed to load texture $relativePath: ${it.message}" }.getOrNull()
        if (loaded == null) return null
        textures[relativePath] = loaded
        return loaded.texture
    }

    /**
     * SURA STUDIO v4.0 import pipeline: loads a PNG honouring [settings] (filter, wrap, mipmaps and
     * maximum size). Oversized textures are downsampled once on the CPU and then cached, which keeps
     * VRAM flat on mobile GPUs.
     */
    fun getTextureWithSettings(relativePath: String, settings: TextureImportSettings): Texture? {
        if (relativePath.isBlank()) return null
        val desiredKey = settings.cacheKey()
        val existing = textures[relativePath]
        if (existing != null && existing.settingsKey == desiredKey) {
            if (existing.lastFilter != settings.filterMode || existing.lastWrap != settings.wrapMode) {
                applyTextureParams(existing.texture, existing.hasMipMaps, settings.filterMode, settings.wrapMode)
                existing.lastFilter = settings.filterMode
                existing.lastWrap = settings.wrapMode
            }
            return existing.texture
        }
        val handle = resolveFileHandle(relativePath) ?: return null
        val loaded = runCatching {
            val pixmap = Pixmap(handle)
            val scaled = downsampleIfNeeded(pixmap, settings.maxSize)
            val useMipMaps = settings.generateMipMaps
            val tex = try {
                Texture(scaled, useMipMaps)
            } finally {
                scaled.dispose()
            }
            applyTextureParams(tex, useMipMaps, settings.filterMode, settings.wrapMode)
            CachedTexture(tex, useMipMaps, settings.filterMode, settings.wrapMode, desiredKey)
        }.getOrNull() ?: return null

        textures.remove(relativePath)?.let { runCatching { it.texture.dispose() } }
        textures[relativePath] = loaded
        return loaded.texture
    }

    /** Shrinks a pixmap in place (bilinear) when either dimension exceeds [maxSize]. */
    private fun downsampleIfNeeded(pixmap: Pixmap, maxSize: Int): Pixmap {
        val limit = maxSize.coerceIn(64, 4096)
        if (pixmap.width <= limit && pixmap.height <= limit) return pixmap
        val scale = limit.toFloat() / maxOf(pixmap.width, pixmap.height)
        val w = (pixmap.width * scale).toInt().coerceAtLeast(1)
        val h = (pixmap.height * scale).toInt().coerceAtLeast(1)
        val out = Pixmap(w, h, Pixmap.Format.RGBA8888)
        out.setFilter(Pixmap.Filter.BiLinear)
        out.drawPixmap(
            pixmap,
            0, 0, pixmap.width, pixmap.height,
            0, 0, w, h,
        )
        pixmap.dispose()
        return out
    }

    private fun applyTextureParams(
        tex: Texture,
        hasMipMaps: Boolean,
        filterMode: TextureFilterMode,
        wrapMode: TextureWrapMode,
    ) {
        when (filterMode) {
            TextureFilterMode.NEAREST -> tex.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            TextureFilterMode.LINEAR -> tex.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
            TextureFilterMode.MIPMAP_LINEAR -> {
                if (hasMipMaps) {
                    tex.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
                } else {
                    tex.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
                }
            }
        }
        val gdxWrap = when (wrapMode) {
            TextureWrapMode.CLAMP -> Texture.TextureWrap.ClampToEdge
            TextureWrapMode.REPEAT -> Texture.TextureWrap.Repeat
            TextureWrapMode.MIRRORED_REPEAT -> Texture.TextureWrap.MirroredRepeat
        }
        tex.setWrap(gdxWrap, gdxWrap)
    }

    fun invalidateTexture(relativePath: String) {
        textures.remove(relativePath)?.texture?.dispose()
    }

    /** Drops a cached .obj/.g3dj/.g3db so edits from the 3D Model Editor hot-reload instantly. */
    fun invalidateModel(relativePath: String) {
        if (relativePath.isBlank()) {
            models.values.forEach { runCatching { it.dispose() } }
            models.clear()
            glbModels.values.forEach { runCatching { it.model.dispose() } }
            glbModels.clear()
            glbAssets.clear()
            manifestStore?.invalidate()
            return
        }
        models.remove(relativePath)?.let { runCatching { it.dispose() } }
        glbModels.remove(relativePath)?.let { runCatching { it.model.dispose() } }
        glbAssets.remove(relativePath)
        manifestStore?.invalidate(relativePath)
    }

    fun getAtlas(relativePath: String): TextureAtlas? {
        if (relativePath.isBlank()) return null
        atlases[relativePath]?.let { return it }
        val handle = resolveFileHandle(relativePath) ?: return null
        return runCatching {
            TextureAtlas(handle).also { atlases[relativePath] = it }
        }.getOrNull()
    }

    /**
     * libGDX's `ModelBuilder` has no torus primitive, so emit one from the engine's procedural
     * mesh (positions, per-face normals, spherical UVs) through a MeshPartBuilder.
     */
    private fun buildProceduralModel(mesh3d: ProceduralMesh3D, material: Material): Model {
        val attrs = (VertexAttributes.Usage.Position or
            VertexAttributes.Usage.Normal or
            VertexAttributes.Usage.TextureCoordinates).toLong()
        val builder = ModelBuilder()
        builder.begin()
        val part = builder.part("procedural", GL20.GL_TRIANGLES, attrs, material)
        val twoPi = (2.0 * Math.PI).toFloat()
        for (tri in mesh3d.computeTriangles()) {
            for (v in listOf(tri.a, tri.b, tri.c)) {
                part.vertex(
                    v.x, v.y, v.z,
                    tri.normal.x, tri.normal.y, tri.normal.z,
                    (kotlin.math.atan2(v.z, v.x) / twoPi) + 0.5f,
                    v.y + 0.5f,
                )
            }
        }
        return builder.end()
    }

    fun getPrimitiveModel(type: PrimitiveMeshType): Model {
        primitiveModels[type]?.let { return it }
        val attrs = (VertexAttributes.Usage.Position or VertexAttributes.Usage.Normal or VertexAttributes.Usage.TextureCoordinates).toLong()
        val mat = Material(ColorAttribute.createDiffuse(Color.WHITE))
        val model = when (type) {
            PrimitiveMeshType.BOX, PrimitiveMeshType.CUSTOM_MODEL -> modelBuilder.createBox(1f, 1f, 1f, mat, attrs)
            PrimitiveMeshType.SPHERE -> modelBuilder.createSphere(1f, 1f, 1f, 20, 20, mat, attrs)
            PrimitiveMeshType.CYLINDER -> modelBuilder.createCylinder(1f, 1f, 1f, 20, mat, attrs)
            PrimitiveMeshType.CONE -> modelBuilder.createCone(1f, 1f, 1f, 20, mat, attrs)
            PrimitiveMeshType.PLANE -> modelBuilder.createBox(1f, 0.05f, 1f, mat, attrs)
            PrimitiveMeshType.CAPSULE -> modelBuilder.createCapsule(1f, 1f, 20, mat, attrs)
            PrimitiveMeshType.TORUS -> buildProceduralModel(
                ProceduralMesh3D.createTorus("Torus", 0.42f, 0.16f, 24, 12),
                mat,
            )
            PrimitiveMeshType.PYRAMID -> modelBuilder.createCone(1f, 1f, 1f, 4, mat, attrs)
        }
        primitiveModels[type] = model
        return model
    }

    /**
     * Loads verified libGDX G3D formats (.obj, .g3dj, .g3db).
     */
    fun getModel(relativePath: String): Model? {
        if (relativePath.isBlank()) return null
        models[relativePath]?.let { return it }
        val lower = relativePath.lowercase()
        if (lower.endsWith(".glb") || lower.endsWith(".gltf")) {
            return getGlbModel(relativePath)?.model
        }
        val handle = resolveFileHandle(relativePath) ?: return null
        val loaded = runCatching {
            when {
                lower.endsWith(".obj") -> objLoader.loadModel(handle)
                lower.endsWith(".g3dj") -> g3djLoader.loadModel(handle)
                lower.endsWith(".g3db") -> g3dbLoader.loadModel(handle)
                else -> null
            }
        }.getOrNull()
        if (loaded != null) models[relativePath] = loaded
        return loaded
    }

    // -----------------------------------------------------------------------------------------
    // GLB / glTF 2.0 (SURA STUDIO v4.1 native importer)
    // -----------------------------------------------------------------------------------------

    /** Parsed GLB data (geometry, materials, skins, clips) cached per model path. */
    fun getGlbAsset(relativePath: String): GlbAsset? {
        glbAssets[relativePath]?.let { return it }
        val handle = resolveFileHandle(relativePath) ?: return null
        return runCatching {
            GlbReader.read(handle.readBytes(), relativePath).also { glbAssets[relativePath] = it }
        }.getOrNull()
    }

    /** Editable material manifest written by `GlbImporter` next to the model. */
    fun getGlbManifest(relativePath: String): GlbImportManifest? =
        manifestStore?.load(relativePath)

    fun saveGlbManifest(relativePath: String, manifest: GlbImportManifest): Boolean {
        val store = manifestStore ?: return false
        val saved = store.save(relativePath, manifest)
        if (saved) reloadGlb(relativePath)
        return saved
    }

    /** Builds (and caches) the real libGDX model for a GLB asset with its material overrides. */
    fun getGlbModel(relativePath: String): GlbModelBuilder.BuiltGlbModel? {
        glbModels[relativePath]?.let { return it }
        val asset = getGlbAsset(relativePath) ?: return null
        val manifest = getGlbManifest(relativePath)
        val built = runCatching {
            GlbModelBuilder.build(
                asset = asset,
                manifest = manifest,
                textures = object : GlbModelBuilder.TextureResolver {
                    override fun forRef(ref: GlbTextureRef?): Texture? {
                        val imageIndex = ref?.imageIndex ?: return null
                        val filter = when {
                            ref.sampler.minFilter >= 9984 -> TextureFilterMode.MIPMAP_LINEAR
                            ref.sampler.magFilter == 9729 -> TextureFilterMode.LINEAR
                            else -> TextureFilterMode.NEAREST
                        }
                        val wrap = when (ref.sampler.wrapS) {
                            10497 -> TextureWrapMode.REPEAT
                            33648 -> TextureWrapMode.MIRRORED_REPEAT
                            else -> TextureWrapMode.CLAMP
                        }
                        val path = manifest?.imageFiles?.get(imageIndex)
                        if (!path.isNullOrBlank()) {
                            getTexture(path, filter, wrap)?.let { return it }
                        }
                        // No manifest (or textures were not extracted): decode the embedded image.
                        return embeddedTexture(relativePath, asset, imageIndex, filter, wrap)
                    }

                    override fun forPath(projectRelativePath: String?): Texture? =
                        if (projectRelativePath.isNullOrBlank()) null else getTexture(projectRelativePath)
                },
            )
        }.getOrNull() ?: return null
        glbModels[relativePath] = built
        models[relativePath] = built.model
        return built
    }

    /**
     * Decodes a texture that lives inside the GLB itself (an image with a bufferView and no
     * external file). This is the path that makes `.glb` files textured even when no import manifest exists
     * (for example a model dropped into the project with the generic SAF importer).
     */
    private fun embeddedTexture(
        modelPath: String,
        asset: GlbAsset,
        imageIndex: Int,
        filterMode: TextureFilterMode,
        wrapMode: TextureWrapMode,
    ): Texture? {
        val key = "$modelPath#$imageIndex"
        embeddedTextures[key]?.let { return it }
        val bytes = asset.images.getOrNull(imageIndex)?.bytes
        if (bytes == null || bytes.isEmpty()) {
            lastTextureError = "GLB image $imageIndex has no embedded data and no external file"
            return null
        }
        val loaded = runCatching {
            val pixmap = Pixmap(bytes, 0, bytes.size)
            val scaled = downsampleIfNeeded(pixmap, textureSizeBudget)
            val tex = try {
                Texture(scaled, true)
            } finally {
                scaled.dispose()
            }
            applyTextureParams(tex, true, filterMode, wrapMode)
            tex
        }.onFailure { lastTextureError = "Failed to decode embedded GLB image $imageIndex: ${it.message}" }
            .getOrNull() ?: return null
        embeddedTextures[key] = loaded
        return loaded
    }

    /** Drops a GLB model so material edits / re-imports show up immediately. */
    fun reloadGlb(relativePath: String) {
        glbModels.remove(relativePath)?.let { runCatching { it.model.dispose() } }
        glbAssets.remove(relativePath)
        models.remove(relativePath)
        manifestStore?.invalidate(relativePath)
    }

    /**
     * Dynamically generates a crisp BitmapFont from any imported TTF/OTF font via libGDX FreeType.
     */
    fun getFont(relativePath: String = "", sizePx: Int = 15): BitmapFont {
        if (relativePath.isBlank()) {
            return defaultHudFont ?: BitmapFont().also { defaultHudFont = it }
        }
        val key = "$relativePath#$sizePx"
        fonts[key]?.let { return it }
        val handle = resolveFileHandle(relativePath)
        if (handle != null && (relativePath.endsWith(".ttf", true) || relativePath.endsWith(".otf", true))) {
            val generated = runCatching {
                val generator = FreeTypeFontGenerator(handle)
                val param = FreeTypeFontGenerator.FreeTypeFontParameter().apply {
                    size = sizePx.coerceIn(8, 72)
                    color = Color.WHITE
                }
                val font = generator.generateFont(param)
                generator.dispose()
                font
            }.getOrNull()
            if (generated != null) {
                fonts[key] = generated
                return generated
            }
        }
        return defaultHudFont ?: BitmapFont().also { defaultHudFont = it }
    }

    fun clearProjectResources() {
        textures.values.forEach { it.texture.dispose() }
        textures.clear()
        atlases.values.forEach { it.dispose() }
        atlases.clear()
        models.values.forEach { it.dispose() }
        models.clear()
        glbModels.values.forEach { runCatching { it.model.dispose() } }
        glbModels.clear()
        glbAssets.clear()
        embeddedTextures.values.forEach { runCatching { it.dispose() } }
        embeddedTextures.clear()
        manifestStore?.invalidate()
        animationClips3D.clear()
        lastClip3DError = null
        fonts.values.forEach { it.dispose() }
        fonts.clear()
    }

    override fun dispose() {
        clearProjectResources()
        primitiveModels.values.forEach { it.dispose() }
        primitiveModels.clear()
        whitePixelTexture?.dispose()
        whitePixelTexture = null
        defaultHudFont?.dispose()
        defaultHudFont = null
    }
}
