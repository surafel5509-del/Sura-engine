package com.suraengine.android

import android.app.Application
import android.util.Log
import com.suraengine.ai.assistant.AiAssistantService
import com.suraengine.android.platform.DeviceTuner
import com.suraengine.android.platform.SecureCredentialStore
import com.suraengine.build.BuildPipelineManager
import com.suraengine.core.engine.SuraServiceContainer
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.settings.EngineSettings
import com.suraengine.core.settings.EngineSettingsSerializer
import com.suraengine.editor.console.LogCategory
import com.suraengine.editor.workspace.EditorWorkspace
import java.io.File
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
        installCrashRecorder()

        val baseDir = resolveWritableBaseDir()
        workspaceRoot = baseDir.resolve("SuraProjects")
        exportsRoot = baseDir.resolve("SuraExports")
        settingsFile = baseDir.resolve("sura_settings.json")

        Files.createDirectories(workspaceRoot)
        Files.createDirectories(exportsRoot)

        settings = loadSettings()
        settings.storage.workspaceRootPath = workspaceRoot.toAbsolutePath().toString()

        // Device-class auto tuning: only runs while the user has not pinned a preset by hand.
        runCatching {
            val applied = DeviceTuner.applyAutoPresetIfEnabled(this, settings)
            if (applied != null) {
                Log.i(TAG, "Auto graphics preset: ${applied.name} (${DeviceTuner.profile(this).summary()})")
                saveSettings()
            }
        }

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

        runCatching {
            workspace.openOrCreateDefaultProject()
        }.onFailure { err ->
            Log.e(TAG, "Default project open failed, creating fresh fallback project", err)
            workspace.console.error(LogCategory.ENGINE, "Startup project load failed (${err.message}); creating fresh workspace.")
            runCatching {
                workspace.createNewProject("StarterPlatformer", ProjectTemplate.PLATFORMER_2D)
            }.onFailure { inner ->
                Log.e(TAG, "Fallback project creation failed", inner)
            }
        }
    }

    private fun resolveWritableBaseDir(): Path {
        val external = runCatching { getExternalFilesDir(null) }.getOrNull()
        if (external != null && canWriteTo(external)) {
            return external.toPath()
        }
        return filesDir.toPath()
    }

    private fun canWriteTo(dir: File): Boolean = runCatching {
        if (!dir.exists()) dir.mkdirs()
        val probe = File(dir, ".sura_write_probe")
        probe.writeText("ok")
        probe.delete()
        true
    }.getOrDefault(false)

    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                Log.e(TAG, "Uncaught exception on thread ${thread.name}", throwable)
                val out = File(filesDir, "last_crash.txt")
                out.writeText("Thread: ${thread.name}\n${Log.getStackTraceString(throwable)}")
            }
            previous?.uncaughtException(thread, throwable)
        }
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

    companion object {
        private const val TAG = "SuraEngine"
    }
}
