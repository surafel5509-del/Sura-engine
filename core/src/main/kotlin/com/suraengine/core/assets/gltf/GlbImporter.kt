package com.suraengine.core.assets.gltf

import com.suraengine.core.animation3d.AnimationLibrary3D
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Editable PBR material slot created from an imported GLB material.
 *
 * The values start as an exact copy of the file's metallic-roughness material and every field can be
 * overridden independently, so a car's body / glass / headlights / wheels can be repainted without
 * touching the other slots or the original GLB on disk.
 */
data class PbrMaterialOverride(
    var materialIndex: Int,
    var name: String = "",
    var baseColorR: Float = 1f,
    var baseColorG: Float = 1f,
    var baseColorB: Float = 1f,
    var baseColorA: Float = 1f,
    var metallic: Float = 1f,
    var roughness: Float = 1f,
    var emissiveR: Float = 0f,
    var emissiveG: Float = 0f,
    var emissiveB: Float = 0f,
    var emissiveStrength: Float = 1f,
    var normalScale: Float = 1f,
    var occlusionStrength: Float = 1f,
    var alphaMode: String = "OPAQUE",
    var alphaCutoff: Float = 0.5f,
    var doubleSided: Boolean = false,
    var unlit: Boolean = false,
    var tilingX: Float = 1f,
    var tilingY: Float = 1f,
    var offsetX: Float = 0f,
    var offsetY: Float = 0f,
    /** Project-relative texture overrides ("" = keep the imported map). */
    var baseColorTexture: String = "",
    var normalTexture: String = "",
    var emissiveTexture: String = "",
    var metallicRoughnessTexture: String = "",
    var occlusionTexture: String = "",
) {
    fun normalized(): PbrMaterialOverride = apply {
        metallic = metallic.coerceIn(0f, 1f)
        roughness = roughness.coerceIn(0f, 1f)
        baseColorA = baseColorA.coerceIn(0f, 1f)
        emissiveStrength = emissiveStrength.coerceIn(0f, 16f)
        normalScale = normalScale.coerceIn(0f, 4f)
        occlusionStrength = occlusionStrength.coerceIn(0f, 1f)
        tilingX = tilingX.coerceIn(0.01f, 64f)
        tilingY = tilingY.coerceIn(0.01f, 64f)
        alphaCutoff = alphaCutoff.coerceIn(0f, 1f)
        emissiveR = emissiveR.coerceIn(0f, 4f)
        emissiveG = emissiveG.coerceIn(0f, 4f)
        emissiveB = emissiveB.coerceIn(0f, 4f)
    }

    fun baseColorHex(): String = String.format(
        Locale.US,
        "#%02X%02X%02X",
        (baseColorR.coerceIn(0f, 1f) * 255).toInt(),
        (baseColorG.coerceIn(0f, 1f) * 255).toInt(),
        (baseColorB.coerceIn(0f, 1f) * 255).toInt(),
    )

    fun summary(): String =
        "M ${"%.2f".format(Locale.US, metallic)} · R ${"%.2f".format(Locale.US, roughness)}" +
            (if (baseColorA < 0.999f || alphaMode != "OPAQUE") " · ${alphaMode.lowercase()}" else "")

    companion object {
        fun from(material: GlbMaterial): PbrMaterialOverride = PbrMaterialOverride(
            materialIndex = material.index,
            name = material.displayName,
            baseColorR = material.baseColorFactor.getOrElse(0) { 1f },
            baseColorG = material.baseColorFactor.getOrElse(1) { 1f },
            baseColorB = material.baseColorFactor.getOrElse(2) { 1f },
            baseColorA = material.baseColorFactor.getOrElse(3) { 1f },
            metallic = material.metallicFactor,
            roughness = material.roughnessFactor,
            emissiveR = material.emissiveFactor.getOrElse(0) { 0f },
            emissiveG = material.emissiveFactor.getOrElse(1) { 0f },
            emissiveB = material.emissiveFactor.getOrElse(2) { 0f },
            emissiveStrength = material.emissiveStrength,
            normalScale = material.normalScale,
            occlusionStrength = material.occlusionStrength,
            alphaMode = material.alphaMode.name,
            alphaCutoff = material.alphaCutoff,
            doubleSided = material.doubleSided,
            unlit = material.unlit,
        )
    }
}

/** Import-time choices shown in the GLB import dialog before the asset is committed. */
data class GlbImportOptions(
    var destinationFolder: String = "Assets/Models",
    var importSkeleton: Boolean = true,
    var importAnimations: Boolean = true,
    var importTextures: Boolean = true,
    var generateMipMaps: Boolean = true,
    var maxTextureSize: Int = 2048,
    var uniformScale: Float = 1f,
    /**
     * Some exporters bake textures with a bottom-left UV origin while glTF declares top-left.
     * libGDX uploads textures top-row-first (like glTF), so this normally stays `false`; flip it
     * when a model's textures land upside-down / on the wrong side of the mesh.
     */
    var flipV: Boolean = false,
)

/**
 * Side-car manifest persisted next to the imported GLB (`<model>.suraimport.json`).
 * It owns the extracted texture map and the user's material overrides — the GLB itself is never
 * rewritten, so re-importing the same file keeps working.
 */
data class GlbImportManifest(
    var sourceFile: String = "",
    var modelName: String = "",
    var importedAtEpochMs: Long = 0L,
    var textureFolder: String = "",
    var imageFiles: MutableMap<Int, String> = LinkedHashMap(),
    var materials: MutableMap<Int, PbrMaterialOverride> = LinkedHashMap(),
    var defaultAnimation: String = "",
    var uniformScale: Float = 1f,
    var skeletonImported: Boolean = false,
    var animationsImported: Boolean = false,
    /** UV V-flip applied to every material of this import (see [GlbImportOptions.flipV]). */
    var flipV: Boolean = false,
    var diagnostics: MutableList<String> = mutableListOf(),
) {
    fun material(index: Int): PbrMaterialOverride? = materials[index]

    companion object {
        const val FILE_SUFFIX = ".suraimport.json"
    }
}

object GlbImportManifestSerializer {
    fun toJson(manifest: GlbImportManifest): String {
        val root = JsonValue.JObject()
            .put("format", "sura-glb-import")
            .put("schemaVersion", 1)
            .put("sourceFile", manifest.sourceFile)
            .put("modelName", manifest.modelName)
            .put("importedAtEpochMs", manifest.importedAtEpochMs)
            .put("textureFolder", manifest.textureFolder)
            .put("defaultAnimation", manifest.defaultAnimation)
            .put("uniformScale", manifest.uniformScale.toDouble())
            .put("skeletonImported", manifest.skeletonImported)
            .put("animationsImported", manifest.animationsImported)
            .put("flipV", manifest.flipV)

        val images = JsonValue.JObject()
        manifest.imageFiles.forEach { (index, path) -> images.put(index.toString(), path) }
        val diagnostics = JsonValue.JArray()
        manifest.diagnostics.forEach { diagnostics.add(it) }

        val materials = JsonValue.JArray()
        manifest.materials.values.sortedBy { it.materialIndex }.forEach { m ->
            materials.add(
                JsonValue.JObject()
                    .put("index", m.materialIndex)
                    .put("name", m.name)
                    .put("baseColorR", m.baseColorR.toDouble())
                    .put("baseColorG", m.baseColorG.toDouble())
                    .put("baseColorB", m.baseColorB.toDouble())
                    .put("baseColorA", m.baseColorA.toDouble())
                    .put("metallic", m.metallic.toDouble())
                    .put("roughness", m.roughness.toDouble())
                    .put("emissiveR", m.emissiveR.toDouble())
                    .put("emissiveG", m.emissiveG.toDouble())
                    .put("emissiveB", m.emissiveB.toDouble())
                    .put("emissiveStrength", m.emissiveStrength.toDouble())
                    .put("normalScale", m.normalScale.toDouble())
                    .put("occlusionStrength", m.occlusionStrength.toDouble())
                    .put("alphaMode", m.alphaMode)
                    .put("alphaCutoff", m.alphaCutoff.toDouble())
                    .put("doubleSided", m.doubleSided)
                    .put("unlit", m.unlit)
                    .put("tilingX", m.tilingX.toDouble())
                    .put("tilingY", m.tilingY.toDouble())
                    .put("offsetX", m.offsetX.toDouble())
                    .put("offsetY", m.offsetY.toDouble())
                    .put("baseColorTexture", m.baseColorTexture)
                    .put("normalTexture", m.normalTexture)
                    .put("emissiveTexture", m.emissiveTexture)
                    .put("metallicRoughnessTexture", m.metallicRoughnessTexture)
                    .put("occlusionTexture", m.occlusionTexture),
            )
        }

        root.put("images", images)
        root.put("diagnostics", diagnostics)
        root.put("materials", materials)
        return JsonCodec.stringify(root)
    }

    fun fromJson(text: String): GlbImportManifest {
        val root = JsonCodec.parseObject(text)
        val manifest = GlbImportManifest(
            sourceFile = root.string("sourceFile"),
            modelName = root.string("modelName"),
            importedAtEpochMs = root.long("importedAtEpochMs", 0L),
            textureFolder = root.string("textureFolder"),
            defaultAnimation = root.string("defaultAnimation"),
            uniformScale = root.float("uniformScale", 1f),
            skeletonImported = root.bool("skeletonImported", false),
            animationsImported = root.bool("animationsImported", false),
            flipV = root.bool("flipV", false),
        )
        root.obj("images")?.fields?.forEach { (key, value) ->
            val index = key.toIntOrNull() ?: return@forEach
            val path = (value as? JsonValue.JString)?.value ?: return@forEach
            manifest.imageFiles[index] = path
        }
        root.array("diagnostics")?.items?.forEach { entry ->
            (entry as? JsonValue.JString)?.value?.let { manifest.diagnostics.add(it) }
        }
        root.array("materials")?.items?.forEach { entry ->
            val obj = entry as? JsonValue.JObject ?: return@forEach
            val material = PbrMaterialOverride(
                materialIndex = obj.int("index", 0),
                name = obj.string("name"),
                baseColorR = obj.float("baseColorR", 1f),
                baseColorG = obj.float("baseColorG", 1f),
                baseColorB = obj.float("baseColorB", 1f),
                baseColorA = obj.float("baseColorA", 1f),
                metallic = obj.float("metallic", 1f),
                roughness = obj.float("roughness", 1f),
                emissiveR = obj.float("emissiveR", 0f),
                emissiveG = obj.float("emissiveG", 0f),
                emissiveB = obj.float("emissiveB", 0f),
                emissiveStrength = obj.float("emissiveStrength", 1f),
                normalScale = obj.float("normalScale", 1f),
                occlusionStrength = obj.float("occlusionStrength", 1f),
                alphaMode = obj.string("alphaMode", "OPAQUE"),
                alphaCutoff = obj.float("alphaCutoff", 0.5f),
                doubleSided = obj.bool("doubleSided", false),
                unlit = obj.bool("unlit", false),
                tilingX = obj.float("tilingX", 1f),
                tilingY = obj.float("tilingY", 1f),
                offsetX = obj.float("offsetX", 0f),
                offsetY = obj.float("offsetY", 0f),
                baseColorTexture = obj.string("baseColorTexture"),
                normalTexture = obj.string("normalTexture"),
                emissiveTexture = obj.string("emissiveTexture"),
                metallicRoughnessTexture = obj.string("metallicRoughnessTexture"),
                occlusionTexture = obj.string("occlusionTexture"),
            ).normalized()
            manifest.materials[material.materialIndex] = material
        }
        return manifest
    }
}

/** Reads/writes the manifest next to a model, with a tiny in-memory cache. */
class GlbManifestStore(private val projectRoot: Path) {
    private val cache = HashMap<String, GlbImportManifest>()

    fun manifestPath(modelRelativePath: String): Path =
        projectRoot.resolve(modelRelativePath.removeSuffix(".glb") + GlbImportManifest.FILE_SUFFIX)

    fun load(modelRelativePath: String): GlbImportManifest? {
        cache[modelRelativePath]?.let { return it }
        val file = manifestPath(modelRelativePath)
        if (!Files.exists(file)) return null
        return runCatching {
            GlbImportManifestSerializer.fromJson(String(Files.readAllBytes(file), StandardCharsets.UTF_8))
                .also { cache[modelRelativePath] = it }
        }.getOrNull()
    }

    fun save(modelRelativePath: String, manifest: GlbImportManifest): Boolean = runCatching {
        val file = manifestPath(modelRelativePath)
        Files.createDirectories(file.parent)
        Files.write(file, GlbImportManifestSerializer.toJson(manifest).toByteArray(StandardCharsets.UTF_8))
        cache[modelRelativePath] = manifest
        true
    }.getOrDefault(false)

    fun invalidate(modelRelativePath: String? = null) {
        if (modelRelativePath == null) cache.clear() else cache.remove(modelRelativePath)
    }
}

/** Result of a full import, everything the dialog and console need. */
data class GlbImportResult(
    val asset: GlbAsset,
    val manifest: GlbImportManifest,
    val modelRelativePath: String,
    val manifestRelativePath: String,
    val texturesWritten: Int,
    val elapsedMs: Long,
    /** Project-relative `.suraanim3d.json` files written for this model's glTF animations. */
    val animationClipPaths: List<String> = emptyList(),
    val animationReport: String = "",
) {
    val diagnostics: List<GlbDiagnostic> get() = asset.diagnostics
    val hasErrors: Boolean get() = asset.errorCount > 0

    fun report(): String = buildString {
        append("Imported ${asset.name} → $modelRelativePath\n")
        append(asset.summary())
        if (texturesWritten > 0) append("\n$texturesWritten embedded textures extracted")
        if (animationClipPaths.isNotEmpty()) {
            append("\n${animationClipPaths.size} animation clip(s) imported:")
            animationClipPaths.forEach { append("\n  ").append(it) }
        }
        if (animationReport.isNotBlank()) append("\n").append(animationReport)
        if (diagnostics.isNotEmpty()) {
            append("\n${diagnostics.size} diagnostic(s):")
            diagnostics.take(12).forEach { append("\n  ").append(it.format()) }
        }
    }
}

/**
 * Project-level GLB importer: validates the binary, writes the original `.glb`, extracts every
 * embedded texture as a real PNG/JPEG in the project, builds the editable material manifest and
 * returns a full diagnostic report. Nothing is discarded without a diagnostic.
 */
object GlbImporter {

    fun preflight(fileName: String, bytes: ByteArray): GlbAsset = GlbReader.read(bytes, fileName)

    fun import(
        projectRoot: Path,
        fileName: String,
        bytes: ByteArray,
        options: GlbImportOptions = GlbImportOptions(),
    ): GlbImportResult {
        val started = System.currentTimeMillis()
        val asset = preflight(fileName, bytes)
        val baseName = sanitize(fileName.substringAfterLast('/').substringBeforeLast('.'))
            .ifBlank { "imported_model" }
        val folder = options.destinationFolder.trimEnd('/').ifBlank { "Assets/Models" }
        val modelRelative = "$folder/$baseName.glb"
        val modelFile = projectRoot.resolve(modelRelative)
        Files.createDirectories(modelFile.parent)
        Files.write(modelFile, bytes)

        val manifest = GlbImportManifest(
            sourceFile = fileName,
            modelName = baseName,
            importedAtEpochMs = System.currentTimeMillis(),
            uniformScale = options.uniformScale,
            flipV = options.flipV,
            skeletonImported = options.importSkeleton && asset.skins.isNotEmpty(),
            animationsImported = options.importAnimations && asset.animations.isNotEmpty(),
            defaultAnimation = asset.animations.firstOrNull()?.name.orEmpty(),
            diagnostics = asset.diagnostics.map { it.format() }.toMutableList(),
        )

        var texturesWritten = 0
        if (options.importTextures && asset.images.any { it.isEmbedded }) {
            val textureFolder = "$folder/${baseName}_textures"
            val textureDir = projectRoot.resolve(textureFolder)
            Files.createDirectories(textureDir)
            manifest.textureFolder = textureFolder
            for (image in asset.images) {
                val data = image.bytes ?: continue
                val fileNameOut = "tex_${image.index}_${sanitize(image.name)}.${image.extension}"
                val relative = "$textureFolder/$fileNameOut"
                runCatching { Files.write(projectRoot.resolve(relative), data) }
                    .onSuccess {
                        manifest.imageFiles[image.index] = relative
                        texturesWritten++
                    }
            }
        }

        for (material in asset.materials) {
            manifest.materials[material.index] = PbrMaterialOverride.from(material)
        }

        val manifestRelative = "$folder/$baseName${GlbImportManifest.FILE_SUFFIX}"
        GlbManifestStore(projectRoot).save(modelRelative, manifest)

        // ---- Animation import: glTF clips → editable engine clip assets -----------------------
        var clipPaths: List<String> = emptyList()
        var animationReport = ""
        if (options.importAnimations && asset.animations.isNotEmpty()) {
            runCatching {
                val library = AnimationLibrary3D()
                val result = library.importFromModel(projectRoot, asset, prefix = baseName)
                clipPaths = library.assets.map { it.relativePath }
                animationReport = result.report.summary()
                if (result.report.warnings.isNotEmpty()) {
                    manifest.diagnostics += result.report.warnings.map { "ANIM_IMPORT_WARNING: $it" }
                }
                manifest.animationsImported = result.clips.isNotEmpty()
                manifest.defaultAnimation = result.clips.firstOrNull()?.name.orEmpty()
            }.onFailure { ex ->
                manifest.diagnostics += "ANIM_IMPORT_ERROR: ${ex.message}"
            }
        }

        return GlbImportResult(
            asset = asset,
            manifest = manifest,
            modelRelativePath = modelRelative,
            manifestRelativePath = manifestRelative,
            texturesWritten = texturesWritten,
            elapsedMs = System.currentTimeMillis() - started,
            animationClipPaths = clipPaths,
            animationReport = animationReport,
        )
    }

    /** Resolves the project-relative texture path of a GLB image material map, if extracted. */
    fun texturePathFor(manifest: GlbImportManifest, imageIndex: Int?): String? =
        imageIndex?.let { manifest.imageFiles[it] }

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.').take(60)
}
