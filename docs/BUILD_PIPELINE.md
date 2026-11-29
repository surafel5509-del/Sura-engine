# SURA STUDIO — Android APK/AAB Build & Export Pipeline

## 1. Engineering Evaluation of Android Build Options

libGDX is a game framework — it does **not** include an embedded Android APK/AAB compiler. Compiling an Android APK or AAB requires the full Android toolchain (`javac`/`kotlinc`, `aapt2`, `d8`/`r8`, `bundletool`, `zipalign`, `apksigner`, Android SDK platforms, and libGDX native `.so` packaging).

We evaluated three architectures before implementing `:build-pipeline`:

| Option | How It Works | Reliability & Constraints | Verdict |
| :--- | :--- | :--- | :--- |
| **1. Pure On-Device Build Environment** (bundling JDK + Gradle + Android SDK + `aapt2`/`d8` inside the Android APK) | Runs Java/Gradle/aapt2 natively inside the Android app sandbox. | Requires >600 MB–1.2 GB of platform binaries, breaks Android 10+ W^X (`execve` restrictions in app-writable directories on API 29+), exhausts mobile RAM during R8/Gradle daemons, and violates Google Play executable-download policies. | **Rejected** — unreliable and policy-incompatible on modern Android (API 29–35). |
| **2. Companion Build App / Standalone Gradle Project Export** (offline-capable export) | Validates project configuration and generates a complete, self-contained **libGDX Android Gradle project ZIP** containing `settings.gradle`, `build.gradle`, `android/build.gradle` (with `copyAndroidNatives`), `AndroidManifest.xml`, `AndroidLauncher.java`, `SuraExportedGame.java`, project assets, `build-local.sh`, and `.github/workflows/build-android.yml`. | **100% offline-capable, deterministic, zero fake builds.** Produces a standard Gradle project that compiles reproducibly via Android Studio, a desktop/Termux/CI companion builder, or GitHub Actions into signed APK or Play Store AAB. | **Selected as Primary Verified Offline Backend** (`CompanionGradleExportBackend`). |
| **3. Remote Build Service** (HTTPS cloud/LAN builder) | Uploads the validated standalone Gradle ZIP + build configuration over HTTPS with user-supplied Bearer token (stored via Android Keystore) to a remote Linux build worker (or self-hosted server / CI endpoint) that runs Gradle + Android SDK and returns the compiled `.apk` or `.aab` + live logs. | Best mobile one-tap UX when online and configured with a build server, while keeping the APK small and Play-policy compliant. Requires user-provided or self-hosted build endpoint. | **Selected as Optional Online Backend** (`RemoteBuildServiceBackend`). |

### Selected Architecture: Verified Hybrid Pipeline

SURA STUDIO implements **both verified backends** behind a clean `BuildBackend` interface (`build-pipeline/src/main/kotlin/com/suraengine/build/BuildBackends.kt`):
1. **Offline Verified Default — `CompanionGradleExportBackend`**: Always works offline directly on the Android device. Validates all settings and exports a ready-to-compile libGDX Android Gradle project ZIP.
2. **Optional Online — `RemoteBuildServiceBackend`**: Sends the validated Gradle ZIP to a user-configured HTTPS build server (`endpoint` + Android Keystore-encrypted token) and downloads the signed/debug `.apk` or `.aab`.

---

## 2. Pre-Export Validation (`ExportValidator`)

Before any build starts, `ExportValidator.validate(project, config)` enforces:
- Valid Android reverse-DNS `packageName` (`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$`).
- Non-empty `applicationName`, positive `versionCode`, non-empty `versionName`.
- `minSdk >= 21`, `targetSdk >= minSdk`, `compileSdk >= targetSdk`.
- Valid startup scene (`project.config.mainScenePath` exists on disk).
- Missing asset check across the startup scene via `AssetDatabase.findMissingAssets(scene)`.
- Script security check (`ScriptSecurityValidator`) across every `.java` script in `Scripts/`.
- Release keystore requirement check when `buildType == RELEASE` and building directly via Remote Build Server.

---

## 3. Exported Standalone Project Structure

Every exported ZIP produced by `AndroidProjectGenerator` contains:

```text
<ProjectName>-<versionName>-android-gradle.zip
├── settings.gradle
├── build.gradle                              # AGP 8.7.3 + libGDX 1.13.1
├── gradle.properties
├── build-local.sh                            # Companion CLI script: ./build-local.sh [apk|aab] [debug|release]
├── .github/workflows/build-android.yml       # Ready-to-run GitHub Actions APK/AAB workflow
├── core/
│   ├── build.gradle                          # gdx + gdx-box2d + ashley + gdx-controllers-core
│   └── src/main/java/
│       ├── com/suraengine/runtime/SuraExportedGame.java
│       └── scripts/*.java                    # Validated user game scripts
├── android/
│   ├── build.gradle                          # applicationId, minSdk/targetSdk, ABI copyAndroidNatives
│   ├── AndroidManifest.xml                   # GLES 2.0, orientation, launcher activity
│   ├── proguard-rules.pro
│   └── src/main/java/<package>/AndroidLauncher.java
└── assets/
    ├── project.suraproj.json
    ├── Scenes/*.surascene.json
    ├── Textures/...
    ├── Audio/...
    ├── Models/...
    └── ...
```

---

## 4. Building an APK or AAB from an Exported ZIP

### Option A — Local Companion PC / Android Studio
1. Unzip the exported bundle.
2. Open in Android Studio (or run `./build-local.sh apk debug` / `./build-local.sh aab release`).
3. Output artifacts appear under:
   - Debug APK: `android/build/outputs/apk/debug/`
   - Release AAB: `android/build/outputs/bundle/release/`

### Option B — Automated Cloud Build via GitHub Actions
1. Push the unzipped directory to a GitHub repository.
2. `.github/workflows/build-android.yml` automatically sets up JDK 17 + Gradle 8.11.1 + Android SDK, runs `assembleDebug` or `bundleRelease`, and publishes the APK/AAB as a downloadable build artifact.

### Option C — Self-Hosted Remote Build Service
Implement a simple HTTPS `POST /build` endpoint accepting `multipart/form-data` fields (`packageName`, `outputFormat`, `buildType`, `bundle` ZIP) and returning either:
- Raw binary `application/vnd.android.package-archive` / `application/octet-stream` APK/AAB, OR
- JSON metadata with `downloadUrl` / `logs`.

Configure the endpoint URL and Bearer token inside **Build -> Android Export -> Remote Build Service** (the token is encrypted via Android Keystore AES-256-GCM).
