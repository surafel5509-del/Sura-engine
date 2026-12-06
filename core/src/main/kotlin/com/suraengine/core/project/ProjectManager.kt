package com.suraengine.core.project

import com.suraengine.core.animation.AnimationClip
import com.suraengine.core.animation.AnimationSerializer
import com.suraengine.core.animation.InterpolationMode
import com.suraengine.core.animation.TrackTargetProperty
import com.suraengine.core.assets.BuiltInAssetPackGenerator
import com.suraengine.core.components.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.assets.gltf.DemoGlbFactory
import com.suraengine.core.assets.gltf.GlbImporter
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import com.suraengine.core.scripting.ScriptTemplates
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
    EMPTY_2D("Empty 2D Project", DimensionMode.MODE_2D, "Minimal 2D scene with orthographic camera."),
    PLATFORMER_2D("2D Platformer Starter", DimensionMode.MODE_2D, "Box2D player, ground platforms, jump script, and particle emitter."),
    TOP_DOWN_2D("2D Top-Down Starter", DimensionMode.MODE_2D, "Zero-gravity 2D scene with tilemap, top-down controller, and radial light."),
    BASIC_3D("Basic 3D Starter", DimensionMode.MODE_3D, "Perspective camera, directional light, 3D floor, rotating cube, and 3D bounds."),
    ZOMBIE_SHOOTER_2D(
        "DeadZone 2D — Zombie Shooter",
        DimensionMode.MODE_2D,
        "Flagship 2D shooter: tactical survivor with tracer fire, 3 infected AI types, medkit/ammo loot, dark radial lighting & night skyline.",
    ),
    CAR_RACING_3D(
        "Apex Drift 3D — Car Racing",
        DimensionMode.MODE_3D,
        "Flagship 3D racer: rigidbody GT coupe, chase camera, nitro boost pads, stunt ramp, neon city, spatial engine audio & HUD.",
    ),
    NEON_RUNNER_2D(
        "Neon Runner 2D — Animated Endless Runner",
        DimensionMode.MODE_2D,
        "Animated 2D runner: parallax neon skyline, animated sprinter with a looping run clip, auto-scroll speed, jump arc, dash and HUD.",
    ),
    CRYSTAL_VALLEY_3D(
        "Crystal Valley 3D — Animated Character",
        DimensionMode.MODE_3D,
        "Animated 3D scene: an imported rigged GLB robot playing Idle/Wave skeletal clips, terrain, glowing crystals, lights and a third-person script.",
    ),
}

data class ProjectConfig(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var packageName: String,
    var versionName: String = "1.0.0",
    var versionCode: Int = 1,
    var schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    var engineVersion: String = "5.0.0",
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
        template: ProjectTemplate = ProjectTemplate.PLATFORMER_2D,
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
            ProjectTemplate.EMPTY_2D -> {
                scene.createObject(
                    name = "Main Camera",
                    position = Vec3(0f, 0f, 10f),
                    components = listOf(CameraComponent(projection = CameraProjection.ORTHOGRAPHIC, orthographicSize = 10f)),
                )
            }
            ProjectTemplate.PLATFORMER_2D -> {
                scene.gravity2D = Vec2(0f, -18f)
                scene.clearColor = ColorRgba.fromHex("#3B8EEB")

                scene.createObject(
                    name = "Main Camera",
                    position = Vec3(0.5f, 0.4f, 10f),
                    components = listOf(
                        CameraComponent(
                            projection = CameraProjection.ORTHOGRAPHIC,
                            orthographicSize = 8.4f,
                            clearColor = ColorRgba.fromHex("#3B8EEB"),
                        ),
                    ),
                )
                scene.createObject(
                    name = "Directional Light",
                    position = Vec3(2f, 6f, 2f),
                    components = listOf(
                        LightComponent(lightType = LightType.DIRECTIONAL, color = ColorRgba.fromHex("#FFF6E5"), intensity = 1.0f),
                    ),
                )
                val scriptPath = "Scripts/PlatformerController.java"
                atomicWrite(project.resolve(scriptPath), ScriptTemplates.platformerController("PlatformerController"))

                val idleClip = AnimationClip(name = "PlayerPulse", durationSeconds = 1.0f, loop = true).apply {
                    getOrCreateTrack(TrackTargetProperty.SCALE_Y).apply {
                        upsertKeyframe(0.0f, 1.0f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.5f, 1.04f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(1.0f, 1.0f, InterpolationMode.EASE_IN_OUT)
                    }
                }
                val animPath = "Assets/Animations/PlayerPulse.suraanim.json"
                atomicWrite(project.resolve(animPath), AnimationSerializer.toJson(idleClip))

                // Scenic parallax backdrop
                scene.createObject(
                    name = "Background",
                    position = Vec3(0.5f, 0.5f, 0f),
                    components = listOf(
                        ParallaxComponent(
                            textureAssetPath = "Assets/Textures/Environment/bg_sky_mountains.png",
                            scrollFactorX = 0.25f,
                            scrollFactorY = 0.1f,
                            repeatX = true,
                            sortingOrder = -30,
                        ),
                    ),
                )
                scene.createObject(
                    name = "Cloud_Left",
                    position = Vec3(-5.2f, 2.9f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Environment/cloud.png",
                            width = 2.8f,
                            height = 1.15f,
                            sortingOrder = -20,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
                scene.createObject(
                    name = "Cloud_Right",
                    position = Vec3(3.6f, 3.1f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Environment/cloud.png",
                            width = 2.5f,
                            height = 1.05f,
                            sortingOrder = -20,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
                scene.createObject(
                    name = "OakTree",
                    position = Vec3(-4.6f, 0.15f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Environment/tree_oak.png",
                            width = 3.2f,
                            height = 3.7f,
                            sortingOrder = -5,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
                scene.createObject(
                    name = "Bush_Decor",
                    position = Vec3(-2.8f, -1.25f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Environment/bush.png",
                            width = 1.4f,
                            height = 0.85f,
                            sortingOrder = -4,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )

                // Stepped lush grass-topped terrain
                scene.createObject(
                    name = "Ground",
                    position = Vec3(-2.4f, -2.8f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Terrain/terrain.png",
                            width = 10.0f,
                            height = 2.4f,
                            sortingOrder = 0,
                            filterMode = TextureFilterMode.NEAREST,
                            wrapMode = TextureWrapMode.REPEAT,
                            tilingX = 5.0f,
                            tilingY = 1.0f,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(10.0f, 2.4f)),
                    ),
                ).also { it.tag = "Ground" }

                scene.createObject(
                    name = "Ground_Lower",
                    position = Vec3(6.6f, -3.2f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Terrain/terrain.png",
                            width = 8.0f,
                            height = 2.0f,
                            sortingOrder = 0,
                            filterMode = TextureFilterMode.NEAREST,
                            wrapMode = TextureWrapMode.REPEAT,
                            tilingX = 4.0f,
                            tilingY = 1.0f,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(8.0f, 2.0f)),
                    ),
                ).also { it.tag = "Ground" }

                scene.createObject(
                    name = "FloatingPlatform",
                    position = Vec3(5.0f, 1.05f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Terrain/platform_float.png",
                            width = 3.5f,
                            height = 1.05f,
                            sortingOrder = 1,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(3.3f, 0.85f)),
                    ),
                ).also { it.tag = "Ground" }

                // Hero Player with pixel-art sprite, Box2D physics, audio, animation & script
                scene.createObject(
                    name = "Player",
                    position = Vec3(-1.1f, -0.55f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Characters/hero.png",
                            width = 1.35f,
                            height = 1.55f,
                            sortingOrder = 10,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC, mass = 1.0f, gravityScale = 1.0f, fixedRotation = true),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(0.88f, 1.42f)),
                        AudioSourceComponent(audioAssetPath = "Assets/Audio/jump.wav", volume = 0.8f),
                        AnimatorComponent(animationClipPath = animPath, defaultClipName = "PlayerPulse"),
                        ScriptComponent(scriptAssetPath = scriptPath, className = "PlatformerController"),
                    ),
                ).also { it.tag = "Player" }

                // Row of 3 gleaming gold coins
                for (i in 0 until 3) {
                    scene.createObject(
                        name = "Coin_${i + 1}",
                        position = Vec3(2.2f + i * 0.92f, 0.15f, 0f),
                        components = listOf(
                            SpriteRendererComponent(
                                textureAssetPath = "Assets/Textures/Props/coin.png",
                                width = 0.72f,
                                height = 0.72f,
                                sortingOrder = 6,
                                filterMode = TextureFilterMode.NEAREST,
                            ),
                            Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.35f, isSensor = true),
                            AudioSourceComponent(audioAssetPath = "Assets/Audio/coin.wav", volume = 0.75f),
                        ),
                    ).also { it.tag = "Collectible" }
                }

                // Pushable wooden physics crate
                scene.createObject(
                    name = "WoodenCrate",
                    position = Vec3(4.25f, -1.6f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Props/crate.png",
                            width = 1.15f,
                            height = 1.15f,
                            sortingOrder = 5,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC, mass = 1.5f, linearDamping = 0.35f),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(1.12f, 1.12f), friction = 0.55f),
                    ),
                ).also { it.tag = "Prop" }

                scene.createObject(
                    name = "SparkEmitter",
                    position = Vec3(3.1f, 0.35f, 0f),
                    components = listOf(
                        ParticleEmitterComponent(
                            maxParticles = 32,
                            emissionRate = 8f,
                            textureAssetPath = "Assets/Textures/VFX/particle_star.png",
                            startSize = 0.24f,
                            endSize = 0.04f,
                        ),
                    ),
                )
            }
            ProjectTemplate.TOP_DOWN_2D -> {
                scene.gravity2D = Vec2(0f, 0f)
                scene.createObject(
                    name = "Main Camera",
                    position = Vec3(0f, 0f, 10f),
                    components = listOf(CameraComponent(projection = CameraProjection.ORTHOGRAPHIC, orthographicSize = 10f)),
                )
                val scriptPath = "Scripts/TopDownController.java"
                atomicWrite(project.resolve(scriptPath), ScriptTemplates.topDownController("TopDownController"))

                val tileMap = TileMapComponent(
                    columns = 12,
                    rows = 8,
                    tilesetAssetPath = "Assets/Textures/Terrain/tileset_platformer.png",
                    tilesetCols = 4,
                    tilesetRows = 4,
                )
                for (x in -6..5) {
                    for (y in -4..3) {
                        val tile = if (x == -6 || x == 5 || y == -4 || y == 3) 1 else 2
                        tileMap.layers[0].setTile(x, y, tile)
                    }
                }
                scene.createObject(name = "LevelTileMap", components = listOf(tileMap))
                scene.createObject(
                    name = "Explorer",
                    position = Vec3(0f, 0f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Characters/hero.png",
                            width = 1.1f,
                            height = 1.25f,
                            sortingOrder = 5,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC, gravityScale = 0f, linearDamping = 4f),
                        Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.45f),
                        LightComponent(lightType = LightType.LIGHT_2D_RADIAL, color = ColorRgba.fromHex("#FFE9B8"), intensity = 0.9f, range = 5.5f),
                        ScriptComponent(scriptAssetPath = scriptPath, className = "TopDownController"),
                    ),
                )
                scene.createObject(
                    name = "TreasureChest",
                    position = Vec3(2.8f, 1.2f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Props/chest.png",
                            width = 1.2f,
                            height = 0.9f,
                            sortingOrder = 4,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
                scene.createObject(
                    name = "SlimeEnemy",
                    position = Vec3(-2.5f, -1.0f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Characters/slime_enemy.png",
                            width = 1.0f,
                            height = 0.85f,
                            sortingOrder = 4,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
            }
            ProjectTemplate.BASIC_3D -> {
                scene.createObject(
                    name = "Main Camera 3D",
                    position = Vec3(0f, 4f, 9f),
                    components = listOf(
                        CameraComponent(projection = CameraProjection.PERSPECTIVE, fieldOfView = 60f, nearClip = 0.1f, farClip = 300f),
                    ),
                )
                scene.createObject(
                    name = "Sun Light",
                    position = Vec3(4f, 8f, 4f),
                    components = listOf(
                        LightComponent(lightType = LightType.DIRECTIONAL, direction = Vec3(-0.5f, -1f, -0.4f), intensity = 1.0f),
                    ),
                )
                val scriptPath = "Scripts/AutoRotator3D.java"
                atomicWrite(project.resolve(scriptPath), ScriptTemplates.autoRotator3D("AutoRotator3D"))

                scene.createObject(
                    name = "Ground Plane",
                    position = Vec3(0f, 0f, 0f),
                    components = listOf(
                        TransformComponent(position = Vec3(0f, -0.5f, 0f), scale = Vec3(14f, 0.2f, 14f)),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = ColorRgba.WHITE,
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_checker.png",
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(1f, 1f, 1f)),
                    ),
                )
                scene.createObject(
                    name = "Hero Cube",
                    position = Vec3(0f, 1.2f, 0f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = ColorRgba.WHITE,
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(1f, 1f, 1f)),
                        ScriptComponent(scriptAssetPath = scriptPath, className = "AutoRotator3D"),
                    ),
                )
                scene.createObject(
                    name = "Temple Pillar",
                    position = Vec3(-3.2f, 0.0f, -1.8f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = "Assets/Models/pillar.obj",
                            diffuseColor = ColorRgba.fromHex("#C8CFD9"),
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(1f, 2.2f, 1f)),
                    ),
                )
                scene.createObject(
                    name = "Accent Sphere",
                    position = Vec3(3f, 1.0f, -1.5f),
                    components = listOf(
                        MeshRendererComponent(primitiveType = PrimitiveMeshType.SPHERE, diffuseColor = ColorRgba.MUTED_AMBER),
                        Collider3DComponent(shape = ColliderShape3D.SPHERE, radius = 0.5f),
                    ),
                )
            }
            ProjectTemplate.ZOMBIE_SHOOTER_2D -> {
                // ---- Night ambience & environment -------------------------------
                scene.gravity2D = Vec2(0f, 0f) // top-down: no falling
                scene.clearColor = ColorRgba.fromHex("#07090F")
                scene.ambientLight = ColorRgba(0.34f, 0.36f, 0.42f, 1f)

                scene.createObject(
                    name = "MainCamera2D",
                    position = Vec3(0f, 0f, 10f),
                    components = listOf(
                        CameraComponent(
                            projection = CameraProjection.ORTHOGRAPHIC,
                            orthographicSize = 7.4f,
                            clearColor = ColorRgba.fromHex("#07090F"),
                        ),
                    ),
                )
                scene.createObject(
                    name = "NightSkyline",
                    position = Vec3(0f, 0f, 6f),
                    components = listOf(
                        ParallaxComponent(
                            textureAssetPath = "Assets/Textures/Environment/bg_deadzone_night.png",
                            scrollFactorX = 0.08f,
                            scrollFactorY = 0.04f,
                            sortingOrder = -50,
                        ),
                    ),
                )
                scene.createObject(
                    name = "CrackedFloor",
                    position = Vec3(0f, 0f, 2f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Terrain/deadzone_asphalt.png",
                            width = 30f,
                            height = 18f,
                            tilingX = 15f,
                            tilingY = 9f,
                            wrapMode = TextureWrapMode.REPEAT,
                            sortingOrder = -30,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                    ),
                )
                val wallY = 7.4f
                val barricades = listOf(
                    BarricadeSpec("Barricade_N", 0f, wallY, 26f, 0.8f),
                    BarricadeSpec("Barricade_S", 0f, -wallY, 26f, 0.8f),
                    BarricadeSpec("Barricade_W", -13.4f, 0f, 0.8f, 15.6f),
                    BarricadeSpec("Barricade_E", 13.4f, 0f, 0.8f, 15.6f),
                )
                for (wall in barricades) {
                    scene.createObject(
                        name = wall.name,
                        position = Vec3(wall.x, wall.y, 1f),
                        components = listOf(
                            SpriteRendererComponent(
                                textureAssetPath = "Assets/Textures/Terrain/deadzone_wall.png",
                                width = wall.width,
                                height = wall.height,
                                tilingX = if (wall.width > wall.height) 6f else 1f,
                                tilingY = if (wall.height > wall.width) 9f else 1f,
                                wrapMode = TextureWrapMode.REPEAT,
                                sortingOrder = -20,
                                filterMode = TextureFilterMode.NEAREST,
                            ),
                            Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(wall.width, wall.height), isSensor = false),
                        ),
                    )
                }

                // ---- Player ----------------------------------------------------
                val survivorScript = "Scripts/ZombieSurvivorController.java"
                atomicWrite(project.resolve(survivorScript), ScriptTemplates.zombieSurvivorController("ZombieSurvivorController"))
                scene.createObject(
                    name = "Survivor",
                    position = Vec3(0f, 0f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Characters/survivor_topdown.png",
                            width = 0.95f,
                            height = 0.95f,
                            sortingOrder = 20,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Rigidbody2DComponent(bodyType = PhysicsBodyType.KINEMATIC, gravityScale = 0f, fixedRotation = true),
                        Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.36f),
                        LightComponent(
                            lightType = LightType.LIGHT_2D_RADIAL,
                            color = ColorRgba.fromHex("#FFEFC4"),
                            intensity = 1.15f,
                            range = 6.2f,
                        ),
                        ScriptComponent(scriptAssetPath = survivorScript, className = "ZombieSurvivorController"),
                    ),
                )
                scene.createObject(
                    name = "PlayerFlashlight",
                    position = Vec3(0f, 0f, -1f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/VFX/survivor_flashlight.png",
                            width = 5.5f,
                            height = 5.5f,
                            sortingOrder = 12,
                            color = ColorRgba(1f, 0.96f, 0.82f, 0.42f),
                            filterMode = TextureFilterMode.LINEAR,
                        ),
                    ),
                )
                val muzzle = scene.createObject(
                    name = "MuzzleFlash",
                    position = Vec3(0f, 0.9f, -2f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/VFX/muzzle_flash.png",
                            width = 0.75f,
                            height = 0.75f,
                            sortingOrder = 26,
                            color = ColorRgba.fromHex("#FFD98A"),
                            filterMode = TextureFilterMode.LINEAR,
                        ),
                    ),
                )
                muzzle.active = false
                val tracer = scene.createObject(
                    name = "TracerBullet",
                    position = Vec3(0f, 0f, -2f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/VFX/tracer_bullet.png",
                            width = 0.5f,
                            height = 0.5f,
                            sortingOrder = 24,
                            filterMode = TextureFilterMode.LINEAR,
                        ),
                    ),
                )
                tracer.active = false

                // ---- Infected --------------------------------------------------
                val enemies = listOf(
                    InfectedSpec("Zombie_Walker_1", "zombie_walker", 1.0f, 2.15f, -6.5f, 3.2f, "ZombieWalkerAI", "#FFFFFF"),
                    InfectedSpec("Zombie_Runner_2", "zombie_runner", 0.95f, 3.6f, 6.8f, -3.0f, "ZombieRunnerAI", "#FFD2D2"),
                    InfectedSpec("Zombie_Brute_3", "zombie_brute", 1.55f, 1.35f, -7.2f, -4.4f, "ZombieBruteAI", "#EAF0DA"),
                )
                for (enemy in enemies) {
                    val path = "Scripts/${enemy.className}.java"
                    val template = ScriptTemplates.zombieEnemyAI(enemy.className)
                        .replace("chaseSpeed = 2.15f", "chaseSpeed = ${enemy.chaseSpeed}f")
                    atomicWrite(project.resolve(path), template)
                    scene.createObject(
                        name = enemy.name,
                        position = Vec3(enemy.x, enemy.y, 0f),
                        components = listOf(
                            SpriteRendererComponent(
                                textureAssetPath = "Assets/Textures/Characters/${enemy.texture}.png",
                                width = enemy.size,
                                height = enemy.size,
                                sortingOrder = 18,
                                color = ColorRgba.fromHex(enemy.tint),
                                filterMode = TextureFilterMode.NEAREST,
                            ),
                            Rigidbody2DComponent(bodyType = PhysicsBodyType.KINEMATIC, gravityScale = 0f, fixedRotation = true),
                            Collider2DComponent(
                                shape = ColliderShape2D.CIRCLE,
                                radius = enemy.size * 0.34f,
                                isSensor = true,
                            ),
                            ScriptComponent(scriptAssetPath = path, className = enemy.className),
                        ),
                    )
                }

                // ---- Loot pickups ---------------------------------------------
                scene.createObject(
                    name = "Medkit_Pickup",
                    position = Vec3(5.2f, 4.6f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Props/medkit_pickup.png",
                            width = 0.8f,
                            height = 0.8f,
                            sortingOrder = 16,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(0.7f, 0.7f), isSensor = true),
                    ),
                )
                scene.createObject(
                    name = "AmmoCrate_Pickup",
                    position = Vec3(-5.4f, 4.9f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Props/ammo_crate_pickup.png",
                            width = 0.9f,
                            height = 0.75f,
                            sortingOrder = 16,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(0.8f, 0.65f), isSensor = true),
                    ),
                )

                // Blood decal + ambient dust so the scene reads as a battlefield
                scene.createObject(
                    name = "BloodDecal",
                    position = Vec3(2.2f, -2.4f, 2f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/VFX/blood_splatter.png",
                            width = 1.6f,
                            height = 1.6f,
                            sortingOrder = -25,
                            color = ColorRgba(1f, 1f, 1f, 0.75f),
                            filterMode = TextureFilterMode.LINEAR,
                        ),
                    ),
                )
                scene.createObject(
                    name = "EmberDust",
                    position = Vec3(0f, 2f, 1.5f),
                    components = listOf(
                        ParticleEmitterComponent(
                            maxParticles = 90,
                            emissionRate = 22f,
                            lifetime = 3.4f,
                            startSize = 0.18f,
                            endSize = 0.02f,
                            startColor = ColorRgba.fromHex("#FFB35C", 0.7f),
                            endColor = ColorRgba.fromHex("#7A2B12", 0f),
                            velocityMin = Vec2(-0.35f, 0.25f),
                            velocityMax = Vec2(0.35f, 1.1f),
                            gravity = Vec2(0f, 0.15f),
                            textureAssetPath = "Assets/Textures/VFX/particle_glow.png",
                        ),
                    ),
                )
            }
            ProjectTemplate.NEON_RUNNER_2D -> {
                scene.name = "NeonRunner"
                scene.gravity2D = Vec2(0f, -30f)
                scene.clearColor = ColorRgba.fromHex("#120A2A")

                scene.createObject(
                    name = "Main Camera",
                    position = Vec3(0.4f, 0.2f, 10f),
                    components = listOf(
                        CameraComponent(
                            projection = CameraProjection.ORTHOGRAPHIC,
                            orthographicSize = 9.2f,
                            clearColor = ColorRgba.fromHex("#120A2A"),
                        ),
                    ),
                )
                scene.createObject(
                    name = "Directional Light",
                    position = Vec3(2f, 6f, 2f),
                    components = listOf(
                        LightComponent(lightType = LightType.DIRECTIONAL, color = ColorRgba.fromHex("#FFE3FF"), intensity = 1.05f),
                    ),
                )

                // Parallax skyline + scanline glow behind the play field.
                scene.createObject(
                    name = "SkylineBack",
                    position = Vec3(0.5f, 0.55f, 0f),
                    components = listOf(
                        ParallaxComponent(
                            textureAssetPath = "Assets/Textures/Environment/bg_sky_mountains.png",
                            scrollFactorX = 0.18f,
                            scrollFactorY = 0f,
                            repeatX = true,
                            sortingOrder = -40,
                        ),
                    ),
                )
                scene.createObject(
                    name = "SkylineFront",
                    position = Vec3(0.5f, 0.42f, 0f),
                    components = listOf(
                        ParallaxComponent(
                            textureAssetPath = "Assets/Textures/Environment/bg_sky_mountains.png",
                            scrollFactorX = 0.42f,
                            scrollFactorY = 0f,
                            repeatX = true,
                            sortingOrder = -30,
                        ),
                    ),
                )

                // Neon ground strip, tiled to read as an endless track.
                scene.createObject(
                    name = "Ground",
                    position = Vec3(0f, -3.0f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Terrain/terrain.png",
                            width = 24f,
                            height = 1.6f,
                            sortingOrder = 1,
                        ),
                        Collider2DComponent(shape = ColliderShape2D.BOX, size = Vec2(24f, 1.6f)),
                    ),
                ).also { it.tag = "Ground" }

                // Animated runner: a procedural run clip baked to a project asset.
                val runClip = AnimationClip(name = "NeonRun", durationSeconds = 0.7f, loop = true).apply {
                    getOrCreateTrack(TrackTargetProperty.SCALE_Y).apply {
                        upsertKeyframe(0.0f, 1.0f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.18f, 1.07f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.35f, 1.0f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.53f, 1.05f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.7f, 1.0f, InterpolationMode.EASE_IN_OUT)
                    }
                    getOrCreateTrack(TrackTargetProperty.ROTATION_Z).apply {
                        upsertKeyframe(0.0f, 0f, InterpolationMode.LINEAR)
                        upsertKeyframe(0.18f, 2.5f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.35f, 0f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.53f, -2.5f, InterpolationMode.EASE_IN_OUT)
                        upsertKeyframe(0.7f, 0f, InterpolationMode.EASE_IN_OUT)
                    }
                }
                val runClipPath = "Assets/Animations/NeonRun.suraanim.json"
                atomicWrite(project.resolve(runClipPath), AnimationSerializer.toJson(runClip))

                val scriptPath = "Scripts/NeonRunnerController.java"
                atomicWrite(project.resolve(scriptPath), ScriptTemplates.neonRunnerController("NeonRunnerController"))

                scene.createObject(
                    name = "Runner",
                    position = Vec3(-1.6f, -2.2f, 0f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Characters/hero.png",
                            width = 1.25f,
                            height = 1.5f,
                            sortingOrder = 10,
                            filterMode = TextureFilterMode.NEAREST,
                        ),
                        AnimatorComponent(
                            animationClipPath = runClipPath,
                            defaultClipName = "NeonRun",
                            speed = 1.2f,
                            playOnAwake = true,
                        ),
                        AudioSourceComponent(audioAssetPath = "Assets/Audio/jump.wav", volume = 0.65f),
                        ScriptComponent(scriptAssetPath = scriptPath, className = "NeonRunnerController"),
                    ),
                ).also { it.tag = "Player" }

                // Collectible shards floating above the track.
                for (i in 0 until 5) {
                    scene.createObject(
                        name = "Shard_${i + 1}",
                        position = Vec3(-4.0f + i * 1.9f, 0.9f + (i % 2) * 0.5f, 0f),
                        components = listOf(
                            SpriteRendererComponent(
                                textureAssetPath = "Assets/Textures/Props/coin.png",
                                width = 0.62f,
                                height = 0.62f,
                                sortingOrder = 8,
                                filterMode = TextureFilterMode.NEAREST,
                            ),
                            Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.3f, isSensor = true),
                        ),
                    ).also { it.tag = "Collectible" }
                }

                scene.createObject(
                    name = "NeonSparks",
                    position = Vec3(-1.6f, -2.3f, 0f),
                    components = listOf(
                        ParticleEmitterComponent(
                            maxParticles = 40,
                            emissionRate = 14f,
                            textureAssetPath = "Assets/Textures/VFX/particle_star.png",
                            startSize = 0.22f,
                            endSize = 0.03f,
                        ),
                    ),
                )
            }
            ProjectTemplate.CRYSTAL_VALLEY_3D -> {
                scene.name = "CrystalValley"
                scene.gravity3D = Vec3(0f, -18f, 0f)
                scene.clearColor = ColorRgba.fromHex("#0B1026")
                scene.skyPreset = SkyPreset.GOLDEN_SUNSET
                scene.fogEnabled = true
                scene.fogColor = ColorRgba.fromHex("#3A2C5C")
                scene.fogStart = 28f
                scene.fogEnd = 120f

                // ---- Real animation import: generate a rigged GLB, run the import pipeline ------
                val glbBytes = DemoGlbFactory.buildBytes()
                val glbImport = GlbImporter.import(project.rootDir, DemoGlbFactory.FILE_NAME, glbBytes)
                val clipPaths = glbImport.animationClipPaths

                scene.createObject(
                    name = "Main Camera",
                    position = Vec3(0f, 4.6f, 9.5f),
                    components = listOf(
                        CameraComponent(
                            projection = CameraProjection.PERSPECTIVE,
                            fieldOfView = 55f,
                            nearClip = 0.1f,
                            farClip = 400f,
                            clearColor = ColorRgba.fromHex("#0B1026"),
                        ),
                    ),
                )
                scene.createObject(
                    name = "Moonlight",
                    position = Vec3(-8f, 14f, 6f),
                    components = listOf(
                        LightComponent(lightType = LightType.DIRECTIONAL, color = ColorRgba.fromHex("#BBD4FF"), intensity = 0.85f),
                    ),
                )
                scene.createObject(
                    name = "CrystalGlow",
                    position = Vec3(4.5f, 3.2f, -2.5f),
                    components = listOf(
                        LightComponent(lightType = LightType.POINT, color = ColorRgba.fromHex("#5FE3FF"), intensity = 3.2f, range = 26f),
                    ),
                )

                // Ground plate + ring of crystals (real meshes, not sprites).
                scene.createObject(
                    name = "ValleyFloor",
                    position = Vec3(0f, -0.5f, 0f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = ColorRgba.fromHex("#243353"),
                            metallic = 0.1f,
                            roughness = 0.85f,
                        ),
                        TransformComponent(scale = Vec3(26f, 1f, 26f)),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(26f, 1f, 26f)),
                    ),
                )
                for (i in 0 until 6) {
                    val angle = i * (Math.PI.toFloat() * 2f / 6f)
                    scene.createObject(
                        name = "Crystal_${i + 1}",
                        position = Vec3(kotlin.math.cos(angle) * 6.5f, 1.2f, kotlin.math.sin(angle) * 6.5f),
                        components = listOf(
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.PYRAMID,
                                diffuseColor = ColorRgba.fromHex(if (i % 2 == 0) "#5FE3FF" else "#B77BFF"),
                                metallic = 0.55f,
                                roughness = 0.18f,
                                emissiveColor = ColorRgba.fromHex("#1E6C8C"),
                            ),
                            TransformComponent(scale = Vec3(0.9f, 2.4f, 0.9f)),
                        ),
                    )
                }

                // ---- Animated hero: imported rig + AnimatorComponent + gameplay script ----------
                val wardenScript = "Scripts/WardenController3D.java"
                atomicWrite(project.resolve(wardenScript), ScriptTemplates.wardenController3D("WardenController3D"))

                scene.createObject(
                    name = "Warden",
                    position = Vec3(0f, 0f, 0f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = glbImport.modelRelativePath,
                            diffuseColor = ColorRgba.fromHex("#D08A38"),
                            metallic = 0.35f,
                            roughness = 0.55f,
                        ),
                        AnimatorComponent(
                            animationClipPath = "",
                            defaultClipName = "warden_robot_Idle",
                            speed = 1f,
                            loop = true,
                            playOnAwake = true,
                            skeletalClipPaths = clipPaths,
                            crossFadeSeconds = 0.25f,
                        ),
                        AudioSourceComponent(audioAssetPath = "Assets/Audio/jump.wav", volume = 0.5f),
                        ScriptComponent(scriptAssetPath = wardenScript, className = "WardenController3D"),
                    ),
                ).also { it.tag = "Player" }

                scene.createObject(
                    name = "OrbitCameraRig",
                    position = Vec3(0f, 3.2f, 7.5f),
                    components = listOf(
                        ScriptComponent(
                            scriptAssetPath = "Scripts/OrbitCameraRig.java",
                            className = "OrbitCameraRig",
                        ),
                    ),
                )
                val orbitScript = "Scripts/OrbitCameraRig.java"
                atomicWrite(
                    project.resolve(orbitScript),
                    ScriptTemplates.emptyBehaviour("OrbitCameraRig")
                        .replace(
                            "public float speed = 4.0f;",
                            """
                            public float orbitRadius = 7.4f;
                            public float orbitHeight = 3.4f;
                            public float angle = 0.0f;
                            """.trimIndent(),
                        )
                        .replace(
                            "// Update game logic each frame",
                            """
                            angle += dt * 0.35f;
                            float cx = transform.getX() + Math.cos(angle) * orbitRadius;
                            float cz = transform.getZ() + Math.sin(angle) * orbitRadius;
                            scene.setCamera3D(cx, orbitHeight, cz, 0.0f, 1.2f, 0.0f);
                            """.trimIndent(),
                        ),
                )
            }
            ProjectTemplate.CAR_RACING_3D -> {
                // ---- Environment: golden-hour coastal circuit -------------------
                scene.applySkyPreset(SkyPreset.GOLDEN_SUNSET)
                scene.fogEnabled = true
                scene.fogColor = ColorRgba.fromHex("#E89260")
                scene.fogDensity = 0.010f
                scene.fogStart = 55f
                scene.fogEnd = 210f
                scene.shadowsEnabled = true
                scene.gravity3D = Vec3(0f, -22f, 0f)

                scene.createObject(
                    name = "MainCamera3D",
                    position = Vec3(0f, 5.4f, 14f),
                    components = listOf(
                        CameraComponent(
                            projection = CameraProjection.PERSPECTIVE,
                            fieldOfView = 62f,
                            nearClip = 0.1f,
                            farClip = 400f,
                            clearColor = ColorRgba.fromHex("#E07C4A"),
                        ),
                        AudioListenerComponent(masterVolume = 1f, vehicleVolume = 0.95f),
                    ),
                )
                scene.createObject(
                    name = "Sun Light",
                    position = Vec3(-18f, 26f, -12f),
                    components = listOf(
                        LightComponent(
                            lightType = LightType.DIRECTIONAL,
                            color = ColorRgba.fromHex("#FFD5A0"),
                            intensity = 1.35f,
                            direction = Vec3(0.55f, -1f, 0.42f),
                            castShadows = true,
                        ),
                    ),
                )

                // ---- Asphalt circuit -------------------------------------------
                scene.createObject(
                    name = "Track_Asphalt",
                    position = Vec3(0f, 0f, -30f),
                    components = listOf(
                        TransformComponent(position = Vec3(0f, -0.25f, -30f), scale = Vec3(34f, 0.5f, 190f)),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = ColorRgba.fromHex("#6E737B"),
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_asphalt.png",
                            tilingX = 8f,
                            tilingY = 42f,
                            shadingMode = MaterialShadingMode.LIT_PBR,
                            roughness = 0.72f,
                            metallic = 0.05f,
                            receiveShadows = true,
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(34f, 0.5f, 190f), friction = 0.9f, restitution = 0.02f),
                    ),
                )
                for ((railName, rx) in listOf("Guardrail_L" to -17f, "Guardrail_R" to 17f)) {
                    scene.createObject(
                        name = railName,
                        position = Vec3(rx, 0.55f, -30f),
                        components = listOf(
                            TransformComponent(position = Vec3(rx, 0.55f, -30f), scale = Vec3(0.6f, 1.1f, 190f)),
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.BOX,
                                diffuseColor = ColorRgba.fromHex("#DBE3EC"),
                                diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                                metallic = 0.85f,
                                roughness = 0.28f,
                                tilingX = 3f,
                                tilingY = 24f,
                            ),
                            Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(0.6f, 1.1f, 190f)),
                        ),
                    )
                }
                scene.createObject(
                    name = "NeonHorizon",
                    position = Vec3(0f, 0.35f, -124f),
                    components = listOf(
                        TransformComponent(position = Vec3(0f, 0.35f, -124f), scale = Vec3(34f, 0.3f, 2f)),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            emissiveColor = ColorRgba.fromHex("#35E7FF"),
                            emissiveIntensity = 2.4f,
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_neon_glow.png",
                            shadingMode = MaterialShadingMode.LIT_PBR,
                            castShadows = false,
                        ),
                    ),
                )

                // ---- Player car -------------------------------------------------
                val carScript = "Scripts/CarRacingController3D.java"
                atomicWrite(project.resolve(carScript), ScriptTemplates.carRacingController3D("CarRacingController3D"))
                scene.createObject(
                    name = "GT_Racer",
                    position = Vec3(0f, 0.75f, 34f),
                    components = listOf(
                        TransformComponent(position = Vec3(0f, 0.75f, 34f), scale = Vec3(1f, 1f, 1f)),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = "Assets/Models/sports_car_3d.obj",
                            diffuseColor = ColorRgba.fromHex("#D8342F"),
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_racing_stripe.png",
                            metallic = 0.55f,
                            roughness = 0.22f,
                            shadingMode = MaterialShadingMode.LIT_PBR,
                            castShadows = true,
                            receiveShadows = true,
                        ),
                        Rigidbody3DComponent(
                            bodyType = PhysicsBodyType.DYNAMIC,
                            mass = 1180f,
                            drag = 0.12f,
                            angularDrag = 0.6f,
                            gravityScale = 1.7f,
                            useGravity = true,
                            freezeRotationX = true,
                            freezeRotationZ = true,
                            friction = 0.75f,
                            bounciness = 0.05f,
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(1.9f, 0.85f, 4.2f), friction = 0.8f),
                        AudioSourceComponent(
                            audioAssetPath = "Assets/Audio/sfx_car_engine.wav",
                            volume = 0.62f,
                            pitch = 0.85f,
                            loop = true,
                            playOnAwake = true,
                            spatial3D = true,
                            minDistance = 3f,
                            maxDistance = 70f,
                            rolloffFactor = 0.85f,
                            bus = AudioBus.VEHICLE,
                        ),
                        ScriptComponent(scriptAssetPath = carScript, className = "CarRacingController3D"),
                    ),
                )
                for ((lightName, lx) in listOf("CarHeadlight_L" to -0.7f, "CarHeadlight_R" to 0.7f)) {
                    scene.createObject(
                        name = lightName,
                        position = Vec3(lx, 0.9f, 32f),
                        components = listOf(
                            LightComponent(
                                lightType = LightType.SPOT,
                                color = ColorRgba.fromHex("#FFF3D6"),
                                intensity = 3.2f,
                                range = 46f,
                                spotAngle = 52f,
                                innerSpotAngle = 24f,
                                direction = Vec3(0f, -0.16f, -1f),
                                castShadows = false,
                            ),
                        ),
                    )
                }

                // ---- Circuit furniture -----------------------------------------
                scene.createObject(
                    name = "StartGantry_1",
                    position = Vec3(0f, 0f, 28f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = "Assets/Models/start_gantry_3d.obj",
                            diffuseColor = ColorRgba.fromHex("#DDE4EE"),
                            metallic = 0.7f,
                            roughness = 0.3f,
                            emissiveColor = ColorRgba.fromHex("#35E7FF"),
                            emissiveIntensity = 0.6f,
                        ),
                    ),
                )
                scene.createObject(
                    name = "Checkpoint_Gate",
                    position = Vec3(0f, 2.6f, -8f),
                    components = listOf(
                        SpriteRendererComponent(
                            textureAssetPath = "Assets/Textures/Props/checkpoint_gate.png",
                            width = 16f,
                            height = 7f,
                            filterMode = TextureFilterMode.LINEAR,
                        ),
                    ),
                )
                scene.createObject(
                    name = "StuntRamp_1",
                    position = Vec3(0f, 0f, -44f),
                    components = listOf(
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                            modelAssetPath = "Assets/Models/ramp_jump_3d.obj",
                            diffuseColor = ColorRgba.fromHex("#E8B23C"),
                            metallic = 0.25f,
                            roughness = 0.45f,
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(6f, 1.3f, 7f), isTrigger = true),
                    ),
                )
                for ((padName, pz) in listOf("BoostPad_1" to -18f, "BoostPad_2" to -78f)) {
                    scene.createObject(
                        name = padName,
                        position = Vec3(0f, 0.04f, pz),
                        components = listOf(
                            TransformComponent(position = Vec3(0f, 0.04f, pz), scale = Vec3(6f, 0.08f, 8f)),
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.BOX,
                                diffuseTexturePath = "Assets/Textures/Materials3D/mat_neon_glow.png",
                                emissiveColor = ColorRgba.fromHex("#35E7FF"),
                                emissiveIntensity = 3.1f,
                                shadingMode = MaterialShadingMode.LIT_PBR,
                                castShadows = false,
                            ),
                            Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(6f, 0.08f, 8f), isTrigger = true),
                        ),
                    )
                }
                for (i in 0 until 6) {
                    val side = if (i % 2 == 0) -1f else 1f
                    val bz = -6f - i * 16f
                    scene.createObject(
                        name = "TrackBarrel_$i",
                        position = Vec3(side * 14.5f, 0.5f, bz),
                        components = listOf(
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                                modelAssetPath = "Assets/Models/road_barrel_3d.obj",
                                diffuseColor = ColorRgba.fromHex("#D8412F"),
                                roughness = 0.5f,
                            ),
                            Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(0.9f, 1.1f, 0.9f), isTrigger = true),
                        ),
                    )
                }
                // Neon city skyline flanking the circuit
                for (i in 0 until 10) {
                    val side = if (i % 2 == 0) -1f else 1f
                    val bz = 20f - i * 15f
                    val scaleY = 1.4f + (i % 4) * 0.55f
                    scene.createObject(
                        name = "CityTower_$i",
                        position = Vec3(side * (26f + (i % 3) * 9f), 0f, bz),
                        components = listOf(
                            TransformComponent(
                                position = Vec3(side * (26f + (i % 3) * 9f), 0f, bz),
                                scale = Vec3(6f, 18f * scaleY, 6f),
                            ),
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                                modelAssetPath = "Assets/Models/city_building_3d.obj",
                                diffuseColor = ColorRgba.fromHex(if (i % 3 == 0) "#2A3342" else "#39465C"),
                                metallic = 0.3f,
                                roughness = 0.6f,
                                emissiveColor = ColorRgba.fromHex(if (i % 2 == 0) "#35E7FF" else "#FF2EC4"),
                                emissiveIntensity = 0.35f,
                            ),
                        ),
                    )
                }
                // Roadside pines for depth
                for (i in 0 until 6) {
                    val side = if (i % 2 == 0) -1f else 1f
                    scene.createObject(
                        name = "RoadsidePine_$i",
                        position = Vec3(side * 21f, 0f, 12f - i * 22f),
                        components = listOf(
                            TransformComponent(position = Vec3(side * 21f, 0f, 12f - i * 22f), scale = Vec3(1.3f, 1.6f, 1.3f)),
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                                modelAssetPath = "Assets/Models/lowpoly_tree.obj",
                                diffuseColor = ColorRgba.fromHex("#3C6B45"),
                                roughness = 0.8f,
                            ),
                        ),
                    )
                }
            }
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
