package com.suraengine.core.project

import com.suraengine.core.components.AudioBus
import com.suraengine.core.components.AudioListenerComponent
import com.suraengine.core.components.AudioSourceComponent
import com.suraengine.core.components.CameraComponent
import com.suraengine.core.components.CameraProjection
import com.suraengine.core.components.Collider3DComponent
import com.suraengine.core.components.ColliderShape3D
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.LightType
import com.suraengine.core.components.MaterialShadingMode
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.components.SkyPreset
import com.suraengine.core.components.TransformComponent
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.Scene
import com.suraengine.core.vehicle.RaceTrack
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Builds the Apex Drift 3D flagship: a floodlit night city circuit authored entirely from real,
 * editable scene objects.
 *
 * Layout is generated from [RaceTrack.CITY_CIRCUIT_PATH], so the asphalt, kerbs, barriers, timing
 * gates and the runtime's grip/off-track tests all agree on the same geometry. The runtime
 * (`RaceRuntime`) drives `GT_Racer`, the three `Opponent_*` cars and the chase camera, and reads the
 * `StartFinish` / `Checkpoint_N` objects as the lap gates.
 */
object ApexDriftTemplate {
    const val TRACK_WIDTH = 18f
    const val CAR_NAME = "GT_Racer"

    private val road = ColorRgba.fromHex("#2B2F36")
    private val kerbRed = ColorRgba.fromHex("#D2323C")
    private val neonCyan = ColorRgba.fromHex("#35E7FF")
    private val neonMagenta = ColorRgba.fromHex("#FF2EC4")
    private val barrierMetal = ColorRgba.fromHex("#B9C4D2")

    fun populate(scene: Scene) {
        val path = RaceTrack.CITY_CIRCUIT_PATH
        val track = RaceTrack.cityCircuit(TRACK_WIDTH)

        // ---- Environment: cyberpunk night, wet-asphalt reflections ---------------
        scene.applySkyPreset(SkyPreset.CYBERPUNK_NEON)
        scene.fogEnabled = true
        scene.fogColor = ColorRgba.fromHex("#2A1C4A")
        scene.fogDensity = 0.0075f
        scene.fogStart = 70f
        scene.fogEnd = 320f
        scene.shadowsEnabled = true
        scene.gravity3D = Vec3(0f, -22f, 0f)

        scene.createObject(
            name = "MainCamera3D",
            position = Vec3(0f, 6.2f, 78f),
            components = listOf(
                CameraComponent(
                    projection = CameraProjection.PERSPECTIVE,
                    fieldOfView = 62f,
                    nearClip = 0.1f,
                    farClip = 520f,
                    clearColor = ColorRgba.fromHex("#150B2A"),
                ),
                AudioListenerComponent(masterVolume = 1f, vehicleVolume = 1f),
            ),
        )
        scene.createObject(
            name = "MoonLight",
            position = Vec3(-40f, 60f, -30f),
            components = listOf(
                LightComponent(
                    lightType = LightType.DIRECTIONAL,
                    color = ColorRgba.fromHex("#B9C7FF"),
                    intensity = 1.15f,
                    direction = Vec3(0.42f, -1f, 0.5f),
                    castShadows = true,
                ),
            ),
        )
        scene.createObject(
            name = "StartLineGlow",
            position = Vec3(0f, 6f, 60f),
            components = listOf(
                LightComponent(
                    lightType = LightType.POINT,
                    color = neonCyan,
                    intensity = 2.4f,
                    range = 46f,
                    castShadows = false,
                ),
            ),
        )

        // ---- Asphalt, kerbs, barriers -------------------------------------------
        for (i in path.indices) {
            val a = path[i]
            val b = path[(i + 1) % path.size]
            val dx = b.x - a.x
            val dz = b.z - a.z
            val length = hypot(dx, dz).coerceAtLeast(1f)
            val yaw = yawDeg(dx, dz)
            val midX = (a.x + b.x) * 0.5f
            val midZ = (a.z + b.z) * 0.5f
            val px = -dz / length
            val pz = dx / length
            val boxLength = length + 6f

            scene.createObject(
                name = "Track_Segment_$i",
                position = Vec3(midX, -0.25f, midZ),
                components = listOf(
                    TransformComponent(
                        position = Vec3(midX, -0.25f, midZ),
                        rotationEuler = Vec3(0f, yaw, 0f),
                        scale = Vec3(TRACK_WIDTH, 0.5f, boxLength),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = road,
                        diffuseTexturePath = "Assets/Textures/Materials3D/mat_asphalt.png",
                        tilingX = 4f,
                        tilingY = boxLength * 0.5f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        metallic = 0.32f,
                        roughness = 0.38f,
                        receiveShadows = true,
                    ),
                    Collider3DComponent(
                        shape = ColliderShape3D.BOX,
                        size = Vec3(TRACK_WIDTH, 0.5f, boxLength),
                        friction = 0.92f,
                        restitution = 0.02f,
                    ),
                ),
            )

            for ((sideName, side) in listOf("L" to -1f, "R" to 1f)) {
                val kerbOffset = TRACK_WIDTH * 0.5f + 0.35f
                scene.createObject(
                    name = "Kerb_${i}_$sideName",
                    position = Vec3(midX + px * kerbOffset * side, 0.02f, midZ + pz * kerbOffset * side),
                    components = listOf(
                        TransformComponent(
                            position = Vec3(midX + px * kerbOffset * side, 0.02f, midZ + pz * kerbOffset * side),
                            rotationEuler = Vec3(0f, yaw, 0f),
                            scale = Vec3(0.7f, 0.12f, boxLength),
                        ),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = kerbRed,
                            diffuseTexturePath = "Assets/Textures/Terrain/race_kerb.png",
                            tilingX = 1f,
                            tilingY = boxLength * 0.6f,
                            shadingMode = MaterialShadingMode.LIT_PBR,
                            roughness = 0.55f,
                            castShadows = false,
                        ),
                    ),
                )

                val barrierOffset = TRACK_WIDTH * 0.5f + 2.6f
                scene.createObject(
                    name = "Barrier_${i}_$sideName",
                    position = Vec3(midX + px * barrierOffset * side, 0.55f, midZ + pz * barrierOffset * side),
                    components = listOf(
                        TransformComponent(
                            position = Vec3(midX + px * barrierOffset * side, 0.55f, midZ + pz * barrierOffset * side),
                            rotationEuler = Vec3(0f, yaw, 0f),
                            scale = Vec3(0.5f, 1.1f, boxLength),
                        ),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = barrierMetal,
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                            tilingX = 2f,
                            tilingY = boxLength * 0.4f,
                            metallic = 0.8f,
                            roughness = 0.3f,
                        ),
                        Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(0.5f, 1.1f, boxLength)),
                    ),
                )
            }
        }

        // Corner aprons so the joints between segment boxes are solid asphalt.
        for (i in path.indices) {
            val p = path[i]
            val previous = path[(i - 1 + path.size) % path.size]
            val next = path[(i + 1) % path.size]
            val yaw = yawDeg(next.x - previous.x, next.z - previous.z)
            scene.createObject(
                name = "TrackCorner_$i",
                position = Vec3(p.x, -0.26f, p.z),
                components = listOf(
                    TransformComponent(
                        position = Vec3(p.x, -0.26f, p.z),
                        rotationEuler = Vec3(0f, yaw, 0f),
                        scale = Vec3(TRACK_WIDTH + 4f, 0.5f, TRACK_WIDTH + 4f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = road,
                        diffuseTexturePath = "Assets/Textures/Materials3D/mat_asphalt.png",
                        tilingX = 5f,
                        tilingY = 5f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        metallic = 0.32f,
                        roughness = 0.4f,
                        receiveShadows = true,
                    ),
                ),
            )
        }

        // ---- Timing gates: transforms read by the runtime + visible arches ------
        scene.createObject(name = "StartFinish", position = Vec3(path[0].x, 0f, path[0].z))
        for (i in 1 until path.size) {
            scene.createObject(name = "Checkpoint_$i", position = Vec3(path[i].x, 0f, path[i].z))
        }
        for (i in path.indices) {
            val p = path[i]
            val next = path[(i + 1) % path.size]
            val previous = path[(i - 1 + path.size) % path.size]
            val yaw = yawDeg(next.x - previous.x, next.z - previous.z)
            val startFinish = i == 0
            val color = if (startFinish) neonMagenta else neonCyan

            // Only every other checkpoint gets a full arch (keeps the scene readable).
            if (i % 2 == 0 || startFinish) {
                scene.createObject(
                    name = "GateArch_${i}_Beam",
                    position = Vec3(p.x, 6.4f, p.z),
                    components = listOf(
                        TransformComponent(
                            position = Vec3(p.x, 6.4f, p.z),
                            rotationEuler = Vec3(0f, yaw, 0f),
                            scale = Vec3(TRACK_WIDTH + 6f, 0.7f, 0.7f),
                        ),
                        MeshRendererComponent(
                            primitiveType = PrimitiveMeshType.BOX,
                            diffuseColor = color,
                            diffuseTexturePath = "Assets/Textures/Materials3D/mat_neon_glow.png",
                            emissiveColor = color,
                            emissiveIntensity = 2.6f,
                            shadingMode = MaterialShadingMode.LIT_PBR,
                            castShadows = false,
                        ),
                    ),
                )
                for ((sideName, side) in listOf("L" to -1f, "R" to 1f)) {
                    val ox = p.x + cosStrict(yaw) * (TRACK_WIDTH * 0.5f + 3f) * side
                    val oz = p.z - sinStrict(yaw) * (TRACK_WIDTH * 0.5f + 3f) * side
                    scene.createObject(
                        name = "GateArch_${i}_$sideName",
                        position = Vec3(ox, 3.2f, oz),
                        components = listOf(
                            TransformComponent(position = Vec3(ox, 3.2f, oz), scale = Vec3(0.55f, 6.4f, 0.55f)),
                            MeshRendererComponent(
                                primitiveType = PrimitiveMeshType.BOX,
                                diffuseColor = barrierMetal,
                                metallic = 0.85f,
                                roughness = 0.25f,
                                diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                            ),
                        ),
                    )
                }
            }
        }

        // ---- Start gantry + pit lane --------------------------------------------
        val start = path[0]
        scene.createObject(
            name = "StartGantry_Beam",
            position = Vec3(start.x, 8f, start.z + 6f),
            components = listOf(
                TransformComponent(position = Vec3(start.x, 8f, start.z + 6f), scale = Vec3(TRACK_WIDTH + 8f, 1.1f, 1.2f)),
                MeshRendererComponent(
                    primitiveType = PrimitiveMeshType.BOX,
                    diffuseColor = ColorRgba.fromHex("#E7EDF6"),
                    metallic = 0.7f,
                    roughness = 0.28f,
                    emissiveColor = neonMagenta,
                    emissiveIntensity = 1.1f,
                ),
            ),
        )
        for ((sideName, side) in listOf("L" to -1f, "R" to 1f)) {
            scene.createObject(
                name = "StartGantry_$sideName",
                position = Vec3(side * (TRACK_WIDTH * 0.5f + 4f), 4f, start.z + 6f),
                components = listOf(
                    TransformComponent(
                        position = Vec3(side * (TRACK_WIDTH * 0.5f + 4f), 4f, start.z + 6f),
                        scale = Vec3(0.9f, 8f, 0.9f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = ColorRgba.fromHex("#DDE4EE"),
                        metallic = 0.75f,
                        roughness = 0.3f,
                        diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                    ),
                ),
            )
        }
        scene.createObject(
            name = "PitLane",
            position = Vec3(-TRACK_WIDTH * 0.5f - 7f, -0.28f, 10f),
            components = listOf(
                TransformComponent(
                    position = Vec3(-TRACK_WIDTH * 0.5f - 7f, -0.28f, 10f),
                    scale = Vec3(9f, 0.4f, 96f),
                ),
                MeshRendererComponent(
                    primitiveType = PrimitiveMeshType.BOX,
                    diffuseColor = ColorRgba.fromHex("#343A44"),
                    diffuseTexturePath = "Assets/Textures/Materials3D/mat_asphalt.png",
                    tilingX = 3f,
                    tilingY = 20f,
                    shadingMode = MaterialShadingMode.LIT_PBR,
                    roughness = 0.45f,
                    metallic = 0.25f,
                ),
            ),
        )
        scene.createObject(
            name = "PitBuilding",
            position = Vec3(-TRACK_WIDTH * 0.5f - 18f, 4.5f, 10f),
            components = listOf(
                TransformComponent(
                    position = Vec3(-TRACK_WIDTH * 0.5f - 18f, 4.5f, 10f),
                    scale = Vec3(12f, 9f, 88f),
                ),
                MeshRendererComponent(
                    primitiveType = PrimitiveMeshType.BOX,
                    diffuseColor = ColorRgba.fromHex("#232A36"),
                    diffuseTexturePath = "Assets/Textures/Materials3D/mat_metal_grid.png",
                    tilingX = 6f,
                    tilingY = 16f,
                    metallic = 0.4f,
                    roughness = 0.5f,
                    emissiveColor = neonCyan,
                    emissiveIntensity = 0.35f,
                ),
            ),
        )
        for (i in 0 until 5) {
            scene.createObject(
                name = "PitBox_$i",
                position = Vec3(-TRACK_WIDTH * 0.5f - 11.5f, 0.02f, -14f + i * 12f),
                components = listOf(
                    TransformComponent(
                        position = Vec3(-TRACK_WIDTH * 0.5f - 11.5f, 0.02f, -14f + i * 12f),
                        scale = Vec3(1.2f, 0.1f, 7f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = ColorRgba.fromHex("#F2F6FF"),
                        emissiveColor = ColorRgba.fromHex("#FFFFFF"),
                        emissiveIntensity = 1.4f,
                        shadingMode = MaterialShadingMode.UNLIT,
                        castShadows = false,
                    ),
                ),
            )
        }

        // ---- Grandstands & floodlights ------------------------------------------
        for (i in 0 until 3) {
            val z = 44f - i * 26f
            scene.createObject(
                name = "Grandstand_$i",
                position = Vec3(-TRACK_WIDTH * 0.5f - 36f, 5.5f, z),
                components = listOf(
                    TransformComponent(
                        position = Vec3(-TRACK_WIDTH * 0.5f - 36f, 5.5f, z),
                        scale = Vec3(14f, 11f, 22f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = ColorRgba.fromHex("#3A4456"),
                        diffuseTexturePath = "Assets/Textures/Materials3D/mat_brick_3d.png",
                        tilingX = 6f,
                        tilingY = 5f,
                        roughness = 0.7f,
                        metallic = 0.15f,
                        emissiveColor = neonMagenta,
                        emissiveIntensity = 0.25f,
                    ),
                ),
            )
        }
        for (i in 0 until 6) {
            val gate = path[(i * 2) % path.size]
            val ox = gate.x + if (i % 2 == 0) -17f else 17f
            scene.createObject(
                name = "Floodlight_${i}_Pylon",
                position = Vec3(ox, 10f, gate.z),
                components = listOf(
                    TransformComponent(position = Vec3(ox, 10f, gate.z), scale = Vec3(0.7f, 20f, 0.7f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = ColorRgba.fromHex("#9AA6B8"),
                        metallic = 0.8f,
                        roughness = 0.35f,
                    ),
                ),
            )
            scene.createObject(
                name = "Floodlight_${i}_Head",
                position = Vec3(ox, 20.2f, gate.z),
                components = listOf(
                    TransformComponent(position = Vec3(ox, 20.2f, gate.z), scale = Vec3(3f, 0.9f, 1.4f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = ColorRgba.fromHex("#FFF6DC"),
                        emissiveColor = ColorRgba.fromHex("#FFF0C2"),
                        emissiveIntensity = 3.2f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        castShadows = false,
                    ),
                ),
            )
        }

        // ---- Track furniture: boost pads, ramps, barrels ------------------------
        val boostSpots = listOf(
            Vec3(0f, 0.04f, 10f),
            Vec3(0f, 0.04f, -20f),
            Vec3(120f, 0.04f, -126f),
            Vec3(182f, 0.04f, -20f),
            Vec3(150f, 0.04f, 86f),
            Vec3(60f, 0.04f, 96f),
        )
        boostSpots.forEachIndexed { i, spot ->
            scene.createObject(
                name = "BoostPad_${i + 1}",
                position = spot,
                components = listOf(
                    TransformComponent(position = spot, scale = Vec3(7f, 0.1f, 12f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = neonCyan,
                        diffuseTexturePath = "Assets/Textures/Props/boost_pad.png",
                        emissiveColor = neonCyan,
                        emissiveIntensity = 3.4f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        castShadows = false,
                    ),
                    Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(7f, 0.1f, 12f), isTrigger = true),
                ),
            )
        }
        listOf(Vec3(4f, 0f, -30f), Vec3(176f, 0f, 46f)).forEachIndexed { i, spot ->
            scene.createObject(
                name = "StuntRamp_${i + 1}",
                position = spot,
                components = listOf(
                    TransformComponent(
                        position = spot,
                        rotationEuler = Vec3(0f, if (i == 0) 0f else 90f, 0f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                        modelAssetPath = "Assets/Models/ramp_jump_3d.obj",
                        diffuseColor = ColorRgba.fromHex("#E8B23C"),
                        metallic = 0.3f,
                        roughness = 0.45f,
                    ),
                    Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(6f, 1.3f, 7f), isTrigger = true),
                ),
            )
        }
        for (i in 0 until 10) {
            val gate = path[(i + 3) % path.size]
            val side = if (i % 2 == 0) -1f else 1f
            val ox = gate.x + side * 12.4f
            scene.createObject(
                name = "TrackBarrel_$i",
                position = Vec3(ox, 0.55f, gate.z + side * 3f),
                components = listOf(
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                        modelAssetPath = "Assets/Models/road_barrel_3d.obj",
                        diffuseColor = ColorRgba.fromHex("#D8412F"),
                        roughness = 0.5f,
                    ),
                    Collider3DComponent(shape = ColliderShape3D.BOX, size = Vec3(0.9f, 1.1f, 0.9f), isTrigger = true),
                ),
            )
        }

        // ---- Night city skyline, trees & billboards -----------------------------
        for (i in 0 until 24) {
            val angle = i / 24.0 * 2.0 * Math.PI
            val radius = 168f + (i % 3) * 26f
            val x = 92f + (cos(angle) * radius).toFloat()
            val z = -14f + (sin(angle) * radius).toFloat()
            val height = 26f + (i % 5) * 12f
            scene.createObject(
                name = "CityTower_$i",
                position = Vec3(x, 0f, z),
                components = listOf(
                    TransformComponent(position = Vec3(x, 0f, z), scale = Vec3(10f + (i % 4) * 3f, height, 10f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                        modelAssetPath = "Assets/Models/city_building_3d.obj",
                        diffuseColor = ColorRgba.fromHex(if (i % 3 == 0) "#1B2130" else "#242D40"),
                        metallic = 0.35f,
                        roughness = 0.55f,
                        emissiveColor = if (i % 2 == 0) neonCyan else neonMagenta,
                        emissiveIntensity = 0.32f,
                    ),
                ),
            )
        }
        for (i in 0 until 10) {
            val gate = path[(i + 1) % path.size]
            val ox = gate.x + if (i % 2 == 0) -24f else 24f
            scene.createObject(
                name = "RoadsidePine_$i",
                position = Vec3(ox, 0f, gate.z),
                components = listOf(
                    TransformComponent(position = Vec3(ox, 0f, gate.z), scale = Vec3(1.6f, 2.1f, 1.6f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                        modelAssetPath = "Assets/Models/lowpoly_tree.obj",
                        diffuseColor = ColorRgba.fromHex("#2C5A46"),
                        roughness = 0.8f,
                    ),
                ),
            )
        }
        val billboardSpots = listOf(
            Vec3(-24f, 9f, 88f) to neonCyan,
            Vec3(120f, 10f, -150f) to neonMagenta,
            Vec3(206f, 9f, 10f) to neonCyan,
            Vec3(40f, 10f, 120f) to neonMagenta,
        )
        billboardSpots.forEachIndexed { i, (spot, color) ->
            scene.createObject(
                name = "Billboard_$i",
                position = spot,
                components = listOf(
                    TransformComponent(position = spot, scale = Vec3(16f, 7f, 0.6f)),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.BOX,
                        diffuseColor = color,
                        diffuseTexturePath = "Assets/Textures/Materials3D/mat_neon_glow.png",
                        emissiveColor = color,
                        emissiveIntensity = 2.2f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        castShadows = false,
                    ),
                ),
            )
        }

        // ---- The player car -----------------------------------------------------
        val gridHeading = track.headingAtGate(0)
        val gridDirX = -sin(gridHeading)
        val gridDirZ = -cos(gridHeading)
        val startPos = path[0]
        val grid = Vec3(startPos.x - gridDirX * 6f, 0.55f, startPos.z - gridDirZ * 6f)
        scene.createObject(
            name = CAR_NAME,
            position = grid,
            components = listOf(
                TransformComponent(
                    position = grid,
                    rotationEuler = Vec3(0f, toDegrees(gridHeading), 0f),
                    scale = Vec3(1f, 1f, 1f),
                ),
                MeshRendererComponent(
                    primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                    modelAssetPath = "Assets/Models/sports_car_3d.obj",
                    diffuseColor = ColorRgba.fromHex("#E0202C"),
                    diffuseTexturePath = "Assets/Textures/Materials3D/mat_racing_stripe.png",
                    metallic = 0.6f,
                    roughness = 0.2f,
                    shadingMode = MaterialShadingMode.LIT_PBR,
                    castShadows = true,
                    receiveShadows = true,
                ),
                AudioSourceComponent(
                    audioAssetPath = "Assets/Audio/sfx_car_engine.wav",
                    volume = 0.55f,
                    pitch = 0.9f,
                    loop = true,
                    playOnAwake = true,
                    spatial3D = true,
                    minDistance = 2f,
                    maxDistance = 60f,
                    rolloffFactor = 0.8f,
                    bus = AudioBus.VEHICLE,
                ),
            ),
        ).also { it.tag = "Player" }

        for ((lightName, lx) in listOf("CarHeadlight_L" to -0.7f, "CarHeadlight_R" to 0.7f)) {
            scene.createObject(
                name = lightName,
                position = Vec3(grid.x + lx, 1.1f, grid.z - 1.6f),
                components = listOf(
                    LightComponent(
                        lightType = LightType.SPOT,
                        color = ColorRgba.fromHex("#FFF3D6"),
                        intensity = 2.6f,
                        range = 52f,
                        spotAngle = 50f,
                        innerSpotAngle = 24f,
                        direction = Vec3(0f, -0.18f, -1f),
                        castShadows = false,
                    ),
                ),
            )
        }

        // ---- Rivals: moved by the runtime along the racing line ----------------
        val rightX = cos(gridHeading)
        val rightZ = -sin(gridHeading)
        val rivals = listOf(
            Triple("Opponent_Vex", "#35E7FF", -3.4f),
            Triple("Opponent_Nova", "#FF2EC4", 3.4f),
            Triple("Opponent_Rook", "#FFC63A", 0f),
        )
        rivals.forEachIndexed { index, (name, livery, laneX) ->
            val behind = 7f * (index + 1)
            val spawn = Vec3(
                grid.x - gridDirX * behind + rightX * laneX,
                0.55f,
                grid.z - gridDirZ * behind + rightZ * laneX,
            )
            scene.createObject(
                name = name,
                position = spawn,
                components = listOf(
                    TransformComponent(
                        position = spawn,
                        rotationEuler = Vec3(0f, toDegrees(gridHeading), 0f),
                    ),
                    MeshRendererComponent(
                        primitiveType = PrimitiveMeshType.CUSTOM_MODEL,
                        modelAssetPath = "Assets/Models/sports_car_3d.obj",
                        diffuseColor = ColorRgba.fromHex(livery),
                        metallic = 0.55f,
                        roughness = 0.24f,
                        shadingMode = MaterialShadingMode.LIT_PBR,
                        castShadows = true,
                        receiveShadows = true,
                    ),
                ),
            ).also { it.tag = "Opponent" }
        }
    }

    private fun yawDeg(dx: Float, dz: Float): Float =
        Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()

    private fun toDegrees(radians: Float): Float =
        Math.toDegrees(radians.toDouble()).toFloat()

    private fun cosStrict(yawDegrees: Float): Float =
        cos(Math.toRadians(yawDegrees.toDouble())).toFloat()

    private fun sinStrict(yawDegrees: Float): Float =
        sin(Math.toRadians(yawDegrees.toDouble())).toFloat()
}
