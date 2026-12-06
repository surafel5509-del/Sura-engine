package com.suraengine.build

import com.suraengine.core.project.ProjectConfig

enum class ScreenOrientationOption(val manifestValue: String) {
    LANDSCAPE("sensorLandscape"),
    PORTRAIT("sensorPortrait"),
    FULL_SENSOR("fullSensor"),
}

enum class AndroidBuildType(val gradleVariant: String) {
    DEBUG("Debug"),
    RELEASE("Release"),
}

enum class AndroidOutputFormat(val extension: String, val gradleTaskPrefix: String) {
    APK("apk", "assemble"),
    AAB("aab", "bundle"),
}

enum class BuildBackendMode(val displayName: String) {
    COMPANION_GRADLE_BUNDLE("Export Verified Gradle Project (.zip) for Companion / Android Studio / CI"),
    REMOTE_BUILD_SERVICE("Remote SURA Build Service (HTTPS APK/AAB Compiler)"),
}

data class AndroidBuildConfig(
    var packageName: String = "com.surauser.game",
    var applicationName: String = "Sura Game",
    var versionCode: Int = 1,
    var versionName: String = "1.0.0",
    var appIconRelativePath: String = "",
    var orientation: ScreenOrientationOption = ScreenOrientationOption.LANDSCAPE,
    var minSdk: Int = 24,
    var targetSdk: Int = 35,
    var compileSdk: Int = 35,
    var buildType: AndroidBuildType = AndroidBuildType.DEBUG,
    var outputFormat: AndroidOutputFormat = AndroidOutputFormat.APK,
    var backendMode: BuildBackendMode = BuildBackendMode.COMPANION_GRADLE_BUNDLE,
    var remoteServerUrl: String = "",
    var remoteAuthToken: String = "", // Loaded from SecureCredentialStore; never hardcoded.
    var includeGithubActionsWorkflow: Boolean = true,
) {
    val gradleTaskName: String
        get() = ":android:${outputFormat.gradleTaskPrefix}${buildType.gradleVariant}"

    companion object {
        fun fromProjectConfig(config: ProjectConfig): AndroidBuildConfig = AndroidBuildConfig(
            packageName = config.packageName,
            applicationName = config.name,
            versionCode = config.versionCode,
            versionName = config.versionName,
            orientation = when (config.orientation.lowercase()) {
                "portrait" -> ScreenOrientationOption.PORTRAIT
                "sensor" -> ScreenOrientationOption.FULL_SENSOR
                else -> ScreenOrientationOption.LANDSCAPE
            },
            minSdk = config.minSdk,
            targetSdk = config.targetSdk,
        )
    }
}

enum class ValidationSeverity { ERROR, WARNING }

data class BuildValidationIssue(
    val severity: ValidationSeverity,
    val code: String,
    val message: String,
)

data class BuildValidationReport(
    val issues: List<BuildValidationIssue>,
) {
    val isValid: Boolean get() = issues.none { it.severity == ValidationSeverity.ERROR }
    val errorCount: Int get() = issues.count { it.severity == ValidationSeverity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == ValidationSeverity.WARNING }
}
