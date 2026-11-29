package com.suraengine.build

import com.suraengine.core.project.SuraProject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class BuildPipelineResult(
    val success: Boolean,
    val backendMode: BuildBackendMode,
    val artifactPath: Path? = null,
    val artifactDescription: String = "",
    val validationReport: BuildValidationReport,
    val logs: List<String>,
    val errorMessage: String? = null,
)

interface AndroidBuildBackend {
    val mode: BuildBackendMode
    fun limitationsSummary(): String
    fun execute(
        project: SuraProject,
        config: AndroidBuildConfig,
        outputDirectory: Path,
        onLog: (String) -> Unit,
    ): BuildPipelineResult
}

/**
 * Generates a verified standalone Gradle Android project and archives it as a portable ZIP bundle
 * ready for Android Studio, a Companion Desktop Builder, Termux Linux chroot, or GitHub Actions.
 */
class CompanionGradleExportBackend : AndroidBuildBackend {
    override val mode: BuildBackendMode = BuildBackendMode.COMPANION_GRADLE_BUNDLE

    override fun limitationsSummary(): String =
        "Produces a verified, ready-to-compile libGDX Android Gradle project ZIP (including GitHub Actions CI & build-local.sh) offline on Android. " +
            "Does not invoke AAPT2/D8/Gradle directly inside the Android app sandbox; run './build-local.sh', Android Studio, or push to GitHub Actions to produce the signed APK/AAB."

    override fun execute(
        project: SuraProject,
        config: AndroidBuildConfig,
        outputDirectory: Path,
        onLog: (String) -> Unit,
    ): BuildPipelineResult {
        val logs = mutableListOf<String>()
        fun emit(msg: String) {
            logs.add(msg)
            onLog(msg)
        }

        emit("Starting pre-export validation...")
        val report = ExportValidator.validate(project, config)
        report.issues.forEach { emit("[${it.severity}] ${it.code}: ${it.message}") }
        if (!report.isValid) {
            return BuildPipelineResult(
                success = false,
                backendMode = mode,
                validationReport = report,
                logs = logs,
                errorMessage = "Validation failed with ${report.errorCount} error(s).",
            )
        }

        val stagingDir = Files.createTempDirectory("sura-export-staging-")
        return try {
            val safeName = config.applicationName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifEmpty { "SuraGame" }
            val projectDir = stagingDir.resolve(safeName)
            AndroidProjectGenerator.generate(project, config, projectDir, ::emit)

            Files.createDirectories(outputDirectory)
            val zipName = "${safeName}_v${config.versionName}_android_gradle_project.zip"
            val zipPath = outputDirectory.resolve(zipName)
            zipDirectory(projectDir, zipPath)

            val sizeKb = Files.size(zipPath) / 1024
            emit("Exported verified Gradle project bundle: $zipPath (${sizeKb} KB)")
            emit("Next step: Unzip and run 'gradle ${config.gradleTaskName}' via Android Studio, Companion CLI, or GitHub Actions.")

            BuildPipelineResult(
                success = true,
                backendMode = mode,
                artifactPath = zipPath,
                artifactDescription = "Verified libGDX Android Gradle Project Bundle (.zip)",
                validationReport = report,
                logs = logs,
            )
        } catch (ex: Exception) {
            emit("[ERROR] Export failed: ${ex.message}")
            BuildPipelineResult(
                success = false,
                backendMode = mode,
                validationReport = report,
                logs = logs,
                errorMessage = ex.message ?: "Export failure",
            )
        } finally {
            runCatching {
                Files.walk(stagingDir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}

/**
 * Submits the verified Gradle project ZIP to a user-configured Remote SURA Build Service
 * (e.g., self-hosted Docker Gradle/Android SDK worker) over HTTPS to compile a real APK or AAB.
 */
class RemoteBuildServiceBackend : AndroidBuildBackend {
    override val mode: BuildBackendMode = BuildBackendMode.REMOTE_BUILD_SERVICE

    override fun limitationsSummary(): String =
        "Requires an internet connection and a user-configured Remote SURA Build Service endpoint running JDK 17 + Android SDK + Gradle. " +
            "Signing keystores stay on the remote build server or CI secrets, never embedded in the mobile editor."

    override fun execute(
        project: SuraProject,
        config: AndroidBuildConfig,
        outputDirectory: Path,
        onLog: (String) -> Unit,
    ): BuildPipelineResult {
        val logs = mutableListOf<String>()
        fun emit(msg: String) {
            logs.add(msg)
            onLog(msg)
        }

        val bundleResult = CompanionGradleExportBackend().execute(project, config, outputDirectory, ::emit)
        if (!bundleResult.success || bundleResult.artifactPath == null) {
            return bundleResult.copy(backendMode = mode)
        }

        val serverUrl = config.remoteServerUrl.trim().trimEnd('/')
        if (serverUrl.isBlank()) {
            return BuildPipelineResult(
                success = false,
                backendMode = mode,
                validationReport = bundleResult.validationReport,
                logs = logs,
                errorMessage = "Remote build server URL is empty.",
            )
        }

        val uploadUrl = "$serverUrl/api/v1/build?task=${config.gradleTaskName}&format=${config.outputFormat.extension}"
        emit("Uploading verified project bundle to remote builder: $uploadUrl")

        return try {
            val bundleBytes = Files.readAllBytes(bundleResult.artifactPath)
            val conn = (URI.create(uploadUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 300_000
                doOutput = true
                setRequestProperty("Content-Type", "application/zip")
                setRequestProperty("X-Sura-Package", config.packageName)
                setRequestProperty("X-Sura-Task", config.gradleTaskName)
                if (config.remoteAuthToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${config.remoteAuthToken}")
                }
            }
            conn.outputStream.use { it.write(bundleBytes) }
            val status = conn.responseCode
            if (status !in 200..299) {
                val errBody = conn.errorStream?.let {
                    BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use(BufferedReader::readText)
                }.orEmpty()
                conn.disconnect()
                emit("[ERROR] Remote build server returned HTTP $status: ${errBody.take(400)}")
                return BuildPipelineResult(
                    success = false,
                    backendMode = mode,
                    validationReport = bundleResult.validationReport,
                    logs = logs,
                    errorMessage = "Remote build failed with HTTP $status.",
                )
            }

            val safeName = config.applicationName.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifEmpty { "SuraGame" }
            val outArtifact = outputDirectory.resolve("${safeName}_${config.buildType.name.lowercase()}.${config.outputFormat.extension}")
            conn.inputStream.use { input ->
                Files.newOutputStream(outArtifact).use { output -> input.copyTo(output) }
            }
            conn.disconnect()
            emit("Downloaded compiled ${config.outputFormat.name} artifact: $outArtifact (${Files.size(outArtifact) / 1024} KB)")
            BuildPipelineResult(
                success = true,
                backendMode = mode,
                artifactPath = outArtifact,
                artifactDescription = "Compiled Android ${config.outputFormat.name} from Remote Build Service",
                validationReport = bundleResult.validationReport,
                logs = logs,
            )
        } catch (ex: Exception) {
            emit("[ERROR] Could not reach remote build service: ${ex.message}")
            BuildPipelineResult(
                success = false,
                backendMode = mode,
                validationReport = bundleResult.validationReport,
                logs = logs,
                errorMessage = "Remote build failed: ${ex.message}. Your verified Gradle ZIP bundle was preserved at ${bundleResult.artifactPath}.",
            )
        }
    }
}

class BuildPipelineManager {
    private val backends: Map<BuildBackendMode, AndroidBuildBackend> = mapOf(
        BuildBackendMode.COMPANION_GRADLE_BUNDLE to CompanionGradleExportBackend(),
        BuildBackendMode.REMOTE_BUILD_SERVICE to RemoteBuildServiceBackend(),
    )

    fun getBackend(mode: BuildBackendMode): AndroidBuildBackend = backends.getValue(mode)

    fun runBuild(
        project: SuraProject,
        config: AndroidBuildConfig,
        outputDirectory: Path,
        onLog: (String) -> Unit = {},
    ): BuildPipelineResult = getBackend(config.backendMode).execute(project, config, outputDirectory, onLog)
}

internal fun zipDirectory(sourceDir: Path, zipPath: Path) {
    ZipOutputStream(BufferedOutputStream(Files.newOutputStream(zipPath))).use { zos ->
        Files.walk(sourceDir).use { stream ->
            stream.filter { !Files.isDirectory(it) }.forEach { file ->
                val rel = sourceDir.relativize(file).toString().replace('\\', '/')
                zos.putNextEntry(ZipEntry(rel))
                Files.copy(file, zos)
                zos.closeEntry()
            }
        }
    }
}
