package com.suraengine.build

import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipFile

class SuraBuildPipelineTest {

    @Test
    fun testValidationAndGradleBundleGeneration() {
        val tmpRoot = Files.createTempDirectory("sura-build-test-")
        val outDir = tmpRoot.resolve("exports")
        try {
            val pm = ProjectManager(tmpRoot.resolve("workspace"))
            val (project, _) = pm.createProject("SpaceRunner", ProjectTemplate.CAR_RACING_3D, "com.sura.spacerunner")

            // Invalid package name rejected cleanly
            val badCfg = AndroidBuildConfig(packageName = "InvalidPkg", applicationName = "SpaceRunner")
            val badReport = ExportValidator.validate(project, badCfg)
            assertFalse(badReport.isValid)
            assertTrue(badReport.issues.any { it.code == "INVALID_PACKAGE" })

            // Valid build config generates verified standalone libGDX Android Gradle project ZIP
            val cfg = AndroidBuildConfig.fromProjectConfig(project.config).apply {
                outputFormat = AndroidOutputFormat.APK
                buildType = AndroidBuildType.DEBUG
                backendMode = BuildBackendMode.COMPANION_GRADLE_BUNDLE
            }
            val pipeline = BuildPipelineManager()
            val result = pipeline.runBuild(project, cfg, outDir)
            assertTrue("Build export failed: ${result.errorMessage}", result.success)
            assertNotNull(result.artifactPath)
            assertTrue(Files.exists(result.artifactPath!!))

            // Verify critical Android Gradle & libGDX files exist inside the generated ZIP
            val entryNames = ZipFile(result.artifactPath!!.toFile()).use { zf ->
                zf.entries().asSequence().map { it.name }.toSet()
            }
            assertTrue(entryNames.contains("settings.gradle"))
            assertTrue(entryNames.contains("build.gradle"))
            assertTrue(entryNames.contains("android/build.gradle"))
            assertTrue(entryNames.contains("android/AndroidManifest.xml"))
            assertTrue(entryNames.contains("android/src/main/java/com/sura/spacerunner/AndroidLauncher.java"))
            assertTrue(entryNames.contains("core/src/main/java/com/suraengine/runtime/SuraExportedGame.java"))
            assertTrue(entryNames.contains("core/src/main/java/scripts/PlatformerController.java"))
            assertTrue(entryNames.contains("assets/project.suraproj.json"))
            assertTrue(entryNames.contains("assets/Scenes/MainScene.surascene.json"))
            assertTrue(entryNames.contains(".github/workflows/build-android.yml"))
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
