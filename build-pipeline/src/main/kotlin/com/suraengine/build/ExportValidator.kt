package com.suraengine.build

import com.suraengine.core.assets.AssetDatabase
import com.suraengine.core.project.SuraProject
import com.suraengine.core.scripting.DiagnosticSeverity
import com.suraengine.core.scripting.ScriptSecurityValidator
import com.suraengine.core.serialization.SceneSerializer
import java.nio.charset.StandardCharsets
import java.nio.file.Files

object ExportValidator {
    private val packageRegex = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")

    fun validate(project: SuraProject, config: AndroidBuildConfig): BuildValidationReport {
        val issues = mutableListOf<BuildValidationIssue>()

        if (!packageRegex.matches(config.packageName.trim())) {
            issues.add(
                BuildValidationIssue(
                    ValidationSeverity.ERROR,
                    "INVALID_PACKAGE",
                    "Invalid Android package name '${config.packageName}'. Use lowercase dot-separated segments (e.g., com.studio.mygame).",
                ),
            )
        }
        if (config.applicationName.isBlank()) {
            issues.add(BuildValidationIssue(ValidationSeverity.ERROR, "EMPTY_APP_NAME", "Application name must not be empty."))
        }
        if (config.versionCode < 1) {
            issues.add(BuildValidationIssue(ValidationSeverity.ERROR, "INVALID_VERSION_CODE", "Version code must be >= 1."))
        }
        if (config.versionName.isBlank()) {
            issues.add(BuildValidationIssue(ValidationSeverity.ERROR, "EMPTY_VERSION_NAME", "Version name must not be empty."))
        }
        if (config.minSdk < 21) {
            issues.add(BuildValidationIssue(ValidationSeverity.ERROR, "MIN_SDK_LOW", "libGDX + AndroidX requires minSdk >= 21 (recommended 24)."))
        }
        if (config.minSdk > config.targetSdk) {
            issues.add(BuildValidationIssue(ValidationSeverity.ERROR, "SDK_RANGE", "minSdk (${config.minSdk}) cannot exceed targetSdk (${config.targetSdk})."))
        }
        if (config.targetSdk < 34) {
            issues.add(BuildValidationIssue(ValidationSeverity.WARNING, "TARGET_SDK_PLAY", "Google Play requires targetSdk >= 34 for new releases."))
        }
        if (config.outputFormat == AndroidOutputFormat.AAB && config.buildType == AndroidBuildType.DEBUG) {
            issues.add(BuildValidationIssue(ValidationSeverity.WARNING, "AAB_DEBUG", "AAB output is normally intended for Release builds uploaded to Play Console."))
        }
        if (config.backendMode == BuildBackendMode.REMOTE_BUILD_SERVICE && config.remoteServerUrl.isBlank()) {
            issues.add(
                BuildValidationIssue(
                    ValidationSeverity.ERROR,
                    "MISSING_REMOTE_URL",
                    "Remote Build Service URL is empty. Configure a remote builder URL in Build Settings or switch to Gradle Project Bundle export.",
                ),
            )
        }

        // Verify startup scene
        val startupSceneFile = project.resolve(project.config.startupScenePath)
        if (!Files.exists(startupSceneFile)) {
            issues.add(
                BuildValidationIssue(
                    ValidationSeverity.ERROR,
                    "MISSING_STARTUP_SCENE",
                    "Startup scene '${project.config.startupScenePath}' does not exist.",
                ),
            )
        } else {
            val db = AssetDatabase(project.rootDir).also { it.refresh() }
            runCatching {
                val scene = SceneSerializer.fromJson(String(Files.readAllBytes(startupSceneFile), StandardCharsets.UTF_8))
                val missing = db.findMissingAssets(scene)
                for (m in missing) {
                    issues.add(
                        BuildValidationIssue(
                            ValidationSeverity.WARNING,
                            "MISSING_ASSET",
                            "Scene '${m.sceneName}' object '${m.gameObjectName}' references missing asset '${m.missingPath}'.",
                        ),
                    )
                }
            }.onFailure { ex ->
                issues.add(
                    BuildValidationIssue(
                        ValidationSeverity.ERROR,
                        "CORRUPT_SCENE",
                        "Failed to parse startup scene: ${ex.message}",
                    ),
                )
            }
        }

        // Verify icon path if provided
        if (config.appIconRelativePath.isNotBlank()) {
            val iconFile = project.resolve(config.appIconRelativePath)
            if (!Files.exists(iconFile)) {
                issues.add(BuildValidationIssue(ValidationSeverity.WARNING, "MISSING_ICON", "Configured app icon '${config.appIconRelativePath}' not found; default icon will be used."))
            }
        }

        // Validate all scripts inside Scripts/
        val scriptsDir = project.resolve("Scripts")
        if (Files.exists(scriptsDir)) {
            Files.walk(scriptsDir).use { stream ->
                stream.filter { !Files.isDirectory(it) && it.toString().endsWith(".java") }.forEach { scriptFile ->
                    val code = String(Files.readAllBytes(scriptFile), StandardCharsets.UTF_8)
                    val diags = ScriptSecurityValidator.validate(code)
                    for (d in diags) {
                        if (d.severity == DiagnosticSeverity.SECURITY_BLOCK || d.severity == DiagnosticSeverity.ERROR) {
                            issues.add(
                                BuildValidationIssue(
                                    ValidationSeverity.ERROR,
                                    d.code,
                                    "${scriptFile.fileName}:${d.line}: ${d.message}",
                                ),
                            )
                        }
                    }
                }
            }
        }

        return BuildValidationReport(issues)
    }
}
