# SURA STUDIO — Honest Limitations & Roadmap

SURA STUDIO is engineered to avoid fake abstractions or exaggerated claims. This document clearly identifies what is implemented and verified today, where libGDX's core architecture has natural boundaries, and what is planned next.

---

## 1. libGDX Framework Boundaries (Not Hidden)

| Area | What SURA STUDIO Implements Today | libGDX Boundary / Honest Limitation |
| :--- | :--- | :--- |
| **Visual Editor** | Complete native Android Kotlin IDE (`EditorActivity`, Hierarchy, Asset Browser, Inspector, Script Editor, Timeline, Console, Touch Gizmos, Undo/Redo) wrapping `AndroidFragmentApplication`. | libGDX itself provides **no visual editor**; SURA STUDIO provides this layer natively in `:editor` and `:android`. |
| **3D Rendering (G3D)** | Perspective & orthographic cameras, 8 primitive meshes + OBJ / G3DJ / G3DB loading via `GdxAssetCache`, `ModelBatch` with PBR-*like* material attributes (diffuse/normal maps, metallic, roughness, specular, emissive, opacity, UV tiling & offset), `DirectionalShadowLight` shadow pass (GL3.0 detected at runtime, 70×70 coverage), 40-band procedural sky + sun disc (5 presets), linear distance fog, directional/point/spot lights, `AnimationController` playback, 6 viewport shading modes, 3D selection & gizmos. | libGDX `gdx` G3D remains **forward Blinn-Phong** with a single directional shadow cascade — **not** true PBR/IBL, screen-space or cascaded shadow maps, deferred lighting, SSAO, or native `.gltf`/`.glb` parsing. Physically-based BRDF, image-based lighting and glTF 2.0 require the optional third-party `gdx-gltf` extension; FBX models must be converted via `fbx-conv`. Shadows silently fall back to unshadowed rendering on GLES 2.0-only devices. |
| **3D Physics** | v3.0 ships a real rigidbody world: `PhysicsWorld3D` with fixed 60 Hz substeps, gravity + gravity scale, per-body mass/drag/angular drag, axis freeze, Box/Sphere/Capsule/MeshBounds colliders, AABB broadphase + sphere/AABB narrowphase, friction & restitution impulses, trigger events, `isGrounded`, `raycast`, applied impulses/forces, plus `Rigidbody3DComponent` / `Collider3DComponent` authoring and inspector support. | It is a purpose-built arcade-grade solver, not a full dynamics engine: no convex hull/concave triangle-mesh colliders, ragdolls, joints/constraints, continuous collision detection for very fast bodies, or rotation-accurate contact manifolds. Those require libGDX's native **`gdx-bullet`** extension (omitted to keep APK size and native complexity minimal). |
| **2D Lighting & Particles** | Real sprite batching, tilemaps, parallax layers, Box2D 2D physics + fixtures + debug wireframe renderer, additive 2D light pass (ambient mask, layered glow rings, core bloom), and 2D particle emitter system. | True dynamic 2D raycasted hard shadows require integrating `box2dlights` or a custom shadow-map FBO shader pass. |
| **Scripting** | Sandboxed Java `SuraBehaviour` syntax validation, security static filter (`ScriptSecurityValidator`), and bounded AST interpreter (`SuraScriptInterpreter`) supporting fields, conditionals, loops, arithmetic, `Math`, and the whitelisted engine API (`transform`, `physics`, `input`, `audio`, `scene`, `debug`). | The in-editor interpreter executes a safe Java gameplay subset — not full `javac` bytecode compilation (generics, lambdas, reflection, or arbitrary Java standard libraries are intentionally blocked for security and Android runtime safety). Exported Android Gradle projects include the script files so full Java/Kotlin code can be compiled natively during Gradle builds. |
| **Android APK/AAB Build** | Real pre-export validation (`ExportValidator`), offline standalone libGDX Android Gradle project ZIP export (`CompanionGradleExportBackend` with `build-local.sh` and GitHub Actions workflow), and HTTPS `RemoteBuildServiceBackend`. | On-device standalone APK compilation without an external builder or remote service is **not** performed inside the mobile app due to Android 10+ W^X security restrictions and >600 MB toolchain overhead. See [`docs/BUILD_PIPELINE.md`](BUILD_PIPELINE.md). |

---

## 2. Verification Scope in This Environment

Transparency about what was directly compiled and executed during development versus what requires an online Android SDK environment:

- **Verified green end-to-end on GitHub Actions** — run [`46279590188`](https://github.com/surafel5509-del/Sura-engine/actions/runs/46279590188) at commit `09d458b`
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

---

## 4. v4.0 “Unity Mobile” Status

| Capability | State |
| :--- | :--- |
| OpenGL ES 3.0 context + manifest feature | **Done** — `useGL30 = true`, `glEsVersion 0x00030000`, GLES 2.0 fallback context, `glesLevel` reported in the profiler. |
| Frustum + distance culling, shadow-distance budget | **Done** — per-instance bounds test, culled-object counter, caster gate. |
| Per-asset texture import settings | **Done** — `Assets/ImportSettings.json`, import dialog, hot reload, max-size downsample. |
| Texture compression baking (ETC2/ASTC) | **Authored, baked at export** — the flag is stored and validated; on-device compression is not performed because libGDX uploads decoded RGBA and toolchains live outside the APK. |
| 3D transform animation authoring | **Done** — create/key/scrub/save clips, full-pose `Key 3D`, runtime playback via animator ECS. |
| Skinned mesh / bone animation | **Not yet** — clips animate `TransformComponent` channels (and sprite frames), not skeleton joints. Requires a glTF skinning extension or custom bone upload path. |
| Curve editor (bezier tangents) | **Partial** — `LINEAR` / `STEP` / `EASE_IN_OUT` interpolation only; no tangent handles yet. |
| Logo + splash | **Done** — vector emblem, `SplashActivity`, `Theme.SuraSplash`, staged reveal. |
