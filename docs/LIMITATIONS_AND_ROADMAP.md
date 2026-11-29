# SURA ENGINE — Honest Limitations & Roadmap

SURA ENGINE is engineered to avoid fake abstractions or exaggerated claims. This document clearly identifies what is implemented and verified today, where libGDX's core architecture has natural boundaries, and what is planned next.

---

## 1. libGDX Framework Boundaries (Not Hidden)

| Area | What SURA ENGINE Implements Today | libGDX Boundary / Honest Limitation |
| :--- | :--- | :--- |
| **Visual Editor** | Complete native Android Kotlin IDE (`EditorActivity`, Hierarchy, Asset Browser, Inspector, Script Editor, Timeline, Console, Touch Gizmos, Undo/Redo) wrapping `AndroidFragmentApplication`. | libGDX itself provides **no visual editor**; SURA ENGINE provides this layer natively in `:editor` and `:android`. |
| **3D Rendering (G3D)** | Perspective & orthographic cameras, primitive meshes (Cube/Sphere/Cylinder/Cone/Plane), OBJ / G3DJ / G3DB model loading via `GdxAssetCache`, `ModelBatch`, directional/point/spot lighting, `AnimationController` playback, 3D selection & gizmos. | Standard libGDX `gdx` G3D uses forward **Blinn-Phong shading** — **not** full PBR/IBL, real-time cascaded shadow maps, deferred lighting, or native `.gltf`/`.glb` parsing. True PBR & glTF 2.0 require adding the optional third-party `gdx-gltf` extension; FBX models must be converted to `.g3dj`/`.g3db` via `fbx-conv` (or glTF once `gdx-gltf` is added). |
| **3D Physics** | `Collider3DComponent` (Box/Sphere/Capsule) + `Collision3DSystem` providing real broadphase AABB overlap detection and 3D raycasting for picking and triggers. | Full rigidbody 3D dynamics, ragdolls, and triangle-mesh collision require integrating libGDX's optional native **`gdx-bullet`** extension (`com.badlogicgames.gdx:gdx-bullet` + ABI `.so` binaries), which was intentionally omitted from the default dependency footprint to keep APK size and native complexity minimal. |
| **2D Lighting & Particles** | Real sprite batching, tilemaps, parallax layers, Box2D 2D physics + fixtures + debug wireframe renderer, additive 2D light glow/cone pass, and 2D particle emitter system. | True dynamic 2D raycasted hard shadows require integrating `box2dlights` or a custom shadow-map FBO shader pass. |
| **Scripting** | Sandboxed Java `SuraBehaviour` syntax validation, security static filter (`ScriptSecurityValidator`), and bounded AST interpreter (`SuraScriptInterpreter`) supporting fields, conditionals, loops, arithmetic, `Math`, and the whitelisted engine API (`transform`, `physics`, `input`, `audio`, `scene`, `debug`). | The in-editor interpreter executes a safe Java gameplay subset — not full `javac` bytecode compilation (generics, lambdas, reflection, or arbitrary Java standard libraries are intentionally blocked for security and Android runtime safety). Exported Android Gradle projects include the script files so full Java/Kotlin code can be compiled natively during Gradle builds. |
| **Android APK/AAB Build** | Real pre-export validation (`ExportValidator`), offline standalone libGDX Android Gradle project ZIP export (`CompanionGradleExportBackend` with `build-local.sh` and GitHub Actions workflow), and HTTPS `RemoteBuildServiceBackend`. | On-device standalone APK compilation without an external builder or remote service is **not** performed inside the mobile app due to Android 10+ W^X security restrictions and >600 MB toolchain overhead. See [`docs/BUILD_PIPELINE.md`](BUILD_PIPELINE.md). |

---

## 2. Verification Scope in This Environment

Transparency about what was directly compiled and executed during development versus what requires an online Android SDK environment:

- **Directly Compiled & Executed (Verified Locally with `kotlinc 2.1.20` + OpenJDK 21)**:
  - `:core` — compiled cleanly (`0` errors, `0` warnings); unit tests executed and passing (`7/7`).
  - `:editor` — compiled cleanly (`0` errors, `0` warnings); unit tests executed and passing (`3/3`).
  - `:ai` — compiled cleanly (`0` errors, `0` warnings); unit tests executed and passing (`1/1`).
  - `:build-pipeline` — compiled cleanly (`0` errors, `0` warnings); unit tests executed and passing (`1/1`), including full generated Gradle ZIP entry verification.
  - **Total JVM unit tests executed & passing**: `12 / 12`.
- **Statically Verified (Syntax, Resources, Cross-Module Imports, and Official libGDX 1.13.1 API Signatures)**:
  - `:runtime-gdx` and `:android`: All 67 Kotlin `.kt`/`.kts` files verified with `tree-sitter-kotlin` (`0` syntax errors); all 21 Android XML files validated (`0` parse errors); all `R.*` resource references (`138` IDs, `9` layouts, `8` drawables, `12` colors, `7` styles, `17` strings) verified (`0` missing references); internal module imports audited (`0` missing symbols); key libGDX 1.13.1 & `gdx-controllers` 2.2.4 API signatures verified against official GitHub tag sources.
- **Requires Online Android SDK / CI Runner (Not Run in Restricted Sandbox)**:
  - Full Gradle resolution (`dl.google.com` / `repo1.maven.org`), `:runtime-gdx:compileKotlin`, `:android:assembleDebug`, and on-device OpenGL ES touch testing. A ready-to-run GitHub Actions workflow (`.github/workflows/android-ci.yml`) is included to execute full Gradle tests and assemble the debug APK automatically.

---

## 3. Roadmap

1. **Optional 3D Extensions Pack**: Opt-in Gradle feature modules for `gdx-gltf` (glTF 2.0 + PBR/IBL) and `gdx-bullet` (3D rigidbody dynamics).
2. **Full Exported Runtime Parity**: Package `:core` + `:runtime-gdx` as a published local/Maven runtime artifact referenced directly by exported projects so exported APKs run the identical scene/script/Box2D/G3D runtime with zero code duplication.
3. **Visual Tilemap Palette & Sprite Atlas Slicer**: Interactive tile picker overlay and automatic sprite-sheet frame slicing preview inside the Android editor.
4. **2D Shadow-Casting Lighting**: Optional `box2dlights` or FBO shadow pass integrated with `LightComponent`.
5. **On-Device Profiler Graph**: Frame-time sparkline, GC allocation counter, and Box2D step timing overlay inside the Debug Info bottom tab.
