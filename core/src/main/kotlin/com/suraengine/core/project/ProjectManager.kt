package com.suraengine.core.project

import com.suraengine.core.assets.BuiltInAssetPackGenerator
import com.suraengine.core.components.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.scene.Scene
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import com.suraengine.core.serialization.SceneSerializer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.stream.Collectors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class ProjectTemplate(val displayName: String, val defaultMode: DimensionMode, val description: String) {
    /**
     * The only template the engine ships: a complete Forza-class racing game. Everything else was
     * removed so the flagship project stays coherent and fully supported.
     */
    CAR_RACING_3D(
        "Apex Drift 3D — Pro Racing",
        DimensionMode.MODE_3D,
        "Forza-class night city racer: 10-corner floodlit circuit, sim-grade tyre/engine model, 6-speed gearbox, " +
            "throttle/brake/handbrake/nitro, drift scoring, 3 rivals, chase cam with speed FOV, minimap and a live racing HUD.",
    ),
}

data class ProjectConfig(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var packageName: String,
    var versionName: String = "1.0.0",
    var versionCode: Int = 1,
    var schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    var engineVersion: String = "6.0.0",
    var defaultDimensionMode: DimensionMode = DimensionMode.MODE_2D,
    var startupScenePath: String = "Scenes/MainScene.surascene.json",
    var orientation: String = "landscape",
    var minSdk: Int = 24,
    var targetSdk: Int = 35,
    var createdAtMillis: Long = System.currentTimeMillis(),
    var modifiedAtMillis: Long = System.currentTimeMillis(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class RecentProjectEntry(
    val id: String,
    val name: String,
    val path: String,
    val lastOpenedMillis: Long,
    val dimensionMode: DimensionMode,
)

/** Placement helper for the DeadZone 2D barricade ring. */
private data class BarricadeSpec(
    val name: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

/** Infected archetype used by the DeadZone 2D flagship template. */
private data class InfectedSpec(
    val name: String,
    val texture: String,
    val size: Float,
    val chaseSpeed: Float,
    val x: Float,
    val y: Float,
    val className: String,
    val tint: String,
)

data class SuraProject(
    val rootDir: Path,
    val config: ProjectConfig,
    var activeScenePath: String = config.startupScenePath,
) {
    fun resolve(relativePath: String): Path {
        val norm = relativePath.replace('\\', '/').trimStart('/')
        val resolved = rootDir.resolve(norm).normalize()
        require(resolved.startsWith(rootDir.normalize())) { "Invalid project relative path: $relativePath" }
        return resolved
    }
}

object ProjectDirectoryLayout {
    const val PROJECT_FILE = "project.suraproj.json"
    const val RECOVERY_DIR = ".sura/recovery"

    val REQUIRED_FOLDERS = listOf(
        "Assets",
        "Assets/Fonts",
        "Assets/Animations",
        "Scenes",
        "Scripts",
        "Materials",
        "Textures",
        "Audio",
        "Models",
        "Prefabs",
        "Settings",
        RECOVERY_DIR,
    )
}

object ProjectSerializer {
    fun toJson(config: ProjectConfig, pretty: Boolean = true): String {
        val obj = JsonValue.JObject()
            .put("format", "sura-project")
            .put("schemaVersion", config.schemaVersion)
            .put("id", config.id)
            .put("name", config.name)
            .put("packageName", config.packageName)
            .put("versionName", config.versionName)
            .put("versionCode", config.versionCode)
            .put("engineVersion", config.engineVersion)
            .put("defaultDimensionMode", config.defaultDimensionMode.name)
            .put("startupScenePath", config.startupScenePath)
            .put("orientation", config.orientation)
            .put("minSdk", config.minSdk)
            .put("targetSdk", config.targetSdk)
            .put("createdAtMillis", config.createdAtMillis)
            .put("modifiedAtMillis", config.modifiedAtMillis)
        return JsonCodec.stringify(obj, pretty)
    }

    fun fromJson(json: String): ProjectConfig {
        val obj = JsonCodec.parseObject(json)
        val format = obj.string("format")
        require(format == "sura-project") { "Invalid SURA project file format: '$format'" }
        val version = obj.int("schemaVersion", 1)
        require(version in 1..ProjectConfig.CURRENT_SCHEMA_VERSION) {
            "Unsupported project schema version: $version"
        }
        val name = obj.string("name")
        require(name.isNotBlank()) { "Project name cannot be empty" }
        return ProjectConfig(
            id = obj.string("id", UUID.randomUUID().toString()),
            name = name,
            packageName = obj.string("packageName", sanitizePackageName(name)),
            versionName = obj.string("versionName", "1.0.0"),
            versionCode = obj.int("versionCode", 1).coerceAtLeast(1),
            schemaVersion = version,
            engineVersion = obj.string("engineVersion", "1.0.0"),
            defaultDimensionMode = runCatching {
                DimensionMode.valueOf(obj.string("defaultDimensionMode", "MODE_2D"))
            }.getOrDefault(DimensionMode.MODE_2D),
            startupScenePath = obj.string("startupScenePath", "Scenes/MainScene.surascene.json"),
            orientation = obj.string("orientation", "landscape"),
            minSdk = obj.int("minSdk", 24).coerceAtLeast(21),
            targetSdk = obj.int("targetSdk", 35).coerceAtLeast(24),
            createdAtMillis = obj.long("createdAtMillis", System.currentTimeMillis()),
            modifiedAtMillis = obj.long("modifiedAtMillis", System.currentTimeMillis()),
        )
    }

    fun sanitizePackageName(projectName: String): String {
        val slug = projectName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "")
            .ifEmpty { "game" }
            .let { if (it.first().isDigit()) "g$it" else it }
        return "com.surauser.$slug"
    }
}

class ProjectManager(private val workspaceRoot: Path) {
    private val recentIndexFile: Path = workspaceRoot.resolve(".sura-recent-projects.json")

    init {
        Files.createDirectories(workspaceRoot)
    }

    fun createProject(
        name: String,
        template: ProjectTemplate = ProjectTemplate.CAR_RACING_3D,
        packageName: String? = null,
    ): Pair<SuraProject, Scene> {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Project name cannot be empty." }
        val folderName = cleanName.replace(Regex("[^A-Za-z0-9_\\- ]"), "").trim().replace(' ', '_')
            .ifEmpty { "SuraProject_${System.currentTimeMillis()}" }
        var projectDir = workspaceRoot.resolve(folderName)
        var suffix = 1
        while (Files.exists(projectDir)) {
            projectDir = workspaceRoot.resolve("${folderName}_$suffix")
            suffix++
        }

        ensureDirectoryLayout(projectDir)

        val pkg = packageName?.takeIf { it.isNotBlank() } ?: ProjectSerializer.sanitizePackageName(cleanName)
        val config = ProjectConfig(
            name = cleanName,
            packageName = pkg,
            defaultDimensionMode = template.defaultMode,
            startupScenePath = "Scenes/MainScene.surascene.json",
        )
        val project = SuraProject(projectDir, config)
        val scene = populateTemplate(project, template)
        saveProject(project, scene)
        recordRecent(project)
        return project to scene
    }

    fun openProject(projectDir: Path): Pair<SuraProject, Scene> {
        val projFile = projectDir.resolve(ProjectDirectoryLayout.PROJECT_FILE)
        require(Files.exists(projFile)) { "Missing ${ProjectDirectoryLayout.PROJECT_FILE} in $projectDir" }
        ensureDirectoryLayout(projectDir)
        if (!Files.exists(projectDir.resolve("Assets/Textures/Characters/hero.png"))) {
            BuiltInAssetPackGenerator.installStarterPack(projectDir)
        }
        val config = ProjectSerializer.fromJson(String(Files.readAllBytes(projFile), StandardCharsets.UTF_8))
        val project = SuraProject(projectDir, config, config.startupScenePath)
        val sceneFile = project.resolve(config.startupScenePath)
        val scene = if (Files.exists(sceneFile)) {
            SceneSerializer.fromJson(String(Files.readAllBytes(sceneFile), StandardCharsets.UTF_8))
        } else {
            Scene(name = "MainScene", dimensionMode = config.defaultDimensionMode).also {
                saveScene(project, it, config.startupScenePath)
            }
        }
        recordRecent(project)
        return project to scene
    }

    fun saveProject(project: SuraProject, activeScene: Scene) {
        project.config.modifiedAtMillis = System.currentTimeMillis()
        ensureDirectoryLayout(project.rootDir)
        val projFile = project.rootDir.resolve(ProjectDirectoryLayout.PROJECT_FILE)
        atomicWrite(projFile, ProjectSerializer.toJson(project.config))
        saveScene(project, activeScene, project.activeScenePath)
        recordRecent(project)
    }

    fun saveScene(project: SuraProject, scene: Scene, relativePath: String = project.activeScenePath) {
        val sceneFile = project.resolve(relativePath)
        Files.createDirectories(sceneFile.parent)
        atomicWrite(sceneFile, SceneSerializer.toJson(scene))
    }

    fun loadScene(project: SuraProject, relativePath: String): Scene {
        val sceneFile = project.resolve(relativePath)
        require(Files.exists(sceneFile)) { "Scene file not found: $relativePath" }
        project.activeScenePath = relativePath
        return SceneSerializer.fromJson(String(Files.readAllBytes(sceneFile), StandardCharsets.UTF_8))
    }

    fun saveProjectAs(source: SuraProject, activeScene: Scene, newName: String): Pair<SuraProject, Scene> {
        val duplicated = duplicateProject(source.rootDir, newName)
        saveProject(duplicated.first, activeScene)
        return duplicated.first to activeScene
    }

    fun duplicateProject(sourceDir: Path, newName: String): Pair<SuraProject, Scene> {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty()) { "New project name cannot be empty." }
        val folderName = cleanName.replace(Regex("[^A-Za-z0-9_\\- ]"), "").trim().replace(' ', '_')
        var targetDir = workspaceRoot.resolve(folderName)
        var i = 1
        while (Files.exists(targetDir)) {
            targetDir = workspaceRoot.resolve("${folderName}_$i")
            i++
        }
        copyDirectory(sourceDir, targetDir)
        val (proj, scene) = openProject(targetDir)
        val updatedConfig = proj.config.copy(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            packageName = ProjectSerializer.sanitizePackageName(cleanName),
            modifiedAtMillis = System.currentTimeMillis(),
        )
        val updated = SuraProject(targetDir, updatedConfig, proj.activeScenePath)
        saveProject(updated, scene)
        return updated to scene
    }

    fun renameProject(project: SuraProject, activeScene: Scene, newName: String): SuraProject {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Project name cannot be empty." }
        project.config.name = trimmed
        saveProject(project, activeScene)
        return project
    }

    fun deleteProject(projectDir: Path): Boolean {
        val normalizedTarget = projectDir.normalize()
        require(normalizedTarget.startsWith(workspaceRoot.normalize()) && normalizedTarget != workspaceRoot.normalize()) {
            "Refusing to delete directory outside workspace root."
        }
        if (!Files.exists(normalizedTarget)) return false
        Files.walk(normalizedTarget).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        val recents = listRecentProjects().filterNot { java.nio.file.Paths.get(it.path).normalize() == normalizedTarget }
        writeRecents(recents)
        return true
    }

    fun listProjects(): List<ProjectConfig> {
        if (!Files.exists(workspaceRoot)) return emptyList()
        val result = mutableListOf<ProjectConfig>()
        Files.list(workspaceRoot).use { stream ->
            stream.filter { Files.isDirectory(it) }.forEach { dir ->
                val projFile = dir.resolve(ProjectDirectoryLayout.PROJECT_FILE)
                if (Files.exists(projFile)) {
                    runCatching {
                        ProjectSerializer.fromJson(String(Files.readAllBytes(projFile), StandardCharsets.UTF_8))
                    }.onSuccess { result.add(it) }
                }
            }
        }
        return result.sortedByDescending { it.modifiedAtMillis }
    }

    fun listRecentProjects(): List<RecentProjectEntry> {
        if (!Files.exists(recentIndexFile)) return emptyList()
        return runCatching {
            val obj = JsonCodec.parseObject(String(Files.readAllBytes(recentIndexFile), StandardCharsets.UTF_8))
            obj.array("recent")?.items?.mapNotNull { it as? JsonValue.JObject }?.mapNotNull { item ->
                val pathStr = item.string("path")
                if (!Files.exists(java.nio.file.Paths.get(pathStr).resolve(ProjectDirectoryLayout.PROJECT_FILE))) return@mapNotNull null
                RecentProjectEntry(
                    id = item.string("id"),
                    name = item.string("name"),
                    path = pathStr,
                    lastOpenedMillis = item.long("lastOpenedMillis", 0L),
                    dimensionMode = runCatching {
                        DimensionMode.valueOf(item.string("dimensionMode", "MODE_2D"))
                    }.getOrDefault(DimensionMode.MODE_2D),
                )
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    // ---- Automatic Crash Recovery ----

    fun writeRecoverySnapshot(project: SuraProject, scene: Scene, maxSnapshots: Int = 5): Path {
        val recoveryDir = project.rootDir.resolve(ProjectDirectoryLayout.RECOVERY_DIR)
        Files.createDirectories(recoveryDir)
        val snapFile = recoveryDir.resolve("recovery_${System.currentTimeMillis()}.surascene.json")
        atomicWrite(snapFile, SceneSerializer.toJson(scene, pretty = false))

        val snaps = Files.list(recoveryDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".surascene.json") }
                .sorted(Comparator.comparingLong<Path> { Files.getLastModifiedTime(it).toMillis() }.reversed())
                .collect(Collectors.toList())
        }
        if (snaps.size > maxSnapshots) {
            snaps.drop(maxSnapshots).forEach { Files.deleteIfExists(it) }
        }
        return snapFile
    }

    fun getLatestRecoverySnapshot(project: SuraProject): Pair<Path, Scene>? {
        val recoveryDir = project.rootDir.resolve(ProjectDirectoryLayout.RECOVERY_DIR)
        if (!Files.exists(recoveryDir)) return null
        val latest = Files.list(recoveryDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".surascene.json") }
                .max(Comparator.comparingLong { Files.getLastModifiedTime(it).toMillis() })
                .orElse(null)
        } ?: return null
        return runCatching {
            latest to SceneSerializer.fromJson(String(Files.readAllBytes(latest), StandardCharsets.UTF_8))
        }.getOrNull()
    }

    fun clearRecoverySnapshots(project: SuraProject) {
        val recoveryDir = project.rootDir.resolve(ProjectDirectoryLayout.RECOVERY_DIR)
        if (!Files.exists(recoveryDir)) return
        Files.list(recoveryDir).use { stream ->
            stream.forEach { Files.deleteIfExists(it) }
        }
    }

    // ---- Backup & Restore (ZIP) ----

    fun backupProjectToZip(project: SuraProject, destinationZip: Path): Path {
        Files.createDirectories(destinationZip.parent)
        ZipOutputStream(BufferedOutputStream(Files.newOutputStream(destinationZip))).use { zos ->
            Files.walk(project.rootDir).use { stream ->
                stream.filter { !Files.isDirectory(it) }.forEach { file ->
                    val rel = project.rootDir.relativize(file).toString().replace('\\', '/')
                    if (rel.startsWith(".sura/recovery")) return@forEach
                    zos.putNextEntry(ZipEntry(rel))
                    Files.copy(file, zos)
                    zos.closeEntry()
                }
            }
        }
        return destinationZip
    }

    fun restoreProjectFromZip(zipFile: Path, targetFolderName: String): Pair<SuraProject, Scene> {
        require(Files.exists(zipFile)) { "Backup archive not found: $zipFile" }
        val cleanFolder = targetFolderName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifEmpty { "RestoredProject" }
        var targetDir = workspaceRoot.resolve(cleanFolder)
        var i = 1
        while (Files.exists(targetDir)) {
            targetDir = workspaceRoot.resolve("${cleanFolder}_$i")
            i++
        }
        Files.createDirectories(targetDir)
        ZipInputStream(BufferedInputStream(Files.newInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outPath = targetDir.resolve(entry.name).normalize()
                require(outPath.startsWith(targetDir.normalize())) { "Blocked Zip Slip entry: ${entry.name}" }
                if (entry.isDirectory) {
                    Files.createDirectories(outPath)
                } else {
                    Files.createDirectories(outPath.parent)
                    Files.copy(zis, outPath, StandardCopyOption.REPLACE_EXISTING)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return openProject(targetDir)
    }

    // ---- Internals ----

    private fun ensureDirectoryLayout(root: Path) {
        Files.createDirectories(root)
        for (folder in ProjectDirectoryLayout.REQUIRED_FOLDERS) {
            Files.createDirectories(root.resolve(folder))
        }
    }

    private fun populateTemplate(project: SuraProject, template: ProjectTemplate): Scene {
        // Install built-in high-resolution pixel art, terrain, props, 3D models & WAV SFX starter pack
        BuiltInAssetPackGenerator.installStarterPack(project.rootDir)

        val scene = Scene(name = "SampleScene", dimensionMode = template.defaultMode)
        when (template) {
            ProjectTemplate.CAR_RACING_3D -> ApexDriftTemplate.populate(scene)
        }
        // Make sure every built-in asset the template references exists on disk.
        BuiltInAssetPackGenerator.installAssetsForScene(project.rootDir, scene)
        return scene
    }

    private fun recordRecent(project: SuraProject) {
        val current = listRecentProjects().filterNot {
            java.nio.file.Paths.get(it.path).normalize() == project.rootDir.normalize()
        }.toMutableList()
        current.add(
            0,
            RecentProjectEntry(
                id = project.config.id,
                name = project.config.name,
                path = project.rootDir.toAbsolutePath().toString(),
                lastOpenedMillis = System.currentTimeMillis(),
                dimensionMode = project.config.defaultDimensionMode,
            ),
        )
        writeRecents(current.take(20))
    }

    private fun writeRecents(entries: List<RecentProjectEntry>) {
        val arr = JsonValue.JArray()
        for (e in entries) {
            arr.add(
                JsonValue.JObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("path", e.path)
                    .put("lastOpenedMillis", e.lastOpenedMillis)
                    .put("dimensionMode", e.dimensionMode.name),
            )
        }
        atomicWrite(recentIndexFile, JsonCodec.stringify(JsonValue.JObject().put("recent", arr)))
    }

    private fun atomicWrite(target: Path, content: String) {
        Files.createDirectories(target.parent)
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        val tmp = target.parent.resolve("${target.fileName}.tmp")
        try {
            Files.write(tmp, bytes)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            Files.write(target, bytes)
        }
    }

    private fun copyDirectory(source: Path, target: Path) {
        Files.walk(source).use { stream ->
            stream.forEach { src ->
                val rel = source.relativize(src)
                val dest = target.resolve(rel)
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dest)
                } else {
                    Files.createDirectories(dest.parent)
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }
}
