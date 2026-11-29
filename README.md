# SURA ENGINE v2.0 Studio

**SURA ENGINE v2.0** is a professional, Godot/Unity-inspired **Android-first 2D/3D game development engine** built with **Kotlin** and **libGDX** (`1.13.1`). Designed for landscape use on Android phones and tablets, it pairs a sleek dark-slate native Android Studio Editor UI with a live libGDX OpenGL ES runtime, precision 2D/3D Move/Rotate/Scale/Rect gizmos with grid & angle snapping, a built-in procedural 50+ Studio Asset Library (pixel-art characters, sprite sheets, terrain tilesets, props, scenic backgrounds, VFX, 3D materials, OBJ models, and synthesized WAV SFX), a pro texture pipeline (Nearest/Linear/Mipmap filtering, Repeat/Clamp/Mirror wrapping, UV tiling & visual thumbnail pickers), real-time 60-sample FPS Profiler graph, Box2D 2D physics, Ashley ECS runtime, sandboxed Java scripting, keyframe animation timeline, and verified Android APK/AAB export.

---

## Workspace Layout (Landscape Studio Dark Slate Theme)

```text
+---------------------------------------------------------------------------------------------------+
| [S] SURA ENGINE | File Edit View Project Scene Build Tools Help       [SuraPlatformerPro / Sample] |
+---------------------------------------------------------------------------------------------------+
| Save ↶ ↷ | Sel ✥Move ⟳Rot ⤢Scale ▭Rect ▦Tile ⊞Snap | ▶Play ❚❚ ■ ↻ | 2D/3D | ✦Assets+ | Android AI |
+----------------------+---------------------------------------------------+------------------------+
| Hierarchy | [Split]  | [Scene] [Game]                 [Focus] [ResetCam] | Inspector | Proj Sett  |
|  ◉ Main Camera       |                                                   | [x] Player [Tag][Lay]  |
|  ♟ Player            |         libGDX 2D / 3D Live Studio Viewport       | Transform [X][Y][Z]    |
|  ▤ Ground            |    (Pixel-Art Starter Scene, XYZ Axis Compass,    | Sprite Renderer        |
|  ★ Coin_1..3         |     Move/Rotate/Scale/Rect Gizmos, Live Readout,  |  [🖼 hero.png] [Color]  |
|----------------------|     Scene vs Game Camera, Box2D Physics, Play)    |  [NEAREST] [CLAMP]     |
| Assets [Lib+][Imp]   +---------------------------------------------------+  TileX/Y  Width/Height |
|  [🖼 hero.png]       | [Console] [Animator] [Profiler] [Build] [Files]   | Rigidbody2D/Collider2D |
|  [🖼 terrain.png]    | [INFO] Ready · 60 FPS Sparkline · Tex VRAM KB     | [  Add Component  +  ] |
+----------------------+---------------------------------------------------+------------------------+
| ● Ready · 14 Objects · Selected: Player                        SURA ENGINE v2.0.0 · Build Android |
+---------------------------------------------------------------------------------------------------+
```

Color palette: `#181C24` canvas, `#1E222B` chrome, `#232833` panels, `#2B313F` cards, `#363E4F` 1px borders, `#E6ECF5` primary text, `#99A6BA` secondary text, `#2D7BE5` active studio blue, `#3CCF65` Play/Ready green, `#EB4D4D`/`#42C966`/`#408CFF` X/Y/Z axis chips.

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
