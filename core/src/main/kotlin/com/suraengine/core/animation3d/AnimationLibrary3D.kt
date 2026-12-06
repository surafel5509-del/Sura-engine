package com.suraengine.core.animation3d

import com.suraengine.core.assets.gltf.GlbAsset
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.file.Files
import java.nio.file.Path

/** One clip stored in a project, with the path it was written to. */
data class AnimationAsset3D(
    val name: String,
    val relativePath: String,
    val clip: AnimationClip3D,
    val sourceModel: String = "",
)

/**
 * Project-level animation asset library.
 *
 * Clips live as `Assets/Animations3D/<name>.suraanim3d.json` plus a human-editable manifest
 * (`Assets/Animations3D/animations.manifest.json`) so the editor, runtime and external tools all
 * agree on what exists. Loading never throws on a single broken file: problems are reported.
 */
class AnimationLibrary3D(private val clipsByName: LinkedHashMap<String, AnimationAsset3D> = LinkedHashMap()) {

    companion object {
        const val DEFAULT_FOLDER = "Assets/Animations3D"
        const val MANIFEST_NAME = "animations.manifest.json"

        /** Adds `_2`, `_3`, … until [desired] does not collide with an existing name. */
        fun uniqueName(desired: String, existing: Collection<String>): String {
            val base = desired.ifBlank { "Clip" }
            if (base !in existing) return base
            var index = 2
            while ("${base}_$index" in existing) index++
            return "${base}_$index"
        }

        fun sanitize(name: String): String =
            name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.').take(60).ifBlank { "Clip" }
    }

    val size: Int get() = clipsByName.size
    val names: List<String> get() = clipsByName.keys.toList()
    val assets: List<AnimationAsset3D> get() = clipsByName.values.toList()

    fun add(asset: AnimationAsset3D): AnimationAsset3D {
        val unique = uniqueName(asset.name, clipsByName.keys)
        val normalized = if (unique == asset.name) asset else asset.copy(name = unique)
        clipsByName[unique] = normalized
        return normalized
    }

    fun get(name: String): AnimationClip3D? = clipsByName[name]?.clip

    fun asset(name: String): AnimationAsset3D? = clipsByName[name]

    fun clipForPath(relativePath: String): AnimationClip3D? =
        clipsByName.values.firstOrNull { it.relativePath == relativePath }?.clip

    fun remove(name: String): Boolean = clipsByName.remove(name) != null

    fun clear() = clipsByName.clear()

    /** Saves every clip in the library to [projectRoot] and rewrites the manifest. */
    fun saveAll(projectRoot: Path, folder: String = DEFAULT_FOLDER): List<AnimationAsset3D> {
        val dir = projectRoot.resolve(folder)
        Files.createDirectories(dir)
        val written = mutableListOf<AnimationAsset3D>()
        for (asset in clipsByName.values) {
            val fileName = sanitize(asset.name) + AnimationClip3D.FILE_SUFFIX
            val relative = "$folder/$fileName"
            Files.write(projectRoot.resolve(relative), asset.clip.toJsonString().toByteArray(Charsets.UTF_8))
            written += asset.copy(relativePath = relative)
        }
        for (asset in written) clipsByName[asset.name] = asset
        writeManifest(projectRoot, folder)
        return written
    }

    fun writeManifest(projectRoot: Path, folder: String = DEFAULT_FOLDER) {
        val dir = projectRoot.resolve(folder)
        Files.createDirectories(dir)
        val array = JsonValue.JArray()
        for (asset in clipsByName.values) {
            array.add(
                JsonValue.JObject()
                    .put("name", asset.name)
                    .put("file", asset.relativePath.substringAfterLast('/'))
                    .put("path", asset.relativePath)
                    .put("duration", asset.clip.durationSeconds)
                    .put("loop", asset.clip.loop)
                    .put("channels", asset.clip.channels.size)
                    .put("keys", asset.clip.keyCount)
                    .put("nodes", asset.clip.trackNodeNames.size)
                    .put("sourceModel", asset.sourceModel),
            )
        }
        val root = JsonValue.JObject()
            .put("format", "sura-anim3d-library")
            .put("schemaVersion", 1)
            .put("clipCount", clipsByName.size)
            .put("clips", array)
        Files.write(
            dir.resolve(MANIFEST_NAME),
            JsonCodec.stringify(root, pretty = true).toByteArray(Charsets.UTF_8),
        )
    }

    /** Loads the manifest + every clip it references. Broken entries are reported, never fatal. */
    fun loadFromProject(projectRoot: Path, problems: MutableList<String> = mutableListOf()): AnimationLibrary3D {
        clipsByName.clear()
        val folder = DEFAULT_FOLDER
        val manifestFile = projectRoot.resolve("$folder/$MANIFEST_NAME")
        val files: List<Path> = if (Files.exists(manifestFile)) {
            runCatching {
                val root = JsonCodec.parseObject(String(Files.readAllBytes(manifestFile), Charsets.UTF_8))
                root.array("clips")?.items?.mapNotNull { (it as? JsonValue.JObject)?.string("path") }
                    ?.filter { it.isNotBlank() }
                    ?.map { projectRoot.resolve(it) }
                    ?: emptyList()
            }.getOrElse { ex ->
                problems += "animations.manifest.json: ${ex.message}"
                emptyList()
            }
        } else {
            // No manifest: adopt every clip file the folder holds.
            val dir = projectRoot.resolve(folder)
            if (Files.isDirectory(dir)) {
                Files.newDirectoryStream(dir).use { stream ->
                    stream.filter { it.fileName.toString().endsWith(AnimationClip3D.FILE_SUFFIX) }
                }
            } else {
                emptyList()
            }
        }
        for (file in files) {
            if (!Files.exists(file)) {
                problems += "Missing clip file: ${file.fileName}"
                continue
            }
            runCatching {
                val clip = AnimationClip3D.fromJsonString(String(Files.readAllBytes(file), Charsets.UTF_8))
                val relative = projectRoot.relativize(file).toString().replace('\\', '/')
                add(AnimationAsset3D(name = clip.name, relativePath = relative, clip = clip, sourceModel = clip.source))
            }.onFailure { ex -> problems += "${file.fileName}: ${ex.message}" }
        }
        return this
    }

    /**
     * Converts a model's glTF animations into project clip assets (the import step), writing one
     * `.suraanim3d.json` per clip plus the library manifest.
     */
    fun importFromModel(
        projectRoot: Path,
        asset: GlbAsset,
        folder: String = DEFAULT_FOLDER,
        prefix: String = AnimationLibrary3D.sanitize(asset.name),
    ): AnimationImportResult {
        val result = Animation3DImporter.import(asset, namePrefix = "${prefix}_")
        for (clip in result.clips) {
            add(
                AnimationAsset3D(
                    name = clip.name.replace('/', '_'),
                    relativePath = "",
                    clip = clip,
                    sourceModel = asset.name,
                ),
            )
        }
        saveAll(projectRoot, folder)
        return result
    }
}
