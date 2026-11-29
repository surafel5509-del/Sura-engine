package com.suraengine.android

import android.app.Application
import com.suraengine.ai.assistant.AiAssistantService
import com.suraengine.android.platform.SecureCredentialStore
import com.suraengine.build.BuildPipelineManager
import com.suraengine.core.engine.SuraServiceContainer
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.EngineSettingsSerializer
import com.suraengine.editor.workspace.EditorWorkspace
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class SuraApplication : Application() {
    val services = SuraServiceContainer()

    lateinit var workspaceRoot: Path
        private set
    lateinit var exportsRoot: Path
        private set
    lateinit var settingsFile: Path
        private set
    lateinit var settings: EngineSettings
        private set
    lateinit var projectManager: ProjectManager
        private set
    lateinit var workspace: EditorWorkspace
        private set
    lateinit var aiService: AiAssistantService
        private set
    lateinit var buildPipeline: BuildPipelineManager
        private set
    lateinit var credentialStore: SecureCredentialStore
        private set

    override fun onCreate() {
        super.onCreate()
        val baseDir = (getExternalFilesDir(null) ?: filesDir).toPath()
        workspaceRoot = baseDir.resolve("SuraProjects")
        exportsRoot = baseDir.resolve("SuraExports")
        settingsFile = baseDir.resolve("sura_settings.json")

        Files.createDirectories(workspaceRoot)
        Files.createDirectories(exportsRoot)

        settings = loadSettings()
        settings.storage.workspaceRootPath = workspaceRoot.toAbsolutePath().toString()

        projectManager = ProjectManager(workspaceRoot)
        workspace = EditorWorkspace(projectManager = projectManager, settings = settings)
        aiService = AiAssistantService()
        buildPipeline = BuildPipelineManager()
        credentialStore = SecureCredentialStore(this)

        services.register(projectManager)
        services.register(workspace)
        services.register(aiService)
        services.register(buildPipeline)
        services.register(credentialStore)

        workspace.openOrCreateDefaultProject()
    }

    private fun loadSettings(): EngineSettings {
        if (!Files.exists(settingsFile)) return EngineSettings()
        return runCatching {
            EngineSettingsSerializer.fromJson(String(Files.readAllBytes(settingsFile), StandardCharsets.UTF_8))
        }.getOrDefault(EngineSettings())
    }

    fun saveSettings() {
        runCatching {
            Files.write(settingsFile, (EngineSettingsSerializer.toJson(settings)).toByteArray(StandardCharsets.UTF_8))
        }
    }
}
