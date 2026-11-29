package com.suraengine.core.assets

import com.suraengine.core.components.*
import com.suraengine.core.scene.Scene
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

enum class AssetCategory(val displayName: String, val defaultFolder: String) {
    TEXTURES("Textures", "Textures"),
    SPRITES("Sprites", "Textures"),
    AUDIO("Audio", "Audio"),
    FONTS("Fonts", "Assets/Fonts"),
    MODELS("Models", "Models"),
    MATERIALS("Materials", "Materials"),
    SCRIPTS("Scripts", "Scripts"),
    SCENES("Scenes", "Scenes"),
    PREFABS("Prefabs", "Prefabs"),
    ANIMATIONS("Animations", "Assets/Animations"),
    OTHER("Other", "Assets"),
}

data class AssetMetadata(
    val relativePath: String,
    val name: String,
    val extension: String,
    val category: AssetCategory,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isDirectory: Boolean = false,
)

data class MissingAssetIssue(
    val sceneName: String,
    val gameObjectId: String,
    val gameObjectName: String,
    val componentType: String,
    val fieldName: String,
    val missingPath: String,
)

object AssetClassifier {
    fun classify(relativePath: String): AssetCategory {
        val lower = relativePath.lowercase()
        val ext = lower.substringAfterLast('.', "")
        return when {
            lower.endsWith(".surascene.json") || lower.startsWith("scenes/") -> AssetCategory.SCENES
            lower.endsWith(".suraprefab.json") || lower.startsWith("prefabs/") -> AssetCategory.PREFABS
            lower.endsWith(".suraanim.json") -> AssetCategory.ANIMATIONS
            lower.endsWith(".suramat.json") || lower.startsWith("materials/") -> AssetCategory.MATERIALS
            ext in setOf("java", "kt") || lower.startsWith("scripts/") -> AssetCategory.SCRIPTS
            ext in setOf("png", "jpg", "jpeg", "webp", "bmp", "atlas") -> {
                if (ext == "atlas" || lower.contains("sprite")) AssetCategory.SPRITES else AssetCategory.TEXTURES
            }
            ext in setOf("wav", "mp3", "ogg", "flac") -> AssetCategory.AUDIO
            ext in setOf("ttf", "otf", "fnt") -> AssetCategory.FONTS
            ext in setOf("obj", "mtl", "g3dj", "g3db", "gltf", "glb") -> AssetCategory.MODELS
            else -> AssetCategory.OTHER
        }
    }
}

class AssetDatabase(private val projectRoot: Path) {
    private val assets = LinkedHashMap<String, AssetMetadata>()

    fun refresh(): List<AssetMetadata> {
        assets.clear()
        if (!Files.exists(projectRoot)) return emptyList()
        Files.walk(projectRoot).use { stream ->
            stream.forEach { path ->
                if (path == projectRoot) return@forEach
                val rel = projectRoot.relativize(path).toString().replace('\\', '/')
                if (rel.startsWith(".sura") || rel.startsWith(".git")) return@forEach
                if (rel == "project.suraproj.json") return@forEach
                val isDir = Files.isDirectory(path)
                val name = path.fileName.toString()
                val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
                val size = if (isDir) 0L else runCatching { Files.size(path) }.getOrDefault(0L)
                val mod = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)
                val category = AssetClassifier.classify(rel)
                assets[rel] = AssetMetadata(
                    relativePath = rel,
                    name = name,
                    extension = ext,
                    category = category,
                    sizeBytes = size,
                    lastModifiedMillis = mod,
                    isDirectory = isDir,
                )
            }
        }
        return listAll()
    }

    fun listAll(): List<AssetMetadata> = assets.values.sortedBy { it.relativePath.lowercase() }

    fun listByCategory(category: AssetCategory): List<AssetMetadata> =
        assets.values.filter { !it.isDirectory && (it.category == category || (category == AssetCategory.SPRITES && it.category == AssetCategory.TEXTURES)) }
            .sortedBy { it.relativePath.lowercase() }

    fun search(query: String, category: AssetCategory? = null): List<AssetMetadata> {
        val q = query.trim().lowercase()
        val base = if (category != null) listByCategory(category) else assets.values.filter { !it.isDirectory }
        if (q.isEmpty()) return base.sortedBy { it.relativePath.lowercase() }
        return base.filter {
            it.name.lowercase().contains(q) || it.relativePath.lowercase().contains(q)
        }.sortedBy { it.relativePath.lowercase() }
    }

    fun exists(relativePath: String): Boolean {
        if (relativePath.isBlank()) return false
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        return Files.exists(projectRoot.resolve(normalized))
    }

    fun resolveAbsolute(relativePath: String): Path {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        val resolved = projectRoot.resolve(normalized).normalize()
        require(resolved.startsWith(projectRoot.normalize())) {
            "Path traversal denied: $relativePath"
        }
        return resolved
    }

    fun createFolder(relativePath: String): Path {
        val target = resolveAbsolute(relativePath)
        Files.createDirectories(target)
        refresh()
        return target
    }

    fun renameAsset(relativePath: String, newName: String): String {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty() && !cleanName.contains('/') && !cleanName.contains('\\')) {
            "Invalid asset name: $newName"
        }
        val source = resolveAbsolute(relativePath)
        val target = source.parent.resolve(cleanName)
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        refresh()
        return projectRoot.relativize(target).toString().replace('\\', '/')
    }

    fun deleteAsset(relativePath: String): Boolean {
        val target = resolveAbsolute(relativePath)
        if (!Files.exists(target)) return false
        if (Files.isDirectory(target)) {
            Files.walk(target).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        } else {
            Files.deleteIfExists(target)
        }
        refresh()
        return true
    }

    fun findMissingAssets(scene: Scene): List<MissingAssetIssue> {
        val issues = mutableListOf<MissingAssetIssue>()
        fun check(goId: String, goName: String, compType: String, field: String, path: String) {
            if (path.isNotBlank() && !exists(path)) {
                issues.add(MissingAssetIssue(scene.name, goId, goName, compType, field, path))
            }
        }
        for (go in scene.objects.values) {
            for (c in go.components) {
                when (c) {
                    is SpriteRendererComponent -> {
                        check(go.id, go.name, c.typeId, "textureAssetPath", c.textureAssetPath)
                        check(go.id, go.name, c.typeId, "atlasAssetPath", c.atlasAssetPath)
                    }
                    is MeshRendererComponent -> {
                        check(go.id, go.name, c.typeId, "modelAssetPath", c.modelAssetPath)
                        check(go.id, go.name, c.typeId, "diffuseTexturePath", c.diffuseTexturePath)
                    }
                    is AudioSourceComponent -> check(go.id, go.name, c.typeId, "audioAssetPath", c.audioAssetPath)
                    is AnimatorComponent -> check(go.id, go.name, c.typeId, "animationClipPath", c.animationClipPath)
                    is ParticleEmitterComponent -> check(go.id, go.name, c.typeId, "textureAssetPath", c.textureAssetPath)
                    is ScriptComponent -> check(go.id, go.name, c.typeId, "scriptAssetPath", c.scriptAssetPath)
                    is TileMapComponent -> check(go.id, go.name, c.typeId, "tilesetAssetPath", c.tilesetAssetPath)
                    is ParallaxComponent -> check(go.id, go.name, c.typeId, "textureAssetPath", c.textureAssetPath)
                    else -> Unit
                }
            }
        }
        return issues
    }
}
