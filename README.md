<p align="center"><img src="docs/logo.png" alt="SURA STUDIO" width="168"></p>

# SURA STUDIO v6.0 “Apex Drift” — A Product-Grade Android 3D Game Engine

**SURA STUDIO v4.0** is a product-grade, Unity-class **Android-first 2D/3D game engine and editor** built with **Kotlin** and **libGDX** (`1.13.1`). It ships the full stack needed to build a real game on a phone: a **PBR 3D renderer** (metallic/roughness materials, directional shadows, 40-band sky gradients with sun disc, distance fog, directional/point/spot lights), a **3D rigidbody physics world** (box/sphere/capsule colliders, friction, restitution, grounded queries, raycasts, triggers), **3D spatial audio** with per-bus mixing (Master/SFX/Music/Ambient/Vehicle) and live engine-pitch control, a chase-camera scripting API, a compact **Unity-style viewport** (World/Local gizmo space, 6 shading modes, 7 camera presets, one-tap Maximize), a **Lighting workspace**, and a creative suite built into the editor: **3D Model Editor** (14 procedural templates + subdivide/extrude/twist/bend/noise/mirror sculpting, OBJ round-trip), **Texture Painter** (pencil/eraser/fill/eyedropper for 2D sprites and 3D PBR maps), and a **Sprite & Sprite Sheet Editor** (grid slicing + frame scrubber written straight onto `SpriteRendererComponent`). The engine now ships **one** flagship playable template — **Apex Drift 3D**, a Forza-class night-city racer — generated with 86 procedurally authored art, model and SFX assets, zero binary blobs in Git.

v6.0 makes **Apex Drift 3D the only template** and turns it into a complete racing game: a sim-grade vehicle model (torque curve, 6-speed automatic gearbox, tyre-limited longitudinal/lateral grip, aero drag and downforce, ABS brakes, handbrake oversteer, nitro), a 10-corner floodlit circuit with kerbs, barriers, pit lane, grandstands, floodlights and a 24-tower skyline, three rival cars, lap/checkpoint timing with best-lap banking, drift scoring, a credits/XP career save, keyboard + gamepad + touch driving controls, a speed-sensitive chase camera and a broadcast racing HUD (minimap, gear, RPM, nitro, standings). The v5.0 animation system (clip import, cross-fade state machines, retargeting, CPU skinning) remains available for imported rigs; the 2D/tower-defence/shooter starter templates and the Crimson Dune open-world experiment are gone.

---

## Workspace Layout (Landscape Studio Dark Slate Theme)

```text
+---------------------------------------------------------------------------------------------------+
| [S] SURA STUDIO | File Edit View Project Scene Build Tools Help       [SuraPlatformerPro / Sample] |
+---------------------------------------------------------------------------------------------------+
| Save ↶ ↷ | Sel ✥Move ⟳Rot ⤢Scale ▭Rect ▦Tile ⊞Snap | ▶Play ❚❚ ■ ↻ | 2D/3D | ✦Assets+ | Android AI |
+----------------------+---------------------------------------------------+------------------------+
| Hierarchy | [Split]  | [Scene] [Game]  World Shaded Cam▾ Maximize  Focus | Inspector | Lighting |
|  ◉ Main Camera       |                                                   | [x] Player [Tag][Lay]  |
|  ♟ Player            |         libGDX 2D / 3D Live Studio Viewport       | Transform [X][Y][Z]    |
|  ▤ Ground            |    (Pixel-Art Starter Scene, XYZ Axis Compass,    | Sprite Renderer        |
|  ★ Coin_1..3         |     Move/Rotate/Scale/Rect Gizmos, Live Readout,  |  [🖼 hero.png] [Color]  |
|----------------------|     Scene vs Game Camera, Box2D Physics, Play)    |  [NEAREST] [CLAMP]     |
| Assets [Lib+][Imp]   +---------------------------------------------------+  TileX/Y  Width/Height |
|  [🖼 hero.png]       | [Console] [Animator] [Profiler] [Build] [Files]   | Rigidbody2D/Collider2D |
|  [🖼 terrain.png]    | [INFO] Ready · 60 FPS Sparkline · Tex VRAM KB     | [  Add Component  +  ] |
+----------------------+---------------------------------------------------+------------------------+
| ● Ready · 14 Objects · Selected: Player                        SURA STUDIO v5.0.0 · GLES 3.0 · Build Android |
+---------------------------------------------------------------------------------------------------+
```

Color palette (v4.0 Unity-class greys): `#2B2B2B` window, `#333333` chrome, `#383838` panels, `#424242` cards, `#1B1B1B` 1px dividers, `#D6D6D6` primary text, `#9E9E9E` secondary text, `#2E7DF0` active studio blue, `#2C5D87` selected row, `#4CAF50` Play/Ready green, `#E5533D`/`#4CAF50`/`#4A90E2` X/Y/Z axis chips.

---

## What’s New in v4.1 — “Bring Your Own Models”

### 1. Native glTF 2.0 / GLB import (no third-party extension)
- `GlbReader` (pure Kotlin, `:core`) parses the binary GLB container **and** `.gltf` JSON end-to-end: scenes, node TRS/matrix transforms, meshes with every primitive attribute (POSITION, NORMAL, TANGENT, TEXCOORD_0/1, COLOR_0, JOINTS_0, WEIGHTS_0), indices, PBR metallic-roughness materials, samplers, embedded/external images, skins with inverse bind matrices, and animations with LINEAR / STEP / CUBICSPLINE samplers.
- Every deviation is reported as a **diagnostic with a stable code** (`GLB_PRIMITIVE_MODE`, `GLB_MORPH_TARGETS`, `GLB_SKIN_NO_IBM`, `GLB_CUBIC_INTERPOLATION`, `GLB_MR_TEXTURE`, `GLB_TRANSMISSION`, …) instead of silently dropping data — the import dialog groups them by severity and the console mirrors them.
- **Import dialog** (Project ▸ *Import GLB Model (glTF 2.0)…*) shows a live `MeshPreview3DView` of the first primitive, destination folder, texture/skeleton/animation toggles, mip generation and a uniform scale, then writes `Assets/Models/<name>.glb` + `<name>_textures/tex_<n>_<name>.<ext>` + `<name>.suraimport.json`.
- The source `.glb` is **never rewritten**: all overrides (material colours, metallic/roughness, alpha mode, double-sided, UV tiling, default clip) live in the manifest, so re-import never destroys edits.

### 2. Material editor & CPU skinning
- Long-press an imported model ▸ *Edit Model Materials…* opens a per-material editor (colour swatches, metallic/roughness/opacity/emissive/normal-strength sliders, alpha mode, double-sided, tiling, texture slot pickers) that writes straight to the manifest and hot-reloads the viewport.
- `GlbModelBuilder` rebuilds the model through libGDX `ModelBuilder`, applies manifest overrides, and wires `GlbAnimator` + `CpuSkinner` (inverse-bind matrices, quaternion slerp, 40k-vertex budget per skin) so keyframed deformations play in both EDIT and PLAY mode.

### 3. Quality tiers and device auto-tuning
- `GraphicsPreset` (LOW / MEDIUM / HIGH / ULTRA) drives MSAA, draw distance, shadow distance, max texture size, shadow-map resolution, render scale and LOD bias; Project ▸ *Graphics Preset* cycles it live.
- `DeviceProfiles` + `DeviceTuner` classify the phone by RAM / cores / GLES version and pick a tier on first launch (`autoPreset`), while any manual preset choice pins the setting. The profiler readout now also reports triangle counts.

### 4. Texture rendering fixes (v4.1.1)
- Imported glTF materials were being **overwritten every frame** by the component material path, which stripped the diffuse texture (the model rendered untextured). Imported `.glb`/`.gltf` instances now keep their own materials.
- Textures embedded in the GLB are decoded straight from the binary when no import manifest / extracted texture exists, so a dropped-in `.glb` is textured on first frame.
- Huge 4K source textures are decoded through `Pixmap` and downsampled to the GPU budget (`GraphicsSettings.maxTextureSize`) instead of failing to upload, and failures are reported instead of being swallowed.
- Default blue-grey albedo no longer darkens textured primitives (texture × white, Unity semantics), UV tiling from manifests is applied to imported materials, and glTF UVs are V-flipped into OpenGL space.
- Importing a GLB now also places the model at the world origin so you can see it immediately.

### 5. Correct glTF UV mapping (v4.1.3)
- The importer now uploads the **UV channel each material actually references** (`texCoord` → `TEXCOORD_0` / `TEXCOORD_1`) instead of always binding UV0 — the usual reason a hair atlas lands "scattered" or a face texture appears on the back of a head.
- Removed an incorrect V flip: libGDX uploads pixmap row 0 at `v = 0`, the same top-left origin glTF declares, so UVs are used as authored. Models exported with a bottom-left convention can be corrected with the **UV V-Flip** switch (import dialog or material editor), persisted in the manifest.
- `KHR_texture_transform` offset/scale is composed with the manifest tiling instead of being dropped, and degenerate (all-zero) UV channels no longer override a valid one.

### 6. Terrain & foliage authoring core (v4.1.2 groundwork)
- `com.suraengine.core.world.TerrainGrid` — square heightfield with bilinear sampling, normals, slope queries, two-layer splat painting, `RAISE` / `LOWER` / `SMOOTH` / `FLATTEN` brushes with smooth falloff, deterministic fractal noise generation and JSON round-trip.
- `com.suraengine.core.world.FoliageScatter` — seeded, reproducible scatter of prefab paths over a terrain with density, slope/height windows, exclusion volumes, scale/yaw/variant jitter and an instance cap; results serialize to JSON.

---

## 3D Animation System (v5.0)

SURA STUDIO v5.0 ships a **skeletal animation system with a real import pipeline**, not just an
inspector field. Everything below is engine code in this repository and runs in the editor viewport
and in PLAY mode.

### Clip model — `com.suraengine.core.animation3d`
- `AnimationClip3D` — pure-data clips: per-node TRS channels (`translation`, `rotation`, `scale`),
  morph-weight channels, timeline events, loop and root-motion flags, JSON round-trip
  (`Assets/Animations3D/<name>.suraanim3d.json`).
- **Interpolation** — `STEP`, `LINEAR` (shortest-path quaternion normalisation) and full glTF
  `CUBICSPLINE` Hermite tangents.
- `Pose3D` / `Pose3DBlender` — pose snapshots, quaternion-correct cross-fades, additive layers and
  bone masks (upper-body overlays).
- `AnimationStateMachine` — states, cross-faded transitions, float parameters, exit-time gating,
  clip events, plus a ready-made `locomotion(idle, walk, run)` builder. Serialised as
  `Assets/Animations3D/<name>.states.json` via `AnimationStateMachineStore`.
- `Skeleton3D` + `SkeletonPoseEvaluator` — parent-before-child bone hierarchy, rest pose, inverse
  bind matrices (from glTF, or derived from the rest pose), world matrices and a skinning palette.
- `CpuSkinner` — Joints_0/Weights_0 vertex deformation with rotation-correct normal transform.
- `RootMotion3D` — root-bone displacement extraction for locomotion without foot sliding.
- `AnimationRetargeter` — binds clips onto another rig by normalised bone names
  (`mixamorig:Hips`, `Armature|Spine`, `Bip01 L Thigh` all collapse to `hips`/`spine`/`bip01 l thigh`).

### Import system — models in, editable clips out
- `GlbImporter` now converts every glTF animation into a project clip asset, writes
  `Assets/Animations3D/animations.manifest.json`, and returns `animationClipPaths` plus a
  human-readable import report. Unsupported channel paths are counted and reported, never dropped
  silently (`ANIM_IMPORT_WARNING` / `ANIM_IMPORT_ERROR`).
- `AnimationLibrary3D` — project clip library: import from a model, write/read clips, unique names,
  manifest, tolerant loading (a broken clip is reported, the rest still load).
- **Editor** — new menu action **Assets ▸ Import Animations From Selected Model…** imports the
  selected GLB's clips, attaches an `AnimatorComponent` and fills its clip list.
- **Inspector** — a new **Skeletal Animator 3D** card edits clip assets, state machine path, speed,
  cross-fade seconds, play/loop, root-motion toggle and root bone.

### Playback
- `Animation3DPlayer` (runtime-gdx) writes sampled poses onto the libGDX `ModelInstance` nodes and
  calls `calculateTransforms()`, so skinning (CPU palette or GPU bone uniforms) deforms the mesh.
  It runs in **EDIT and PLAY** — the viewport previews the rig while you scrub/animate.
- Driven by `SkeletalAnimatorComponent` (a sibling of the 2D `AnimatorComponent`): clip selection with cross-fades, speed, loop, play-on-awake,
  measured locomotion speed → state machine `speed` parameter, optional root-motion write-back.
- Script API: `animator.play("Wave")`, `animator.pause()`, `animator.resume()`,
  `animator.setSpeed(1.4)`, `animator.setLoop(1)`, `animator.isPlaying()`, `animator.getClipName()`.

### Known animation limits (honest list)
- GPU skinning is still CPU-side (`CpuSkinner`) when a glTF skin is present; large rigs (>40k skinned
  vertices) are the known budget.
- Morph-weight channels are imported and stored but **not yet rendered**.
- Clip events are exposed to code (`consumeEvents`) but not auto-wired to audio.
- No 2-bone IK handles or bezier curve tangents in the timeline editor yet.

---

## Playable Templates

**File ▸ New Project** offers exactly one starter: **Apex Drift 3D — Pro Racing**. All previous
starters (Empty 2D, Platformer 2D, Top-Down 2D, Basic 3D, DeadZone 2D, Neon Runner 2D, Crystal Valley
3D) and the Crimson Dune open-world experiment were removed in v6.0 so the flagship project is the
single, fully supported path through the engine.

The animation systems those demos exercised are **not** removed: import a rigged GLB with
**Assets ▸ Import Animations From Selected Model…**, then add a **Skeletal Animator 3D** component to
any mesh from the Inspector.

---

## What’s New in v4.0 — “Unity Mobile”

### 1. OpenGL ES 3.0 renderer
- `AndroidApplicationConfiguration.useGL30 = true` — the runtime requests a **GLES 3.0 core context** and the manifest now declares `android:glEsVersion="0x00030000"` (`required="true"`). A safe GLES 2.0 fallback context is created automatically if device creation ever fails.
- `SceneRenderer3D` reports `glesLevel` (`GLES 3.0` / `GLES 2.0`) and exposes `renderedInstanceCount` / `culledInstanceCount`; the profiler shows culled objects every frame.
- **Frustum culling**: every instance is distance-tested against `drawDistance` and bounding-box tested against the active camera frustum before submission; the shadow pass skips casters beyond `shadowDistance`.
- GPU hygiene: `maxTextureSize` caps uploads, mip generation is per-asset, and textures are reused from a settings-aware cache keyed by `Filter|Wrap|Mips|MaxSize|Compression`.

### 2. Professional texture import system
- `TextureImportSettings` (core) — filter mode, wrap mode, mip maps, max size, compression (`AUTO`/`NONE`/`ETC2`/`ASTC`), sprite mode, pixels-per-unit, sRGB and readable flags, with `normalized()`, `cacheKey()` and `summary()`.
- `TextureImportSettingsStore` persists them to `Assets/ImportSettings.json` (atomic temp-file writes) so settings travel with the project.
- **Import dialog** (long-press any texture in the Asset browser → *Import Settings…*): tap-to-cycle rows for every option, Apply hot-reloads the viewport without restarting Play mode.
- `GdxAssetCache.getTextureWithSettings()` downsamples oversized art and applies filter/wrap/mips at upload time; a `PIXEL_ART` preset ships for crisp sprite work.

### 3. 3D animation: create & build
- `AnimationAuthoring` (core) — `createTransformClip`, `keyframeProperty`, `keyframeTransform`, `captureTransform` (keys all 9 transform channels in one tap), `sampleTransform` / `applySample` for scrub preview, `nearestKeyframeTime`, `timeFromFraction`, `summarize`, and deterministic `clipAssetPath()` → `Assets/Animations/<name>.suraanim.json`.
- **Animator panel** — `New` clip, `Key 3D` full-pose capture at the playhead, `+ Key` / `- Key` per channel, track picker, duration cycling (1/2/3/5/10 s), live readout showing clip name, playhead, length and total keyframes, plus `Save Clip` which writes the asset and attaches an `AnimatorComponent` to the selected object.
- Runtime playback stays on the Ashley ECS animator system, so authored clips play in Game mode and in exported builds.

### 4. Product identity: logo + splash
- `SplashActivity` with `Theme.SuraSplash`: graphite radial-gradient backdrop, the studio emblem (`docs/logo.png` → `drawable-nodpi/logo_sura.png`, transparent, 512 px, 147 KB) with tri-axis gizmo ticks, staged fade-and-rise reveal, then a cross-fade into the editor. Tapping skips instantly.
- Adaptive launcher icon (`mipmap-anydpi-v26/ic_launcher.xml` + `drawable/ic_launcher_foreground.xml`) uses the same emblem on the brand field, so the home screen, splash and editor all read as one product.
- Whole app rebranded to **SURA STUDIO v4.0** (versionCode 4; v4.1 bumps to 5 / 4.1.0), and `EngineSettings.ENGINE_NAME` / `ENGINE_VERSION` / `RUNTIME_BACKEND` now report the studio identity and GLES 3.0 backend.

### 5. Coat of paint
- Unity-class dark greys across every panel, tab, input and dialog (see the palette above), 1 px hairlines instead of rounded glow cards, and consistent studio chrome.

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

- **Project Management**: Structured 9-folder project layout (`Assets`, `Scenes`, `Scripts`, `Materials`, `Textures`, `Audio`, `Models`, `Prefabs`, `Settings`), versioned `project.suraproj.json`, **one flagship template — `Apex Drift 3D`** (every other starter template was removed), recent projects, duplicate/delete, auto-recovery snapshots, and SAF ZIP backup/restore.
- **Visual 2D/3D Scene Editor**: Hierarchy tree with parent/child nesting, search, duplication, prefabs, undo/redo stack, 2D & 3D touch gizmos (Select/Move/Rotate/Scale), grid & snapping, drag-and-drop asset placement, and dynamic component Inspector.
- **2D Engine Systems**: Sprite rendering, sprite-sheet frame animation, multi-layer tilemaps, parallax backgrounds, Box2D rigidbodies/colliders/triggers/gravity/raycasts + debug overlay, additive 2D lighting pass, particle emitters, and fade scene transitions.
- **3D Engine (v3.0)**: libGDX G3D `ModelBatch` with PBR-ish materials (metallic, roughness, specular, emissive, normal maps, opacity, UV tiling), `DirectionalShadowLight` shadow pass with GL3.0 capability detection, 40-band procedural sky (5 presets: Sunny Day / Golden Sunset / Night Starfield / Overcast Studio / Cyberpunk Neon) with sun disc, sun azimuth & elevation, distance fog, hemisphere ambient, 8 dynamic lights per scene, `.obj`/`.g3dj`/`.g3db` loading, `AnimationController` playback, and a pure-Kotlin **`PhysicsWorld3D`** (fixed 60 Hz substeps, box/sphere/capsule/MESH_BOUNDS colliders, friction & restitution impulses, triggers, grounded queries, raycasts).
- **3D Spatial Audio (v3.0)**: inverse-distance rolloff with stereo pan, per-bus gains from `AudioListenerComponent`, doppler-lite pitch control, seamless engine loop, and `audio.setPitch()` live RPM modulation from scripts.
- **Unity-6-Style Viewport Chrome (v3.0)**: World/Local gizmo-space toggle, 6 shading modes (Shaded / Unlit / Flat / Clay / Wireframe / Normals), 7 camera presets (Free / Front / Back / Left / Right / Top / Isometric), one-tap viewport Maximize/Restore, and a docked **Lighting** tab (sky presets, sun, ambient, shadows, fog, gravity, scene light list + quick-add).
- **Built-in Creative Suite (v3.0)**: 3D **Model Editor** (14 procedural mesh templates, subdivide/extrude/taper/twist/bend/noise/mirror/flip/box-UV ops, software 3D preview, `Save .OBJ` + `Apply to Object`), **Texture Painter** (Pencil / Eraser / Bucket Fill / Eyedropper, 12-swatch palette, brush sizes, flip, single-step undo, writes PNG and hot-reloads GL), and **Sprite Sheet Editor** (1–16 × 1–16 grid slicing, per-frame preview, frame scrubber, writes `spriteSheetCols/Rows/frameIndex`).
- **Apex Drift 3D (v6.0, the only template)**: `RaceRuntime` + `CarDynamics` (engine torque curve, 6-speed auto box with shift torque-cut, tyre-limited traction and lateral grip circle, drag/downforce, ABS, handbrake oversteer, nitro with regeneration, surface grip for asphalt/kerb/grass/sand), `RaceSession` lap/checkpoint timing, best-lap/credits/XP career save (`Assets/Save/race_progress.json`), `OpponentField` rivals with live standings, drift scoring, respawn/auto-recovery, three camera modes with speed FOV, engine-RPM-pitched spatial audio, and a full racing HUD. Controls: keyboard `WASD`/arrows, `Space` handbrake, `Shift` nitro, `R` respawn, `Enter` restart, `M` mode, `C` camera; gamepad left stick + A/B/X; on-screen steer pad, `GAS`, `BRK`, `DRIFT`, `N2O` and `RST` buttons on touch.
- **Sandboxed Script Editor**: Java `SuraBehaviour` authoring with syntax highlighting, line numbers, auto-indent, search/replace, context-aware autocomplete, live diagnostics, `ScriptSecurityValidator`, and a bounded-instruction interpreter (`SuraScriptInterpreter`).
- **Animation Timeline Editor**: Custom touch `TimelineView` with multi-property tracks (`position`, `rotation`, `scale`, `spriteFrame`), linear/step/ease interpolation, live play/scrub preview, and JSON persistence.
- **Optional AI Assistant**: Provider abstraction (`OpenAI-compatible`, `Anthropic`, `Offline Rule-Based`), Android Keystore AES-256-GCM credential storage (zero hardcoded keys), and mandatory user diff review + security validation before applying any script or scene object change.
- **Verified Android Build & Export Pipeline**: Pre-export validation (`ExportValidator`) + offline **Companion Gradle Export** (self-contained libGDX Android Gradle project ZIP with `build-local.sh` and `.github/workflows/build-android.yml`) + optional HTTPS **Remote Build Service**.

---

## Apex Drift 3D — the flagship racing game

**File ▸ New Project** creates the whole game; press **▶ Play** and drive. Everything below is authored scene data plus the shipped runtime — no external art packs.

| Systems | What ships today |
| --- | --- |
| **Vehicle** | `CarDynamics` rear-drive bicycle model (`CarSpec.GT3`: 1290 kg, 620 N·m, 8 600 rpm, 6-speed): torque curve, wheelspin-limited launch, ABS brakes, aero drag + downforce, lateral grip circle with understeer, handbrake oversteer, nitro bottle, reverse gear, surface grip (asphalt / kerb / grass / sand), 0–100 km/h ≈ 4 s, ≈ 300 km/h top speed |
| **Race** | `RaceSession`: 3-lap circuit / 2-lap sprint / 1-lap time attack, ordered checkpoints + start-finish line, lap splits, session best, wrong-way and off-track detection, respawn at last checkpoint, auto-recovery, drift score, credits + XP rewards |
| **Career** | `RaceProgressStore` writes `Assets/Save/race_progress.json` atomically (best lap, best race, credits, XP, level, laps) and reloads it on the next session |
| **Rivals** | Three pace cars (`Opponent_Vex/Nova/Rook`) follow the racing line with corner-aware speeds and lane offsets; the HUD shows live P1–P4 standings |
| **Controls** | Keyboard (`WASD`/arrows, `Space`, `Shift`, `R`, `Enter`, `M`, `C`), gamepad (left stick throttle/steer, A/B/X), and on-screen touch cluster (steer pad, GAS, BRK, DRIFT, N2O, RST) |
| **Camera** | Chase / far / hood modes, heading-trailing smoothing, velocity lean for drifts, speed-sensitive FOV (58°→80°), nitro FOV kick |
| **HUD** | Minimap with the racing line and player dot, lap + split + best timings, `P1/4` standings, gear, km/h, segmented RPM strip, nitro bottle, drift angle/score, credits and level bar, countdown and status banners |
| **Circuit** | 10-corner 683 m city loop: textured asphalt segments and corner aprons, red/white kerbs, metal barriers, start gantry, checkpoint arches, pit lane and pit building, grandstands, 6 floodlight pylons, 6 nitro pads, 2 stunt ramps, barrels, 24 skyline towers, 10 pines, 4 neon billboards, night sky + fog + shadows |
| **Audio** | Looping spatial engine note whose pitch tracks RPM through `AudioEngine.setLoopingPitch`, per-bus mixing, 3D rolloff |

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

# Build SURA STUDIO Editor Debug APK (automatically extracts libGDX native .so ABIs)
gradle :android:assembleDebug

# Install directly onto a connected Android device/emulator
gradle :android:installDebug
```

---

## Verification & Documentation

- See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the full architectural breakdown.
- See [`docs/BUILD_PIPELINE.md`](docs/BUILD_PIPELINE.md) for the Android APK/AAB build evaluation and export usage guide.
- See [`docs/LIMITATIONS_AND_ROADMAP.md`](docs/LIMITATIONS_AND_ROADMAP.md) for exact verification coverage, honest libGDX boundaries (`gdx-gltf` / `gdx-bullet` / scripting / on-device APK build limits), and roadmap.
