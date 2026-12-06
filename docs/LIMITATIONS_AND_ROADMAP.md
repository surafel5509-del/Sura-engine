# SURA STUDIO — Honest Limitations & Roadmap

SURA STUDIO is engineered to avoid fake abstractions or exaggerated claims. This document clearly identifies what is implemented and verified today, where libGDX's core architecture has natural boundaries, and what is planned next.

---

## 1. libGDX Framework Boundaries (Not Hidden)

| Area | What SURA STUDIO Implements Today | libGDX Boundary / Honest Limitation |
| :--- | :--- | :--- |
| **Visual Editor** | Complete native Android Kotlin IDE (`EditorActivity`, Hierarchy, Asset Browser, Inspector, Script Editor, Timeline, Console, Touch Gizmos, Undo/Redo) wrapping `AndroidFragmentApplication`. | libGDX itself provides **no visual editor**; SURA STUDIO provides this layer natively in `:editor` and `:android`. |
| **3D Rendering (G3D)** | Perspective & orthographic cameras, 8 primitive meshes + OBJ / G3DJ / G3DB loading via `GdxAssetCache`, `ModelBatch` with PBR-*like* material attributes (diffuse/normal maps, metallic, roughness, specular, emissive, opacity, UV tiling & offset), `DirectionalShadowLight` shadow pass (GL3.0 detected at runtime, 70×70 coverage), 40-band procedural sky + sun disc (5 presets), linear distance fog, directional/point/spot lights, `AnimationController` playback, 6 viewport shading modes, 3D selection & gizmos. | libGDX `gdx` G3D remains **forward Blinn-Phong** with a single directional shadow cascade — **not** true PBR/IBL, screen-space or cascaded shadow maps, deferred lighting, SSAO, and no PBR/IBL. v4.1 adds a **native glTF 2.0 / GLB importer** (`GlbReader`) so no third-party extension is needed for static or skinned glTF content; unsupported glTF extensions (Draco compression, KTX2 textures, meshopt, transmission/volume) are reported as import diagnostics instead of being silently dropped. FBX models must still be converted via `fbx-conv` or Blender → glTF. Shadows silently fall back to unshadowed rendering on GLES 2.0-only devices. |
| **3D Physics** | v3.0 ships a real rigidbody world: `PhysicsWorld3D` with fixed 60 Hz substeps, gravity + gravity scale, per-body mass/drag/angular drag, axis freeze, Box/Sphere/Capsule/MeshBounds colliders, AABB broadphase + sphere/AABB narrowphase, friction & restitution impulses, trigger events, `isGrounded`, `raycast`, applied impulses/forces, plus `Rigidbody3DComponent` / `Collider3DComponent` authoring and inspector support. | It is a purpose-built arcade-grade solver, not a full dynamics engine: no convex hull/concave triangle-mesh colliders, ragdolls, joints/constraints, continuous collision detection for very fast bodies, or rotation-accurate contact manifolds. Those require libGDX's native **`gdx-bullet`** extension (omitted to keep APK size and native complexity minimal). |
| **2D Lighting & Particles** | Real sprite batching, tilemaps, parallax layers, Box2D 2D physics + fixtures + debug wireframe renderer, additive 2D light pass (ambient mask, layered glow rings, core bloom), and 2D particle emitter system. | True dynamic 2D raycasted hard shadows require integrating `box2dlights` or a custom shadow-map FBO shader pass. |
| **Scripting** | Sandboxed Java `SuraBehaviour` syntax validation, security static filter (`ScriptSecurityValidator`), and bounded AST interpreter (`SuraScriptInterpreter`) supporting fields, conditionals, loops, arithmetic, `Math`, and the whitelisted engine API (`transform`, `physics`, `input`, `audio`, `scene`, `debug`). | The in-editor interpreter executes a safe Java gameplay subset — not full `javac` bytecode compilation (generics, lambdas, reflection, or arbitrary Java standard libraries are intentionally blocked for security and Android runtime safety). Exported Android Gradle projects include the script files so full Java/Kotlin code can be compiled natively during Gradle builds. |
| **Android APK/AAB Build** | Real pre-export validation (`ExportValidator`), offline standalone libGDX Android Gradle project ZIP export (`CompanionGradleExportBackend` with `build-local.sh` and GitHub Actions workflow), and HTTPS `RemoteBuildServiceBackend`. | On-device standalone APK compilation without an external builder or remote service is **not** performed inside the mobile app due to Android 10+ W^X security restrictions and >600 MB toolchain overhead. See [`docs/BUILD_PIPELINE.md`](BUILD_PIPELINE.md). |

---

## 2. Verification Scope in This Environment

Transparency about what was directly compiled and executed during development versus what requires an online Android SDK environment:

- **Verified green end-to-end on GitHub Actions** — run [`46480377986`](https://github.com/surafel5509-del/Sura-engine/actions/runs/46480377986) at commit `d8cf895` (v4.1)
  (JVM unit tests → Robolectric SDK 26/28/34 → Android Lint → `:runtime-gdx:compileKotlin` → `:android:assembleDebug` → API 33 KVM emulator launch).
- **Directly Compiled & Executed (GitHub Actions `android-ci.yml` — JVM test job)**:
  - `:core` — compiled cleanly; unit tests executed and passing, including v3.0 `PhysicsWorld3D` (fall/rest/raycast/grounded), `ProceduralMesh3D` template + OBJ round-trip, 86-asset pack coverage, flagship-template scene/asset integrity, and sky/fog/3D-component serialization suites.
  - `:editor` — compiled cleanly; workspace/command/timeline/script-engine tests passing.
  - `:ai` and `:build-pipeline` — compiled cleanly; proposal-application and Gradle-ZIP export tests passing.
  - `:runtime-gdx` + `:android` — compiled, Robolectric `EditorStartupRobolectricTest` executed (v3.0 chrome, shading cycle, camera presets, viewport maximize, Lighting tab, and both flagship demo templates), `:android:assembleDebug` produced the APK, and the API 33 KVM emulator smoke test launched the editor.
- **Statically Verified In-Sandbox (Syntax, Resources, Cross-Module Imports, and libGDX 1.13.1 API Signatures)**:
  - `:runtime-gdx` and `:android`: All 67 Kotlin `.kt`/`.kts` files verified with `tree-sitter-kotlin` (`0` syntax errors); all 21 Android XML files validated (`0` parse errors); all `R.*` resource references (IDs, layouts, drawables, colors, styles, strings) verified (`0` missing references); internal module imports audited (`0` missing symbols); key libGDX 1.13.1 & `gdx-controllers` 2.2.4 API signatures verified against official GitHub tag sources.
- **Requires Online Android SDK / CI Runner (Not Run in Restricted Sandbox)**:
  - Full Gradle resolution (`dl.google.com` / `repo1.maven.org`), `:runtime-gdx:compileKotlin`, `:android:assembleDebug`, and on-device OpenGL ES touch testing. This is exactly what `.github/workflows/android-ci.yml` performs on every push (JVM tests → Robolectric → Lint → APK → API 33 KVM emulator smoke test), so CI — not the restricted sandbox — is the authority for compilation.

---

## 3. Roadmap

1. **Optional 3D Extensions Pack**: Opt-in Gradle feature modules for `gdx-gltf` (glTF 2.0 + PBR/IBL) and `gdx-bullet` (convex/concave colliders, joints, ragdolls) on top of the built-in `PhysicsWorld3D`.
2. **Full Exported Runtime Parity**: Package `:core` + `:runtime-gdx` as a published local/Maven runtime artifact referenced directly by exported projects so exported APKs run the identical scene/script/Box2D/G3D runtime with zero code duplication.
3. **Visual Tilemap Palette**: Interactive tile picker overlay inside the Android editor (sprite-sheet slicing already ships as the v3.0 Sprite Sheet Editor).
4. **2D Shadow-Casting Lighting**: Optional `box2dlights` or FBO shadow pass integrated with `LightComponent`.
5. **On-Device Profiler Graph**: Frame-time sparkline, GC allocation counter, and Box2D step timing overlay inside the Debug Info bottom tab.
6. **Terrain Sculpting & Painting**: `TerrainGrid` + `TerrainBrush` (raise/lower/smooth/flatten), two-layer splat painting, bilinear height sampling, slope queries and JSON persistence **ship in `:core` today** (`com.suraengine.core.world`), with unit tests. Remaining work: viewport brush UI, terrain mesh generation in `:runtime-gdx` and a height-blend material pass.
7. **Foliage Scattering**: deterministic, seeded `FoliageScatter` with density, slope/height filters, exclusion volumes, instance caps and JSON output **ships in `:core` today** with unit tests. Remaining work: instanced rendering with distance LOD and an editor scatter panel.

---

## 4. v4.0 “Unity Mobile” Status

| Capability | State |
| :--- | :--- |
| OpenGL ES 3.0 context + manifest feature | **Done** — `useGL30 = true`, `glEsVersion 0x00030000`, GLES 2.0 fallback context, `glesLevel` reported in the profiler. |
| Frustum + distance culling, shadow-distance budget | **Done** — per-instance bounds test, culled-object counter, caster gate. |
| Per-asset texture import settings | **Done** — `Assets/ImportSettings.json`, import dialog, hot reload, max-size downsample. |
| Texture compression baking (ETC2/ASTC) | **Authored, baked at export** — the flag is stored and validated; on-device compression is not performed because libGDX uploads decoded RGBA and toolchains live outside the APK. |
| 3D transform animation authoring | **Done** — create/key/scrub/save clips, full-pose `Key 3D`, runtime playback via animator ECS. |
| Skinned mesh / bone animation | **Done for imported glTF** — `GlbAnimator` + `CpuSkinner` evaluate skin joints with inverse-bind matrices on the CPU (40k verts/skin budget). Authored `.suraanim.json` clips still animate `TransformComponent` channels; skeletal clips are read from the GLB itself. |
| Curve editor (bezier tangents) | **Partial** — `LINEAR` / `STEP` / `EASE_IN_OUT` interpolation only; no tangent handles yet. |
| Logo + splash | **Done** — vector emblem, `SplashActivity`, `Theme.SuraSplash`, staged reveal. |

---

## 5. v4.1 “Bring Your Own Models” Status

| Capability | State |
| :--- | :--- |
| Binary GLB + `.gltf` JSON parsing | **Done** — `GlbReader` (+ `GlbModel`, `GlbImporter`), pure Kotlin, no third-party dependency. |
| Geometry attributes | **Done** — POSITION / NORMAL / TANGENT / TEXCOORD_0-1 / COLOR_0 / JOINTS_0 / WEIGHTS_0, 8/16/32-bit indices, non-triangle topologies reported as diagnostics. |
| PBR materials | **Done** — base colour, metallic, roughness, emissive, normal scale, alpha mode/cutoff, double-sided, UV tiling/offset, per-slot textures. |
| Import diagnostics | **Done** — 20 stable codes, grouped by severity in the import dialog and mirrored into the console. |
| Material overrides | **Done** — `<model>.suraimport.json` manifest + live material editor; the `.glb` itself is never rewritten. |
| Skins & animation clips | **Done (CPU)** — inverse-bind matrices, quaternion slerp, LINEAR/STEP/CUBICSPLINE sampled at import time, 40k verts/skin budget, plays in EDIT and PLAY. |
| GPU skinning (bone matrices in shader) | **Not yet** — the default libGDX shader has no skinning attributes; CPU skinning is used instead, which caps very high-poly rigs. |
| glTF extensions (Draco / KTX2 / meshopt) | **Not yet** — reported as `GLB_EXTENSION_UNSUPPORTED` diagnostics; re-export without those extensions. |
| UV sets & `KHR_texture_transform` | **Done** — the channel each material references (`texCoord` 0/1) is uploaded, and offset/scale compose with manifest tiling. `rotation` is not applied; a per-model **UV V-Flip** switch handles exporters that bake bottom-left UVs. |
| Graphics presets + device auto-tuning | **Done** — `GraphicsPreset` tiers, `DeviceProfiles` classification, `DeviceTuner` first-launch detection, manual choice pins the preset. |
| Terrain painting / foliage scattering | **Planned** — see roadmap items 6 and 7. |

---

## 6. 3D Animation System & Templates (v5.0) Status

| System | State |
| :--- | :--- |
| Clip data model | **Done** — `AnimationClip3D` (per-node TRS channels, morph channels, events, loop, root motion), JSON round-trip to `Assets/Animations3D/*.suraanim3d.json`. |
| Sampling | **Done** — STEP / LINEAR / CUBICSPLINE (Hermite with glTF tangents), quaternion normalisation, loop wrap and clamp. |
| Blending | **Done** — shortest-path quaternion cross-fade, additive layers, bone masks. |
| State machine | **Done** — states, parameter-gated transitions, exit-time gating, clip events, `locomotion(idle, walk, run)`; JSON round-trip (`.states.json`). |
| Import from models | **Done** — glTF animations → engine clips + skin skeleton (inverse bind matrices or derived), warnings/errors reported, clip files + manifest written during GLB import. |
| Retargeting | **Done (name based)** — normalises `mixamorig:`, `Armature|` and spaces/underscores; no automatic proportion rescaling. |
| Skeleton evaluation | **Done** — hierarchy, rest pose, world matrices, skinning palette, bone head positions. |
| CPU skinning | **Done** — `CpuSkinner` (4 influences, normal rotation), used for imported skinned GLBs. |
| GPU skinning | **Not yet** — the stock libGDX shader has no bone uniform array; CPU path caps rigs at ~40k skinned vertices. |
| Playback in EDIT + PLAY | **Done** — `Animation3DPlayer` writes node TRS and calls `calculateTransforms()`; `SkeletalAnimatorComponent` cross-fades, speed/loop/auto-play, measured-speed locomotion parameter, optional root-motion write-back. |
| Script control | **Done** — `animator.play/pause/resume/setSpeed/setLoop/isPlaying/getClipName`. |
| Morph targets | **Partial** — imported and stored (`MorphChannel3D`) but not rendered. |
| Clip events → audio | **Not yet** — events are exposed to code only. |
| Timeline UI | **Partial** — transform-clip authoring with scrub; no bezier tangents, no bone-graph curve editing, no IK. |
| Import UI | **Done** — GLB import writes clips automatically; **Assets ▸ Import Animations From Selected Model…** re-imports and wires a `SkeletalAnimatorComponent`; inspector edits clip list, state machine, cross-fade, root motion. |
| Neon Runner 2D template | **Removed in v6.0** — the template, its baked clip and controller were deleted together with the other starters; the animation systems it demonstrated survive in `Assets ▸ Import Animations From Selected Model…` + the Skeletal Animator 3D component. |
| Crystal Valley 3D template | **Removed in v6.0** — same as above. `DemoGlbFactory` (rigged GLB with Idle/Wave clips) is still generated by the importer tests so the animation pipeline keeps coverage. |
| Crimson Dune open-world driving (v4.2) | **Removed** — template, runtime, generator, vehicle simulation and tests deleted; `README.md` and this document no longer advertise it. |

### Animation roadmap
1. GPU skinning: bone matrix texture/UBO + `DefaultShader` provider extension.
2. Morph target rendering + blend-shape weights on `MeshRendererComponent`.
3. Animation event routing to `AudioSourceComponent` and script callbacks.
4. Bone-mask/avatar editor and 2-bone IK handles in the timeline.
5. Blender-style curve tangents for authored clips.

---

## 5. v6.0 “Apex Drift” — what is real, and what is not

Apex Drift 3D is now the **only** project template. The racing layer is gameplay code shipped in
`:core` (`com.suraengine.core.vehicle`) plus `RaceRuntime` in `:runtime-gdx`; every number below is
covered by JVM tests (`CarDynamicsTest`, `RaceSessionTest`) and the Robolectric template test.

| Area | State | Honest boundary |
| :--- | :--- | :--- |
| Vehicle model | **Done** — torque curve, 6-speed automatic with torque cut and shift delay, traction limit with wheelspin, ABS-limited brakes, rolling + aero drag, downforce, lateral grip circle, understeer, handbrake oversteer, nitro with regeneration, reverse, per-surface grip. | It is a purpose-built arcade-sim bicycle model, **not** a rigidbody/tyre-slip simulation: no per-wheel suspension, Pacejka curves, weight-transfer solver, or collision impulses against barriers. The car transform is kinematic so handling is identical on every device; it cannot be knocked off the track by rivals. |
| Rivals | **Done** — three pace cars follow the racing line with corner-aware speeds, lane offsets and live P1–P4 standings. | They are **pace cars**, not full AI: they do not collide with the player, defend, or use the vehicle physics. Rubber-banding is a fixed pace value per car. |
| Race logic | **Done** — ordered gates from scene objects, laps, splits, session/all-time best lap, wrong-way and off-track detection, respawn to last checkpoint, auto-recovery, three modes, credits/XP, drift score. | Gate detection is a radius test, so a very fast car can clip a gate corner; there is no line-crossing (finish-photo) precision. |
| Career save | **Done** — `Assets/Save/race_progress.json`, atomic temp-file write, corrupt files reported and replaced with a fresh career. | No garage/car purchasing/upgrade shop; one car spec ships (`CarSpec.GT3`), with `RALLY`/`STREET` presets available in code but not surfaced in UI yet. |
| Controls | **Done** — keyboard, gamepad left stick + A/B/X, and an on-screen racing cluster (steer, GAS, BRK, DRIFT, N2O, RST). | Touch steering is binary left/right (smoothed by the steering-rate model), not a physical wheel/tilt control. No gyro steering yet. |
| Camera | **Done** — chase / far / hood, lagged heading, drift lean, speed FOV, nitro kick. | No cockpit interior, no look-back, no replay/photo mode. |
| HUD | **Done** — minimap with racing line, lap/split/best, standings, gear, km/h, RPM strip, nitro, drift angle/score, credits, level bar, countdown and banners. | Drawn with `ShapeRenderer` + `BitmapFont`; it is not a skinnable UI system and the minimap is a schematic, not a rendered map. |
| Audio | **Done** — looping spatial engine note, pitch tracks RPM. | No per-gear shift samples, turbo whoosh, tyre squeal or drift audio, and no lap/finish stingers (only the engine loop is referenced by the template). |
| Visuals | **Done** — night city circuit, kerbs, barriers, arches, pit lane, grandstands, floodlights, billboards, 24 towers, trees, barrels, nitro pads, ramps. | No skid marks, tyre smoke, brake-disc glow, car damage/deformation, weather or day/night cycle; reflections are approximate PBR, not screen-space. |

### Apex Drift roadmap
1. Rigidbody-coupled vehicle (bridge `CarDynamics` forces into `PhysicsWorld3D` impulses) with barrier collisions and damage.
2. Per-wheel suspension/tyre model (slip ratio + slip angle, Pacejka-lite) and a telemetry graph.
3. Rival AI with collision avoidance, difficulty tiers and rubber-banding that is data-driven per event.
4. Garage: car classes, upgrade trees, liveries, credit economy UI.
5. Skid marks + tyre smoke via the existing particle system, plus shift/turbo/tyre audio layers.
6. Ghost/replay of the best lap, sector timing and a full race-results screen.
