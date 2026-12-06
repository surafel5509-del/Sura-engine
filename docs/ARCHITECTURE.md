# SURA STUDIO — Technical Architecture

## 1. Design Goals & Constraints

SURA STUDIO is a native **Android-first 2D/3D game development engine** written in **Kotlin** and powered by **libGDX** (`1.13.1`). It is designed to run on Android phones and tablets in **landscape orientation** (`sensorLandscape`), providing an offline-capable visual editor, live libGDX runtime preview, sandboxed Java scripting, animation timeline, asset management, optional user-configured AI assistance, and a verified Android Gradle/APK/AAB export pipeline.

Key engineering principles:
1. **Strict Separation of Concerns**: Pure engine data/math/serialization (`:core`), editor state/commands (`:editor`), AI proposals (`:ai`), and Android build export (`:build-pipeline`) have **zero dependency on Android SDK or libGDX**, enabling deterministic JVM compilation and unit testing.
2. **Editor State vs. Runtime State Isolation**: Entering Play Mode deep-clones `editorScene` into an isolated `runtimeScene` (`EditorWorkspace.play()`). Physics, script mutations, audio, and particles run exclusively on `runtimeScene`; stopping Play Mode discards `runtimeScene` and restores `editorScene` intact.
3. **Minimal Dependencies**: Zero-bloat custom JSON codec (`JsonCodec.kt`), custom dark charcoal Android Views/Drawables (no Material 3 bloat or heavy UI frameworks), Android Keystore AES-256-GCM directly via `javax.crypto`, and standard libGDX official modules only.
4. **Honest Technical Boundaries**: libGDX provides rendering, audio, input, Box2D, Scene2D, and G3D — **not** a visual editor or on-device APK compiler. SURA STUDIO implements the full editor layer and a verified build pipeline without faking unsupported features.

---

## 2. Six-Module Architecture

```
                         ┌───────────────────────┐
                         │       :android        │
                         │ Native Android Editor │
                         │  UI, SAF, Keystore,   │
                         │ AndroidFragmentApp    │
                         └───────┬───────────────┘
                                 │
        ┌────────────────────────┼────────────────────────┐
        │                        │                        │
        ▼                        ▼                        ▼
┌───────────────┐      ┌──────────────────┐      ┌──────────────────┐
│ :runtime-gdx  │      │       :ai        │      │ :build-pipeline  │
│ libGDX 2D/3D  │      │ Provider API,    │      │ Validator,       │
│ Box2D, Ashley │      │ Diff Proposals,  │      │ Gradle Export,   │
│ Scene2D, Audio│      │ Safe Applicator  │      │ Remote Builder   │
└───────┬───────┘      └────────┬─────────┘      └────────┬─────────┘
        │                       │                         │
        └───────────┐           │           ┌─────────────┘
                    ▼           ▼           │
                 ┌──────────────────┐       │
                 │     :editor      │       │
                 │ Workspace, Tools,│       │
                 │ CodeEditor,      │       │
                 │ Timeline, Console│       │
                 └────────┬─────────┘       │
                          │                 │
                          ▼                 ▼
                 ┌──────────────────────────────────┐
                 │              :core               │
                 │ Math, Scene Graph, 16 Components,│
                 │ JSON Serializer, ProjectManager, │
                 │ Scripting Sandbox/Interpreter,   │
                 │ Animation, Physics Contracts,    │
                 │ Undo/Redo, AssetDB, Settings     │
                 └──────────────────────────────────┘
```

### Module Responsibilities

| Module | JVM / Android | Dependencies | Responsibilities |
| :--- | :--- | :--- | :--- |
| `:core` | Pure Kotlin (JVM 17) | `kotlin-stdlib` only | Vector/Matrix/Ray/Color math, `Scene` & `GameObject` hierarchy, 16 sealed `SuraComponent` types + `ComponentRegistry`, custom `JsonCodec` & versioned `SceneSerializer` / `PrefabAsset`, `ProjectManager` (9-folder layout, templates, auto-recovery, ZIP backup/restore), `AssetDatabase`, `AnimationClip` evaluator, `HeadlessPhysics2DSimulator` + `Collision3DSystem` + `PhysicsWorld3D`, `ProceduralMesh3D` (14 templates, OBJ import/export), `BuiltInAssetPackGenerator` (86 procedural art/model/SFX assets), `ScriptSecurityValidator` + `SuraScriptInterpreter`, `UndoRedoManager`, `EngineSettings` (graphics presets, device-class recommendation), native **glTF 2.0 / GLB importer** (`GlbReader` / `GlbModel` / `GlbImporter` with diagnostics and `<model>.suraimport.json` overrides). |
| `:editor` | Pure Kotlin (JVM 17) | `:core` | `EditorWorkspace` (Play/Pause/Stop state isolation, 15 presets, undoable edits), `ViewportHitTester` (2D/3D picking & gizmo axes), `HierarchyViewModel`, `TimelineController`, `CodeEditorEngine` (lexer/tokenizer, line numbers, auto-indent, search/replace, autocomplete, diagnostics), `ConsoleLogger`. |
| `:ai` | Pure Kotlin (JVM 17) | `:core`, `:editor` | `AiProvider` abstraction (`OpenAiCompatibleProvider`, `AnthropicProvider`, `OfflineRuleBasedProvider`), zero hardcoded keys, `AiProposal` diff generator, `ProposalApplicator` requiring explicit user review and passing every generated script through `ScriptSecurityValidator`. |
| `:build-pipeline` | Pure Kotlin (JVM 17) | `:core` | `AndroidBuildConfig`, `ExportValidator`, `AndroidProjectGenerator`, `CompanionGradleExportBackend` (standalone libGDX Android Gradle project ZIP + GitHub Actions workflow + `build-local.sh`), `RemoteBuildServiceBackend` (HTTPS client for remote APK/AAB compilation). |
| `:runtime-gdx` | Kotlin + libGDX | `:core`, `:editor`, `gdx`, `gdx-box2d`, `gdx-freetype`, `gdx-controllers-core`, `ashley` | `SuraGdxApplication` (`ApplicationAdapter`), `SceneRenderer2D` (grid, parallax, tilemaps, sprites/atlases, particles, 2D lights, touch gizmos, camera bounds), `SceneRenderer3D` (G3D `ModelBatch`, PBR-like materials, `DirectionalShadowLight` shadow pass, 40-band sky, distance fog, 8 dynamic lights, 6 viewport shading modes, OBJ/G3DJ/G3DB import, `AnimationController`), `Box2DPhysicsWorld`, `AshleyEcsBridge`, `GdxAssetCache` (case-insensitive asset resolution + model hot-reload), `GdxAudioEngine` (3D spatial voices, bus mixing, live pitch), `GdxControllerBridge`, `Scene2DHudOverlay` (script-driven game HUD). |
| `:android` | Android Application (`minSdk 26`, `targetSdk 35`) | All modules + `gdx-backend-android`, `gdx-controllers-android`, native `.so` ABIs (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`), minimal AndroidX | `EditorActivity` (landscape dark charcoal Unity-style IDE), `GdxViewportFragment` (`AndroidFragmentApplication` + drag-and-drop), `InspectorPanelBuilder`, `LightingPanelBuilder`, `ModelEditorDialogFragment`, `TextureEditorDialogFragment` + `PixelCanvasView`, `SpriteSheetEditorDialogFragment`, `MeshPreview3DView`, `TimelineView`, `ScriptEditorDialogFragment`, `AiAssistantDialogFragment`, `ProjectHubDialogFragment`, `AndroidBuildDialogFragment`, `SettingsDialogFragment`, `SafAssetImporter`, `SecureCredentialStore`. |

---

## 3. Component & Scene Architecture

SURA STUDIO uses a hybrid **Scene Graph + Ashley ECS Runtime Bridge**:
- **Authoring / Serialization Layer (`:core`)**: Hierarchical `GameObject` tree with parent-child transforms (`worldTransform`), `PrefabAsset` instantiation, and 16 typed sealed `SuraComponent` definitions:
  1. `TransformComponent` (position, rotation, scale)
  2. `SpriteRendererComponent` (textures, sprite sheets/atlases, tint, flip, sorting layer/order)
  3. `MeshRendererComponent` (primitives + OBJ/G3DJ/G3DB models, PBR-like metallic/roughness metadata & Blinn-Phong G3D material rendering)
  4. `CameraComponent` (2D orthographic + 3D perspective/orthographic, FOV, zoom, near/far, clear color)
  5. `LightComponent` (Directional, Point, Spot, 2D Point/Ambient)
  6. `Rigidbody2DComponent` (Box2D Dynamic/Static/Kinematic body properties)
  7. `Collider2DComponent` (Box/Circle/Capsule/Polygon fixtures, trigger sensor, friction, restitution)
  8. `Rigidbody3DComponent` (v3.0 dynamic/static/kinematic 3D bodies: mass, drag, angular drag, gravity scale, freeze axes, friction, bounciness, linear/angular velocity)
  9. `Collider3DComponent` (Box/Sphere/Capsule/MeshBounds 3D collision & raycasting, trigger flag)
  10. `AudioSourceComponent` (Sound effects & streaming Music, loop, playOnAwake, pitch, volume, 2D pan, 3D spatial rolloff + `AudioBus` routing)
  11. `AudioListenerComponent` (v3.0 master/SFX/music/ambient/vehicle bus volumes + doppler scale)
  12. `AnimatorComponent` (keyframe clip playback, speed, loop)
  13. `ParticleEmitterComponent` (2D/3D particle rate, lifetime, speed, start/end colors)
  14. `ScriptComponent` (attaches a sandboxed Java `SuraBehaviour` script + inspector properties)
  15. `TileMapComponent` (multi-layer 2D tile grids with tileset atlas slicing & collision flag)
  16. `ParallaxComponent` (horizontal/vertical parallax background scrolling layers)
- **Runtime Execution Layer (`:runtime-gdx`)**: When Play Mode begins, `AshleyEcsBridge` populates an Ashley `Engine` with entities and systems (`ScriptSystem`, `AnimationSystem`, `AudioAwakeSystem`, `Collision3DSystem`), synchronized every fixed/variable step with `Box2DPhysicsWorld` and (v3.0) `PhysicsWorld3D` (`1/60s` fixed accumulator).

### 3.1 v3.0 3D Pipeline

| Stage | Implementation | Notes |
| :--- | :--- | :--- |
| Environment | `SceneRenderer3D.rebuildEnvironment` | Hemisphere ambient (`AmbientLight` + opposite `DirectionalLight`), up to 8 scene lights mapped from `LightComponent` (direction, color, intensity, range, spot angle), sun direction derived from `sunAzimuthDeg` / `sunElevationDeg`. |
| Shadows | `DirectionalShadowLight(1024,1024,70f,70f,1f,220f)` + `ModelBatch(DepthShaderProvider())` | Only enabled when `Gdx.graphics.isGL30Available()`; shadow camera follows the editor camera with 2-unit position snapping to reduce shimmer; failures fall back to unshadowed rendering. |
| Sky | `renderSky` | 40 horizontal bands interpolating zenith → horizon → ground haze with a blended sun disc; honours `SkyPreset` (Sunny Day, Golden Sunset, Night Starfield, Overcast Studio, Cyberpunk Neon). |
| Fog | `Material` fog attributes | Linear `fogStart` → `fogEnd` blend toward `fogColor`; disabled per scene. |
| Materials | `applyMaterial(component, worldPosition)` | Metallic/roughness/specular/emissive, emissive intensity, opacity (blended), UV tiling & offset, diffuse & normal maps, `MaterialShadingMode` (Lit PBR, Unlit, Wireframe…) and 6 viewport shading modes (Shaded/Unlit/Flat/Clay/Wireframe). |
| Physics | `PhysicsWorld3D` | Deterministic fixed 60 Hz substeps (max 4/frame), broadphase AABB + sphere/AABB narrowphase, friction & restitution impulses, trigger events, `isGrounded`, `raycast`. |
| Audio | `GdxAudioEngine` | Inverse-distance rolloff, stereo pan from listener right vector, per-bus gain staging, live pitch (`audio.setPitch`), seamless engine loop. |
| Camera | `syncCameras` + `applyScriptCamera3D` | Editor orbit camera, scene main camera, or script-driven chase camera (`scene.setCamera3D`) with exponential smoothing. |

### 3.2 v3.0 Creative Suite (pure `:android` Views)

| Editor | File | Behaviour |
| :--- | :--- | :--- |
| 3D Model Editor | `ui/ModelEditorDialogFragment.kt` | 14 procedural `ModelTemplate3D` meshes, destructive sculpt ops (`subdivide`, `extrudeTopFaces`, `taperY`, `twistY`, `bendZ`, `sculptNoise`, `mirrorX`, `flipNormals`, `generateBoxUVs`), uniform scaling, software `MeshPreview3DView` (painter's algorithm + orbit), writes `Assets/Models/<name>.obj` and applies `CUSTOM_MODEL`. |
| Texture Painter | `ui/TextureEditorDialogFragment.kt` + `ui/PixelCanvasView.kt` | Pencil/Eraser/Bucket-fill/Eyedropper on a nearest-neighbour zoomed canvas with checkerboard, pixel grid, brush sizes, flip, single-step undo; saves PNG and hot-reloads textures in the GL viewport. |
| Sprite Sheet Editor | `ui/SpriteSheetEditorDialogFragment.kt` | Grid slicing (1–16 × 1–16), per-frame crop preview, frame scrubber, writes `spriteSheetCols/Rows/frameIndex`. |
| Lighting Workspace | `ui/LightingPanelBuilder.kt` | Sky presets & swatches, sun azimuth/elevation, ambient, shadows, fog, 3D gravity, scene light list and quick-add of Directional/Point/Spot lights. |

---

## 4. Scripting Sandbox & Security

Running unverified code directly via `DexClassLoader` or `Runtime.exec` on Android is a severe security and stability risk. SURA STUDIO instead provides:
1. **`ScriptSecurityValidator` (Static Gate)**: Rejects blocked imports/packages (`java.io`, `java.net`, `java.lang.reflect`, `dalvik.*`, `android.*`), dangerous APIs (`Runtime`, `ProcessBuilder`, `System.exit`, `Class.forName`, `Thread`, `Unsafe`), and syntax errors before any script runs or any AI proposal is applied.
2. **`SuraScriptInterpreter` (Bounded Execution Sandbox)**: Compiles Java `SuraBehaviour` classes (`onStart`, `onUpdate(float dt)`, `onFixedUpdate(float dt)`, `onCollisionEnter(String otherId)`, `onTriggerEnter(String otherId)`) into an in-memory AST executed with a strict **per-call instruction budget** (default `25,000` instructions) to stop infinite loops from freezing the UI thread.
3. **Whitelisted Runtime API**: Scripts may only access `transform`, `physics`, `input`, `audio`, `scene`, `debug`, and `Math` — never the filesystem, network, or OS processes.

---

## 5. Android UI, Touch Ergonomics, Storage & Security

- **UI Aesthetic**: Minimalist dark charcoal palette inspired by classic Unity (`#202329` canvas, `#292D34` primary panels, `#303640` secondary surfaces, `#414750` 1px borders, `#E0E5EC` primary text, `#AAB5C2` secondary text, `#4A7AB5` muted blue accent). Zero gradients, zero neon, compact density.
- **Touch Ergonomics**:
  - Single-finger tap to pick 2D/3D objects or gizmo handles (Move/Rotate/Scale).
  - Double-tap to focus camera on the selected object.
  - Long-press on hierarchy rows or asset items for quick actions / drag-and-drop into the libGDX viewport.
  - Two-finger pinch/pan to zoom and pan/orbit the viewport camera.
  - Draggable horizontal and vertical panel splitters plus one-tap `L` / `R` / `B` panel collapse toggles for phones vs. tablets.
- **Storage**: App-private workspace projects using `java.nio.file` (`minSdk = 26`), plus Android **Storage Access Framework (`OpenDocument` / `CreateDocument`)** for user-selected asset imports and ZIP project backups/restores without broad storage permissions.
- **Credentials**: `SecureCredentialStore` encrypts user-supplied AI API keys and Remote Build tokens using an Android Keystore `AES/GCM/NoPadding` 256-bit key (`AndroidKeyStore`). No secrets are ever hardcoded or stored in project JSON files.

---

## 2b. v4.0 “Unity Mobile” Layer

v4.0 adds three vertical slices on top of the v3.0 modules, each with a clean owner:

| Slice | Owner | Notes |
| :--- | :--- | :--- |
| **GLES 3.0 render path** | `:runtime-gdx` (`SuraGdxApplication`, `SceneRenderer3D`, `GdxViewportFragment`) | `useGL30 = true`, `glEsVersion 0x00030000` manifest feature, `glesLevel` capability string, per-instance distance + frustum culling (`collectInstances` → `camera.frustum.boundsInFrustum`), `shadowDistance` caster gate, `renderedInstanceCount` / `culledInstanceCount` surfaced through `DebugStats.culledObjects`. |
| **Texture import pipeline** | `:core` (`assets/TextureImportSettings.kt`) + `:runtime-gdx` (`GdxAssetCache`) + `:android` (`TextureImportDialogFragment`) | Settings are project data (`Assets/ImportSettings.json`, atomic writes), resolved at load time through `GdxAssetCache.importSettingsProvider`, and applied by `getTextureWithSettings` (downsample → upload → filter/wrap/mips). Changing settings calls `SuraGdxApplication.reloadTextureImportSettings()` which drops the resolved store and invalidates cached textures. |
| **3D animation authoring** | `:core` (`animation/AnimationAuthoring.kt`) + `:editor` (`TimelineController`) + `:android` (Animator panel) | Clips remain the v3.0 `AnimationClip`/`AnimationTrack` model so the Ashley animator system keeps playing them. `AnimationAuthoring` adds the authoring verbs (create, key single channel, key full transform, sample for scrub, nearest-key snapping, deterministic asset paths). |

Threading rule kept intact: import settings are read on the GL thread only through a lazily built, root-scoped store; the editor dialog writes from the UI thread and then invalidates caches via `Gdx.app.postRunnable`.
