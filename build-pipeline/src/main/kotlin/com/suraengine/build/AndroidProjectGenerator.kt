package com.suraengine.build

import com.suraengine.core.project.SuraProject
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Generates a complete, standalone, compilable libGDX Android Gradle project from a SURA project.
 * The generated project compiles to APK or AAB via standard Gradle + Android SDK on a remote
 * build server, GitHub Actions runner, or Companion Desktop/Android Studio environment.
 */
object AndroidProjectGenerator {

    fun generate(
        project: SuraProject,
        config: AndroidBuildConfig,
        outputDir: Path,
        onLog: (String) -> Unit = {},
    ): Path {
        if (Files.exists(outputDir)) {
            Files.walk(outputDir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
        Files.createDirectories(outputDir)

        onLog("Generating standalone libGDX Android project for '${config.applicationName}' (${config.packageName})...")

        val pkgPath = config.packageName.replace('.', '/')
        writeText(outputDir.resolve("settings.gradle"), generateSettingsGradle(config))
        writeText(outputDir.resolve("build.gradle"), generateRootBuildGradle())
        writeText(outputDir.resolve("gradle.properties"), generateGradleProperties())
        writeText(
            outputDir.resolve("gradle/wrapper/gradle-wrapper.properties"),
            """
            distributionBase=GRADLE_USER_HOME
            distributionPath=wrapper/dists
            distributionUrl=https\://services.gradle.org/distributions/gradle-8.11.1-bin.zip
            """.trimIndent() + "\n",
        )

        // Core runtime module
        writeText(outputDir.resolve("core/build.gradle"), generateCoreBuildGradle())
        writeText(
            outputDir.resolve("core/src/main/java/com/suraengine/runtime/SuraBehaviour.java"),
            generateSuraBehaviourJava(),
        )
        writeText(
            outputDir.resolve("core/src/main/java/com/suraengine/runtime/SuraExportedGame.java"),
            generateExportedGameJava(config),
        )

        // Copy user Java scripts into core/src/main/java/scripts/
        val scriptsSrc = project.resolve("Scripts")
        var copiedScripts = 0
        if (Files.exists(scriptsSrc)) {
            val scriptsDest = outputDir.resolve("core/src/main/java/scripts")
            Files.createDirectories(scriptsDest)
            Files.walk(scriptsSrc).use { stream ->
                stream.filter { !Files.isDirectory(it) && it.toString().endsWith(".java") }.forEach { f ->
                    Files.copy(f, scriptsDest.resolve(f.fileName), StandardCopyOption.REPLACE_EXISTING)
                    copiedScripts++
                }
            }
        }
        onLog("Bundled $copiedScripts Java gameplay script(s) into exported :core module.")

        // Android module
        writeText(outputDir.resolve("android/build.gradle"), generateAndroidBuildGradle(config))
        writeText(outputDir.resolve("android/AndroidManifest.xml"), generateAndroidManifest(config))
        writeText(outputDir.resolve("android/proguard-rules.pro"), generateProguardRules())
        writeText(
            outputDir.resolve("android/res/values/strings.xml"),
            """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <string name="app_name">${escapeXml(config.applicationName)}</string>
            </resources>
            """.trimIndent() + "\n",
        )
        writeText(
            outputDir.resolve("android/res/values/styles.xml"),
            """
            <?xml version="1.0" encoding="utf-8"?>
            <resources>
                <style name="GdxTheme" parent="android:Theme.NoTitleBar.Fullscreen">
                    <item name="android:windowBackground">@android:color/black</item>
                </style>
            </resources>
            """.trimIndent() + "\n",
        )
        writeText(
            outputDir.resolve("android/res/drawable/ic_launcher.xml"),
            """
            <?xml version="1.0" encoding="utf-8"?>
            <vector xmlns:android="http://schemas.android.com/apk/res/android"
                android:width="108dp"
                android:height="108dp"
                android:viewportWidth="108"
                android:viewportHeight="108">
                <path android:fillColor="#202329" android:pathData="M0,0h108v108h-108z"/>
                <path android:fillColor="#4A7AB5" android:pathData="M24,30h60v12h-60zM24,48h48v12h-48zM24,66h60v12h-60z"/>
            </vector>
            """.trimIndent() + "\n",
        )
        if (config.appIconRelativePath.isNotBlank()) {
            val iconSrc = project.resolve(config.appIconRelativePath)
            if (Files.exists(iconSrc)) {
                val iconDest = outputDir.resolve("android/res/drawable-xhdpi/ic_launcher.png")
                Files.createDirectories(iconDest.parent)
                Files.copy(iconSrc, iconDest, StandardCopyOption.REPLACE_EXISTING)
                onLog("Copied custom app icon from ${config.appIconRelativePath}.")
            }
        }
        writeText(
            outputDir.resolve("android/src/main/java/$pkgPath/AndroidLauncher.java"),
            generateAndroidLauncherJava(config),
        )

        // Copy project assets, scenes, textures, audio, models, prefabs, project metadata into assets/
        val assetsDest = outputDir.resolve("assets")
        Files.createDirectories(assetsDest)
        val foldersToCopy = listOf("Scenes", "Textures", "Audio", "Models", "Materials", "Prefabs", "Assets", "Settings")
        var copiedAssets = 0
        val projMeta = project.rootDir.resolve("project.suraproj.json")
        if (Files.exists(projMeta)) {
            Files.copy(projMeta, assetsDest.resolve("project.suraproj.json"), StandardCopyOption.REPLACE_EXISTING)
            copiedAssets++
        }
        for (folder in foldersToCopy) {
            val srcFolder = project.rootDir.resolve(folder)
            if (Files.exists(srcFolder)) {
                Files.walk(srcFolder).use { stream ->
                    stream.filter { !Files.isDirectory(it) }.forEach { f ->
                        val rel = project.rootDir.relativize(f)
                        val dest = assetsDest.resolve(rel)
                        Files.createDirectories(dest.parent)
                        Files.copy(f, dest, StandardCopyOption.REPLACE_EXISTING)
                        copiedAssets++
                    }
                }
            }
        }
        onLog("Packaged $copiedAssets project asset/scene file(s) into Android assets/.")

        // Build helper script + GitHub Actions CI workflow
        writeText(outputDir.resolve("build-local.sh"), generateBuildLocalScript(config))
        if (config.includeGithubActionsWorkflow) {
            writeText(outputDir.resolve(".github/workflows/build-android.yml"), generateGithubActionsWorkflow(config))
            onLog("Generated .github/workflows/build-android.yml for cloud APK/AAB compilation.")
        }

        return outputDir
    }

    private fun generateSettingsGradle(config: AndroidBuildConfig): String = """
        rootProject.name = '${config.applicationName.replace("'", "")}'
        include ':core', ':android'
    """.trimIndent() + "\n"

    private fun generateRootBuildGradle(): String = """
        buildscript {
            repositories {
                google()
                mavenCentral()
            }
            dependencies {
                classpath 'com.android.tools.build:gradle:8.7.3'
            }
        }

        allprojects {
            ext {
                gdxVersion = '1.13.1'
                ashleyVersion = '1.7.4'
                gdxControllersVersion = '2.2.4'
            }
            repositories {
                google()
                mavenCentral()
            }
        }
    """.trimIndent() + "\n"

    private fun generateGradleProperties(): String = """
        org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
        android.useAndroidX=true
        android.enableR8.fullMode=false
    """.trimIndent() + "\n"

    private fun generateCoreBuildGradle(): String = """
        plugins {
            id 'java-library'
        }

        java {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }

        dependencies {
            api "com.badlogicgames.gdx:gdx:${'$'}gdxVersion"
            api "com.badlogicgames.gdx:gdx-box2d:${'$'}gdxVersion"
            api "com.badlogicgames.gdx:gdx-freetype:${'$'}gdxVersion"
            api "com.badlogicgames.ashley:ashley:${'$'}ashleyVersion"
            api "com.badlogicgames.gdx-controllers:gdx-controllers-core:${'$'}gdxControllersVersion"
        }
    """.trimIndent() + "\n"

    private fun generateAndroidBuildGradle(config: AndroidBuildConfig): String = """
        plugins {
            id 'com.android.application'
        }

        android {
            namespace '${config.packageName}'
            compileSdk ${config.compileSdk}

            defaultConfig {
                applicationId '${config.packageName}'
                minSdk ${config.minSdk}
                targetSdk ${config.targetSdk}
                versionCode ${config.versionCode}
                versionName '${config.versionName}'
            }

            sourceSets {
                main {
                    manifest.srcFile 'AndroidManifest.xml'
                    java.srcDirs = ['src/main/java']
                    res.srcDirs = ['res']
                    assets.srcDirs = ['../assets']
                    jniLibs.srcDirs = ['libs']
                }
            }

            compileOptions {
                sourceCompatibility JavaVersion.VERSION_17
                targetCompatibility JavaVersion.VERSION_17
            }

            buildTypes {
                release {
                    minifyEnabled false
                    proguardFiles getDefaultProguardFile('proguard-android-optimize.txt'), 'proguard-rules.pro'
                }
            }
        }

        configurations { natives }

        dependencies {
            implementation project(':core')
            implementation "com.badlogicgames.gdx:gdx-backend-android:${'$'}gdxVersion"
            implementation "com.badlogicgames.gdx-controllers:gdx-controllers-android:${'$'}gdxControllersVersion"

            natives "com.badlogicgames.gdx:gdx-platform:${'$'}gdxVersion:natives-armeabi-v7a"
            natives "com.badlogicgames.gdx:gdx-platform:${'$'}gdxVersion:natives-arm64-v8a"
            natives "com.badlogicgames.gdx:gdx-platform:${'$'}gdxVersion:natives-x86"
            natives "com.badlogicgames.gdx:gdx-platform:${'$'}gdxVersion:natives-x86_64"

            natives "com.badlogicgames.gdx:gdx-box2d-platform:${'$'}gdxVersion:natives-armeabi-v7a"
            natives "com.badlogicgames.gdx:gdx-box2d-platform:${'$'}gdxVersion:natives-arm64-v8a"
            natives "com.badlogicgames.gdx:gdx-box2d-platform:${'$'}gdxVersion:natives-x86"
            natives "com.badlogicgames.gdx:gdx-box2d-platform:${'$'}gdxVersion:natives-x86_64"

            natives "com.badlogicgames.gdx:gdx-freetype-platform:${'$'}gdxVersion:natives-armeabi-v7a"
            natives "com.badlogicgames.gdx:gdx-freetype-platform:${'$'}gdxVersion:natives-arm64-v8a"
            natives "com.badlogicgames.gdx:gdx-freetype-platform:${'$'}gdxVersion:natives-x86"
            natives "com.badlogicgames.gdx:gdx-freetype-platform:${'$'}gdxVersion:natives-x86_64"
        }

        tasks.register('copyAndroidNatives') {
            doFirst {
                ['armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64'].each { abi ->
                    file("libs/${'$'}abi").mkdirs()
                }
                configurations.natives.copy().files.each { jar ->
                    def outputDir = null
                    if (jar.name.endsWith('natives-armeabi-v7a.jar')) outputDir = file('libs/armeabi-v7a')
                    if (jar.name.endsWith('natives-arm64-v8a.jar')) outputDir = file('libs/arm64-v8a')
                    if (jar.name.endsWith('natives-x86.jar')) outputDir = file('libs/x86')
                    if (jar.name.endsWith('natives-x86_64.jar')) outputDir = file('libs/x86_64')
                    if (outputDir != null) {
                        copy {
                            from zipTree(jar)
                            into outputDir
                            include '*.so'
                        }
                    }
                }
            }
        }

        tasks.matching { it.name.contains('merge') && it.name.contains('JniLibFolders') }.configureEach {
            it.dependsOn 'copyAndroidNatives'
        }
    """.trimIndent() + "\n"

    private fun generateAndroidManifest(config: AndroidBuildConfig): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <uses-feature android:glEsVersion="0x00020000" android:required="true" />
            <application
                android:allowBackup="true"
                android:icon="@drawable/ic_launcher"
                android:isGame="true"
                android:label="@string/app_name"
                android:theme="@style/GdxTheme">
                <activity
                    android:name="${config.packageName}.AndroidLauncher"
                    android:configChanges="keyboard|keyboardHidden|navigation|orientation|screenSize|screenLayout"
                    android:exported="true"
                    android:screenOrientation="${config.orientation.manifestValue}">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN" />
                        <category android:name="android.intent.category.LAUNCHER" />
                    </intent-filter>
                </activity>
            </application>
        </manifest>
    """.trimIndent() + "\n"

    private fun generateAndroidLauncherJava(config: AndroidBuildConfig): String = """
        package ${config.packageName};

        import android.os.Bundle;
        import com.badlogic.gdx.backends.android.AndroidApplication;
        import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
        import com.suraengine.runtime.SuraExportedGame;

        public class AndroidLauncher extends AndroidApplication {
            @Override
            protected void onCreate(Bundle savedInstanceState) {
                super.onCreate(savedInstanceState);
                AndroidApplicationConfiguration config = new AndroidApplicationConfiguration();
                config.useImmersiveMode = true;
                config.useAccelerometer = false;
                config.useCompass = false;
                initialize(new SuraExportedGame(), config);
            }
        }
    """.trimIndent() + "\n"

    private fun generateSuraBehaviourJava(): String = """
        package com.suraengine.runtime;

        import com.badlogic.gdx.Gdx;

        public abstract class SuraBehaviour {
            public TransformApi transform = new TransformApi();
            public RigidbodyApi rigidbody = new RigidbodyApi();
            public InputApi input = new InputApi();
            public AudioApi audio = new AudioApi();
            public SceneApi scene = new SceneApi();

            public void onStart() {}
            public void onUpdate(float dt) {}
            public void onCollision(String otherName) {}

            protected void log(String message) {
                Gdx.app.log("SuraScript", message);
            }

            public static class TransformApi {
                public float x, y, z, rotX, rotY, rotZ, scaleX = 1f, scaleY = 1f, scaleZ = 1f;
                public void translate(float dx, float dy, float dz) { x += dx; y += dy; z += dz; }
                public void setPosition(float nx, float ny, float nz) { x = nx; y = ny; z = nz; }
                public void rotate(float rx, float ry, float rz) { rotX += rx; rotY += ry; rotZ += rz; }
                public void setScale(float sx, float sy, float sz) { scaleX = sx; scaleY = sy; scaleZ = sz; }
                public float getX() { return x; }
                public float getY() { return y; }
                public float getZ() { return z; }
                public float getRotZ() { return rotZ; }
            }

            public static class RigidbodyApi {
                public float vx, vy;
                public void setVelocity(float nvx, float nvy) { vx = nvx; vy = nvy; }
                public void applyImpulse(float ix, float iy) { vx += ix; vy += iy; }
                public float getVelX() { return vx; }
                public float getVelY() { return vy; }
            }

            public static class InputApi {
                public float getAxisX() { return 0f; }
                public float getAxisY() { return 0f; }
                public boolean isJumpPressed() { return Gdx.input.isTouched(); }
                public boolean isActionPressed() { return false; }
                public boolean isPointerDown() { return Gdx.input.isTouched(); }
            }

            public static class AudioApi {
                public void play() {}
                public void playSound(String path, float vol, float pitch) {}
                public void playMusic(String path, float vol) {}
                public void stopAll() {}
            }

            public static class SceneApi {
                public String objectName = "GameObject";
                public void loadScene(String path) {}
                public boolean findExists(String name) { return false; }
                public String getObjectName() { return objectName; }
            }
        }
    """.trimIndent() + "\n"

    private fun generateExportedGameJava(config: AndroidBuildConfig): String = """
        package com.suraengine.runtime;

        import com.badlogic.gdx.ApplicationAdapter;
        import com.badlogic.gdx.Gdx;
        import com.badlogic.gdx.graphics.GL20;
        import com.badlogic.gdx.graphics.OrthographicCamera;
        import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
        import com.badlogic.gdx.utils.JsonReader;
        import com.badlogic.gdx.utils.JsonValue;

        public class SuraExportedGame extends ApplicationAdapter {
            private OrthographicCamera camera;
            private ShapeRenderer shapes;
            private JsonValue sceneJson;

            @Override
            public void create() {
                camera = new OrthographicCamera();
                camera.setToOrtho(false, 16f, 9f);
                camera.position.set(0f, 0f, 0f);
                camera.update();
                shapes = new ShapeRenderer();

                JsonReader reader = new JsonReader();
                if (Gdx.files.internal("project.suraproj.json").exists()) {
                    JsonValue proj = reader.parse(Gdx.files.internal("project.suraproj.json"));
                    String startup = proj.getString("startupScenePath", "Scenes/MainScene.surascene.json");
                    if (Gdx.files.internal(startup).exists()) {
                        sceneJson = reader.parse(Gdx.files.internal(startup));
                    }
                }
                Gdx.app.log("SuraExportedGame", "Booted exported project: ${config.applicationName}");
            }

            @Override
            public void render() {
                Gdx.gl.glClearColor(0.125f, 0.137f, 0.161f, 1f);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                camera.update();
                shapes.setProjectionMatrix(camera.combined);
                shapes.begin(ShapeRenderer.ShapeType.Filled);
                if (sceneJson != null && sceneJson.has("objects")) {
                    for (JsonValue obj : sceneJson.get("objects")) {
                        if (!obj.getBoolean("active", true)) continue;
                        float x = 0f, y = 0f, sx = 1f, sy = 1f;
                        boolean hasSprite = false;
                        float r = 0.29f, g = 0.48f, b = 0.71f, w = 1f, h = 1f;
                        for (JsonValue comp : obj.get("components")) {
                            String type = comp.getString("type", "");
                            if ("Transform".equals(type)) {
                                JsonValue pos = comp.get("position");
                                JsonValue scl = comp.get("scale");
                                if (pos != null) { x = pos.getFloat("x", 0f); y = pos.getFloat("y", 0f); }
                                if (scl != null) { sx = scl.getFloat("x", 1f); sy = scl.getFloat("y", 1f); }
                            } else if ("SpriteRenderer".equals(type)) {
                                hasSprite = true;
                                w = comp.getFloat("width", 1f);
                                h = comp.getFloat("height", 1f);
                                JsonValue col = comp.get("color");
                                if (col != null) {
                                    r = col.getFloat("r", r);
                                    g = col.getFloat("g", g);
                                    b = col.getFloat("b", b);
                                }
                            }
                        }
                        if (hasSprite) {
                            shapes.setColor(r, g, b, 1f);
                            shapes.rect(x - (w * sx) * 0.5f, y - (h * sy) * 0.5f, w * sx, h * sy);
                        }
                    }
                }
                shapes.end();
            }

            @Override
            public void dispose() {
                if (shapes != null) shapes.dispose();
            }
        }
    """.trimIndent() + "\n"

    private fun generateProguardRules(): String = """
        -keep class com.badlogic.gdx.controllers.android.** { *; }
        -keep class scripts.** { *; }
        -dontwarn com.badlogic.gdx.**
    """.trimIndent() + "\n"

    private fun generateBuildLocalScript(config: AndroidBuildConfig): String = """
        #!/usr/bin/env bash
        set -euo pipefail
        echo "Building ${config.applicationName} (${config.gradleTaskName})..."
        gradle ${config.gradleTaskName}
        echo "Build complete. Inspect android/build/outputs/ for APK/AAB artifacts."
    """.trimIndent() + "\n"

    private fun generateGithubActionsWorkflow(config: AndroidBuildConfig): String = """
        name: Build SURA Android Export

        on:
          workflow_dispatch:
          push:
            branches: [ main ]

        jobs:
          build-android:
            runs-on: ubuntu-latest
            steps:
              - uses: actions/checkout@v4
              - uses: actions/setup-java@v4
                with:
                  distribution: temurin
                  java-version: '17'
              - uses: gradle/actions/setup-gradle@v4
                with:
                  gradle-version: 8.11.1
              - name: Build ${config.outputFormat.name} (${config.buildType.name})
                run: gradle ${config.gradleTaskName}
              - name: Upload Artifact
                uses: actions/upload-artifact@v4
                with:
                  name: ${config.packageName}-${config.outputFormat.extension}
                  path: android/build/outputs/**/*.${config.outputFormat.extension}
    """.trimIndent() + "\n"

    private fun writeText(path: Path, text: String) {
        Files.createDirectories(path.parent)
        Files.write(path, (text).toByteArray(StandardCharsets.UTF_8))
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
