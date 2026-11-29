# SURA ENGINE

**SURA ENGINE** is a modular, **Android-first 2D/3D game development engine** built with **Kotlin** and **libGDX** (`1.13.1`). Designed for landscape use on Android phones and tablets, it combines a minimalist classic Unity-inspired dark charcoal native Android editor UI with a live libGDX OpenGL ES runtime, Box2D 2D physics, Ashley ECS runtime execution, extensible G3D 3D rendering, a sandboxed Java script editor, keyframe animation timeline, Storage Access Framework (SAF) asset management, optional user-configured AI assistance, and a verified Android APK/AAB build pipeline.

---

## Workspace Layout (Landscape Dark Charcoal Theme)

```text
+---------------------------------------------------------------------------------------------------+
| File  Edit  View  Project  Scene  Build  Tools  Help                           [Project / Scene]  |
+---------------------------------------------------------------------------------------------------+
| Save | Undo Redo | Select Move Rotate Scale | [> Play] [||] [#] | 2D / 3D | Android | AI | Config |
+----------------------+---------------------------------------------------+------------------------+
| [Hierarchy] [Assets] |                                                   | INSPECTOR              |
|  - Main Camera       |            libGDX 2D / 3D Scene Viewport          |  [x] Active  [+ Comp]  |
|  - Player            |         (Grid, Selection, Touch Gizmos,           |  Transform (Pos/Rot/Sc)|
|    - Weapon          |          Camera Preview, Box2D Debug,             |  Sprite / Mesh Renderer|
|  - Ground            |          Pinch Zoom, 2-Finger Pan/Orbit,          |  Rigidbody2D/Collider  |
|  - Collectible       |          Asset Drag-and-Drop, Live Play)          |  Camera / Light / Audio|
| [+ Add] [Dup] [Del]  |                                                   |  Animator / Script ... |
+----------------------+---------------------------------------------------+------------------------+
| [Console] [Project Files] [Animation Timeline] [Debug Info] [Build Logs]             [Clear] [L R]|
| [INFO][ENGINE] Project 'MyGame' ready.  |  FPS: 60 | Objects: 12 | DrawCalls: 6 | Box2D: 4 bodies |
+---------------------------------------------------------------------------------------------------+
```

Color palette: `#202329` background, `#292D34` primary panels, `#303640` secondary surfaces, `#414750` 1px borders, `#E0E5EC` primary text, `#AAB5C2` secondary text, `#4A7AB5` muted blue accent, `#52996C` subtle green success, `#C28F44` muted amber warning.

---

## Repository & Module Structure

```text
Sura-engine/
├── gradle/
│   ├── libs.versions.toml         # Version catalog (AGP 8.7.3, Kotlin 2.1.20, libGDX 1.13.1, Ashley 1.7.4)
│   └── wrapper/
│       └── gradle-wrapper.properties
├── core/                          # Pure Kotlin engine core (zero Android/libGDX dependency)
│   └── src/{main,test}/kotlin/com/suraengine/core/
│       ├── math/                  # Vec2, Vec3, Quat, Mat4, Ray3, Bounds3, ColorRgba
│       ├── engine/                # EngineMode, DimensionMode, DebugStats
│       ├── components/            # 14 sealed SuraComponent types + ComponentRegistry
│       ├── scene/                 # GameObject hierarchy, Scene, PrefabAsset
│       ├── serialization/         # Zero-dep JsonCodec, SceneSerializer, Prefab serializer
│       ├── physics/               # Physics2DBridge, HeadlessPhysics2DSimulator, Collision3DSystem
│       ├── animation/             # AnimationClip, tracks, keyframes, evaluator, JSON serializer
│       ├── assets/                # AssetDatabase, metadata scanner, missing asset detector
│       ├── audio/                 # AudioEngine contract + NullAudioEngine
│       ├── input/                 # InputSnapshot & InputBuffer (touch + gamepad + keyboard)
│       ├── scripting/             # ScriptSecurityValidator, bounded SuraScriptInterpreter, templates
│       ├── project/               # ProjectManager (9-folder structure, templates, recovery, ZIP backup)
│       ├── undo/                  # UndoRedoManager + atomic scene commands
│       └── settings/              # EngineSettings + serializer
├── editor/                        # Pure Kotlin editor state & controllers
│   └── src/{main,test}/kotlin/com/suraengine/editor/
│       ├── workspace/             # EditorWorkspace (editorScene vs runtimeScene isolation, 15 presets)
│       ├── viewport/              # ViewportHitTester (2D/3D picking + Move/Rotate/Scale gizmos)
│       ├── hierarchy/             # HierarchyViewModel (tree flattening, expand/collapse, search)
│       ├── codeeditor/            # CodeEditorEngine (lexer, indent, search/replace, autocomplete)
│       ├── timeline/              # TimelineController (playback, scrubbing, keyframe editing)
│       └── console/               # ConsoleLogger (filtered logs + Build Logs)
├── ai/                            # Optional AI assistant (no hardcoded keys, reviewable diffs)
│   └── src/{main,test}/kotlin/com/suraengine/ai/
│       ├── providers/             # OpenAiCompatibleProvider, AnthropicProvider, OfflineRuleBasedProvider
│       ├── generation/            # AiProposal, diff preview, security-gated ProposalApplicator
│       └── assistant/             # AiAssistantService
├── build-pipeline/                # Verified Android export & build orchestration
│   └── src/{main,test}/kotlin/com/suraengine/build/
│       ├── AndroidBuildConfig.kt  # Package, app name, version, orientation, SDKs, APK/AAB, signing
│       ├── ExportValidator.kt     # Package/SDK/scene/asset/script pre-build validator
│       ├── AndroidProjectGenerator.kt # Standalone libGDX Android Gradle project generator
│       └── BuildBackends.kt       # CompanionGradleExportBackend (ZIP) + RemoteBuildServiceBackend
├── runtime-gdx/                   # Real libGDX 2D/3D runtime, Box2D, Ashley ECS, Scene2D, Audio
│   └── src/main/kotlin/com/suraengine/runtime/gdx/
│       ├── SuraGdxApplication.kt  # ApplicationAdapter driving Edit viewport & live Play preview
│       ├── rendering/             # SceneRenderer2D, SceneRenderer3D (G3D), Scene2DHudOverlay
│       ├── physics/               # Box2DPhysicsWorld (World, fixtures, contacts, debug renderer)
│       ├── ecs/                   # AshleyEcsBridge (Script, Animation, Audio, 3D Collision systems)
│       ├── assets/                # GdxAssetCache (textures, atlases, OBJ/G3DJ/G3DB, FreeType)
│       ├── audio/                 # GdxAudioEngine (Sound & Music playback)
│       └── input/                 # GdxControllerBridge (gdx-controllers gamepad mapping)
├── android/                       # Native Android application (minSdk 26, targetSdk 35)
│   ├── build.gradle.kts           # libGDX Android backend + copyAndroidNatives for 4 ABIs
│   └── src/main/
│       ├── AndroidManifest.xml    # OpenGL ES 2.0, sensorLandscape EditorActivity
│       ├── res/                   # Dark charcoal theme, drawables, 9 layouts
│       └── kotlin/com/suraengine/android/
│           ├── EditorActivity.kt  # Complete touch-optimized landscape IDE
│           ├── GdxViewportFragment.kt # AndroidFragmentApplication + drag-and-drop receiver
│           ├── SuraApplication.kt # Workspace lifecycle & settings bootstrap
│           ├── platform/SecureCredentialStore.kt # Android Keystore AES-256-GCM secrets
│           ├── storage/SafAssetImporter.kt       # Storage Access Framework importer
│           └── ui/                # InspectorPanelBuilder, TimelineView, Adapters, 5 Editor Dialogs
├── docs/
│   ├── ARCHITECTURE.md            # System architecture, ECS bridge, scripting sandbox, touch & security
│   ├── BUILD_PIPELINE.md          # Evaluation of APK/AAB approaches & export build workflow
│   └── LIMITATIONS_AND_ROADMAP.md # Honest libGDX limitations, verification matrix, and roadmap
└── .github/workflows/
    └── android-ci.yml             # GitHub Actions CI: JVM tests + :android:assembleDebug
```

---

## Core Features Implemented

- **Project Management**: Structured 9-folder project layout (`Assets`, `Scenes`, `Scripts`, `Materials`, `Textures`, `Audio`, `Models`, `Prefabs`, `Settings`), versioned `project.suraproj.json`, 4 project templates (`Empty 2D`, `2D Platformer`, `2D Top-Down`, `Basic 3D`), recent projects, duplicate/delete, auto-recovery snapshots, and SAF ZIP backup/restore.
- **Visual 2D/3D Scene Editor**: Hierarchy tree with parent/child nesting, search, duplication, prefabs, undo/redo stack, 2D & 3D touch gizmos (Select/Move/Rotate/Scale), grid & snapping, drag-and-drop asset placement, and dynamic component Inspector.
- **2D Engine Systems**: Sprite rendering, sprite-sheet frame animation, multi-layer tilemaps, parallax backgrounds, Box2D rigidbodies/colliders/triggers/gravity/raycasts + debug overlay, additive 2D lighting pass, particle emitters, and fade scene transitions.
- **Extensible 3D Architecture**: libGDX G3D `ModelBatch`, perspective & orthographic cameras, primitive meshes + `.obj`/`.g3dj`/`.g3db` loading, directional/point/spot lighting, `AnimationController` playback, and 3D AABB collision & raycasting.
- **Sandboxed Script Editor**: Java `SuraBehaviour` authoring with syntax highlighting, line numbers, auto-indent, search/replace, context-aware autocomplete, live diagnostics, `ScriptSecurityValidator`, and a bounded-instruction interpreter (`SuraScriptInterpreter`).
- **Animation Timeline Editor**: Custom touch `TimelineView` with multi-property tracks (`position`, `rotation`, `scale`, `spriteFrame`), linear/step/ease interpolation, live play/scrub preview, and JSON persistence.
- **Optional AI Assistant**: Provider abstraction (`OpenAI-compatible`, `Anthropic`, `Offline Rule-Based`), Android Keystore AES-256-GCM credential storage (zero hardcoded keys), and mandatory user diff review + security validation before applying any script or scene object change.
- **Verified Android Build & Export Pipeline**: Pre-export validation (`ExportValidator`) + offline **Companion Gradle Export** (self-contained libGDX Android Gradle project ZIP with `build-local.sh` and `.github/workflows/build-android.yml`) + optional HTTPS **Remote Build Service**.

---

## Building & Running

### Requirements
- **JDK 17**
- **Android Studio Ladybug+** (or Android SDK with `compileSdk = 35`, Build-Tools, and Gradle `8.11.1`)
- Android device or emulator running **Android 8.0+ (API 26+)** with OpenGL ES 2.0+

### Commands
```bash
# Run JVM unit tests across pure-Kotlin modules
gradle :core:test :editor:test :ai:test :build-pipeline:test

# Compile libGDX runtime module
gradle :runtime-gdx:compileKotlin

# Build SURA ENGINE Editor Debug APK (automatically extracts libGDX native .so ABIs)
gradle :android:assembleDebug

# Install directly onto a connected Android device/emulator
gradle :android:installDebug
```

---

## Verification & Documentation

- See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the full architectural breakdown.
- See [`docs/BUILD_PIPELINE.md`](docs/BUILD_PIPELINE.md) for the Android APK/AAB build evaluation and export usage guide.
- See [`docs/LIMITATIONS_AND_ROADMAP.md`](docs/LIMITATIONS_AND_ROADMAP.md) for exact verification coverage, honest libGDX boundaries (`gdx-gltf` / `gdx-bullet` / scripting / on-device APK build limits), and roadmap.
