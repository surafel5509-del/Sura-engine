package com.suraengine.core.world

import com.suraengine.core.game.driving.DrivingWorld
import com.suraengine.core.game.driving.RoadLane
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * One low-poly prop in the generated world. Everything is built from the engine's procedural
 * primitives (box / cylinder / cone / sphere), which keeps the generated scene lightweight, keeps
 * Git free of binary models, and renders through the existing G3D batch with instancing-friendly
 * shared meshes.
 */
data class WorldProp(
    val name: String,
    val primitive: String,
    val position: Vec3,
    val scale: Vec3,
    val colorHex: String,
    val rotationYDegrees: Float = 0f,
    /** Optional second primitive, e.g. the canopy above a tree trunk or the glow of a streetlight. */
    val accentPrimitive: String? = null,
    val accentScale: Vec3? = null,
    val accentOffset: Vec3? = null,
    val accentColorHex: String? = null,
    val tags: List<String> = emptyList(),
)

/**
 * Deterministic low-poly open world: a modern city centre, ring roads and highway, villages, forest,
 * desert dunes, beach and a river with two bridges — all placed on a 1.8 km map with no loading
 * screens (everything streams as one scene).
 */
object OpenWorldGenerator {

    const val MAP_HALF_EXTENT = 900f

    fun generate(seed: Int = 2026): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        val rng = SeededRandom(seed)

        props += groundPlates()
        props += roadNetwork()
        props += cityCentre(rng)
        props += highway()
        props += villages(rng)
        props += forestBand(rng)
        props += desertDunes(rng)
        props += beachAndRiver(rng)
        props += serviceStations()
        props += streetFurniture()
        return props
    }

    /** Four ground plates (sand, grass, rock, beach) tinted to give the map readable biomes. */
    private fun groundPlates(): List<WorldProp> = listOf(
        WorldProp("Ground_Desert", "PLANE", Vec3(0f, -0.05f, 0f), Vec3(1f, 1f, 1f), "#C9A26B", tags = listOf("ground")),
        WorldProp("Ground_Grass", "PLANE", Vec3(-420f, -0.04f, 420f), Vec3(0.5f, 1f, 0.5f), "#6E8B3D", tags = listOf("ground")),
        WorldProp("Ground_Beach", "PLANE", Vec3(520f, -0.03f, 380f), Vec3(0.4f, 1f, 0.4f), "#E4D3A3", tags = listOf("ground")),
        WorldProp("Mountain_Ridge", "PLANE", Vec3(-650f, -0.02f, -650f), Vec3(0.5f, 1f, 0.5f), "#8C8C8C", tags = listOf("ground")),
    )

    /** Ring road, city grid and highway slabs with painted centre lines. */
    private fun roadNetwork(): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        // Ring road: 16 flat boxes forming a closed circuit.
        for (i in 0 until 16) {
            val a0 = i / 16f * Math.PI.toFloat() * 2f
            val a1 = (i + 1) / 16f * Math.PI.toFloat() * 2f
            val radius = 240f
            val p0 = Vec3(cos(a0) * radius, 0f, sin(a0) * radius)
            val p1 = Vec3(cos(a1) * radius, 0f, sin(a1) * radius)
            val mid = Vec3((p0.x + p1.x) / 2f, 0.01f, (p0.z + p1.z) / 2f)
            val length = kotlin.math.sqrt((p1.x - p0.x) * (p1.x - p0.x) + (p1.z - p0.z) * (p1.z - p0.z))
            val yaw = Math.toDegrees(kotlin.math.atan2((p1.z - p0.z).toDouble(), (p1.x - p0.x).toDouble())).toFloat()
            props += WorldProp(
                "Road_Ring_$i", "BOX", mid, Vec3(length / 12f, 0.02f, 1.05f), "#3A3A3C",
                rotationYDegrees = -yaw, tags = listOf("road", "asphalt"),
            )
        }
        // Highway running east-west with a median.
        props += WorldProp("Highway_Base", "BOX", Vec3(0f, 0.01f, -95f), Vec3(100f, 0.02f, 2.2f), "#35353A", tags = listOf("road", "highway"))
        props += WorldProp("Highway_Median", "BOX", Vec3(0f, 0.06f, -95f), Vec3(100f, 0.03f, 0.12f), "#B9B9B9", tags = listOf("road"))
        // City grid streets.
        props += WorldProp("Street_NS", "BOX", Vec3(0f, 0.01f, 120f), Vec3(1.6f, 0.02f, 90f), "#3A3A3C", tags = listOf("road"))
        props += WorldProp("Street_EW", "BOX", Vec3(0f, 0.01f, 80f), Vec3(60f, 0.02f, 1.6f), "#3A3A3C", tags = listOf("road"))
        return props
    }

    private fun cityCentre(rng: SeededRandom): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        val palette = listOf("#8D99AE", "#7B8794", "#6C7A89", "#A0A7B1", "#5C6672", "#C2B8A3")
        for (blockX in -2..2) {
            for (blockZ in 0..3) {
                if (rng.nextFloat() < 0.18f) continue
                val x = blockX * 55f + rng.range(-6f, 6f)
                val z = 40f + blockZ * 55f + rng.range(-6f, 6f)
                val height = rng.range(14f, 46f)
                val width = rng.range(9f, 16f)
                val color = palette[rng.nextInt(palette.size)]
                props += WorldProp(
                    "CityBuilding_${blockX}_${blockZ}", "BOX",
                    Vec3(x, height / 2f, z), Vec3(width / 2f, height / 2f, width / 2f), color,
                    rotationYDegrees = if (rng.nextFloat() < 0.3f) 90f else 0f,
                    accentPrimitive = "BOX",
                    accentScale = Vec3(width / 2.2f, 0.4f, width / 2.2f),
                    accentOffset = Vec3(0f, height / 2f, 0f),
                    accentColorHex = "#3C4250",
                    tags = listOf("city", "building", "collidable"),
                )
            }
        }
        // City park with trees around a plaza.
        props += WorldProp("City_Plaza", "PLANE", Vec3(0f, 0.02f, 20f), Vec3(0.12f, 1f, 0.12f), "#8A8F7A", tags = listOf("city", "park"))
        return props
    }

    private fun highway(): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        // Two bridges over the river plus a tunnel mouth at the west end.
        props += WorldProp("Bridge_River_East", "BOX", Vec3(430f, 1.6f, -95f), Vec3(14f, 0.3f, 2.4f), "#9AA0A6", tags = listOf("bridge", "collidable"))
        props += WorldProp("Bridge_River_West", "BOX", Vec3(-430f, 1.6f, -95f), Vec3(14f, 0.3f, 2.4f), "#9AA0A6", tags = listOf("bridge", "collidable"))
        props += WorldProp("Tunnel_Mouth", "BOX", Vec3(-640f, 5f, -95f), Vec3(9f, 5f, 6f), "#5B5F66", tags = listOf("tunnel", "collidable"))
        // Guard rails along the highway.
        for (i in -6..6) {
            val x = i * 60f
            props += WorldProp("GuardRail_$i", "BOX", Vec3(x, 0.5f, -88f), Vec3(30f, 0.25f, 0.12f), "#B8BCC2", tags = listOf("road", "collidable"))
        }
        return props
    }

    private fun villages(rng: SeededRandom): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        val centers = listOf(Vec3(-360f, 0f, 240f), Vec3(300f, 0f, 520f), Vec3(-520f, 0f, -320f))
        centers.forEachIndexed { villageIndex, center ->
            repeat(7) { house ->
                val angle = house / 7f * Math.PI.toFloat() * 2f + rng.range(-0.25f, 0.25f)
                val radius = rng.range(16f, 42f)
                val pos = Vec3(center.x + cos(angle) * radius, 0f, center.z + sin(angle) * radius)
                val wall = listOf("#D9C7A7", "#C9B08E", "#B7A98C")[rng.nextInt(3)]
                val height = rng.range(3.2f, 5.4f)
                props += WorldProp(
                    "House_${villageIndex}_$house", "BOX",
                    Vec3(pos.x, height / 2f, pos.z), Vec3(3.6f, height / 2f, 3.0f), wall,
                    rotationYDegrees = Math.toDegrees(angle.toDouble()).toFloat(),
                    accentPrimitive = "PYRAMID",
                    accentScale = Vec3(4.0f, 2.2f, 3.4f),
                    accentOffset = Vec3(0f, height / 2f + 1.0f, 0f),
                    accentColorHex = "#9C4A32",
                    tags = listOf("village", "building", "collidable"),
                )
            }
        }
        return props
    }

    private fun forestBand(rng: SeededRandom): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        // Forest belt north-west, matching the grass ground plate.
        repeat(90) {
            val x = rng.range(-780f, -180f)
            val z = rng.range(180f, 780f)
            val height = rng.range(3.5f, 8.5f)
            props += WorldProp(
                "Tree_Forest_$it", "CYLINDER",
                Vec3(x, height * 0.35f, z), Vec3(0.35f, height * 0.35f, 0.35f), "#6B4A2F",
                accentPrimitive = "CONE",
                accentScale = Vec3(2.0f, 2.6f, 2.0f),
                accentOffset = Vec3(0f, height * 0.9f, 0f),
                accentColorHex = if (rng.nextFloat() < 0.5f) "#3F7A3A" else "#4C8C42",
                tags = listOf("forest", "tree"),
            )
        }
        return props
    }

    private fun desertDunes(rng: SeededRandom): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        repeat(40) {
            val x = rng.range(120f, 820f)
            val z = rng.range(-780f, 260f)
            val size = rng.range(12f, 30f)
            props += WorldProp(
                "Dune_$it", "SPHERE",
                Vec3(x, -size * 0.35f, z), Vec3(size, size * 0.45f, size), "#C79A5B",
                tags = listOf("desert", "dune"),
            )
        }
        repeat(24) {
            val x = rng.range(120f, 820f)
            val z = rng.range(-780f, 260f)
            val size = rng.range(1.2f, 3.4f)
            props += WorldProp(
                "Rock_$it", "SPHERE",
                Vec3(x, size * 0.3f, z), Vec3(size, size * 0.7f, size), "#8A7A65",
                tags = listOf("desert", "rock"),
            )
        }
        return props
    }

    private fun beachAndRiver(rng: SeededRandom): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        // River: a long thin blue slab crossing the map diagonally.
        props += WorldProp("River", "BOX", Vec3(430f, -0.1f, 300f), Vec3(9f, 0.08f, 260f), "#2E6FA8", rotationYDegrees = 18f, tags = listOf("water"))
        // Palm trees on the beach.
        repeat(28) {
            val x = rng.range(380f, 780f)
            val z = rng.range(220f, 700f)
            val height = rng.range(4.5f, 7.5f)
            props += WorldProp(
                "Palm_$it", "CYLINDER",
                Vec3(x, height * 0.4f, z), Vec3(0.28f, height * 0.4f, 0.28f), "#8A6B45",
                accentPrimitive = "CONE",
                accentScale = Vec3(2.6f, 1.6f, 2.6f),
                accentOffset = Vec3(0f, height * 0.8f, 0f),
                accentColorHex = "#4E8C4A",
                tags = listOf("beach", "tree"),
            )
        }
        return props
    }

    private fun serviceStations(): List<WorldProp> = listOf(
        // Gas station: canopy + pumps + shop, with a repair bay next door.
        WorldProp("GasStation_Canopy", "BOX", Vec3(-140f, 4.5f, -40f), Vec3(8f, 0.35f, 6f), "#E8E8E8", tags = listOf("gas_station", "collidable")),
        WorldProp("GasStation_Pump_A", "BOX", Vec3(-145f, 1.1f, -40f), Vec3(0.5f, 1.1f, 0.5f), "#D63A2F", tags = listOf("gas_station", "interactive")),
        WorldProp("GasStation_Pump_B", "BOX", Vec3(-135f, 1.1f, -40f), Vec3(0.5f, 1.1f, 0.5f), "#D63A2F", tags = listOf("gas_station", "interactive")),
        WorldProp("GasStation_Shop", "BOX", Vec3(-152f, 2.2f, -52f), Vec3(4f, 2.2f, 3f), "#D8CBAE", tags = listOf("gas_station", "building", "collidable")),
        WorldProp("Repair_Shop", "BOX", Vec3(150f, 3f, -30f), Vec3(6f, 3f, 5f), "#7E8BA3", tags = listOf("repair", "building", "interactive")),
        WorldProp("Garage_Showroom", "BOX", Vec3(120f, 4f, 200f), Vec3(9f, 4f, 7f), "#404A5A", tags = listOf("garage", "building", "interactive")),
        // Parking lot with bay markings.
        WorldProp("Parking_Lot", "PLANE", Vec3(-120f, 0.02f, 200f), Vec3(0.18f, 1f, 0.12f), "#4A4F57", tags = listOf("parking")),
    )

    private fun streetFurniture(): List<WorldProp> {
        val props = mutableListOf<WorldProp>()
        // Streetlights along the ring road.
        for (i in 0 until 24) {
            val angle = i / 24f * Math.PI.toFloat() * 2f
            val radius = 262f
            props += WorldProp(
                "Streetlight_$i", "CYLINDER",
                Vec3(cos(angle) * radius, 3.2f, sin(angle) * radius), Vec3(0.12f, 3.2f, 0.12f), "#5A5F66",
                accentPrimitive = "BOX",
                accentScale = Vec3(0.7f, 0.16f, 0.28f),
                accentOffset = Vec3(0f, 3.1f, 0f),
                accentColorHex = "#FFE2A0",
                tags = listOf("streetlight"),
            )
        }
        // Signs at the main junctions.
        val signs = listOf(Vec3(30f, 0f, -80f), Vec3(-30f, 0f, -80f), Vec3(0f, 0f, 150f), Vec3(230f, 0f, 0f))
        signs.forEachIndexed { index, pos ->
            props += WorldProp(
                "Sign_$index", "CYLINDER",
                Vec3(pos.x, 1.6f, pos.z), Vec3(0.09f, 1.6f, 0.09f), "#8A8F96",
                accentPrimitive = "BOX",
                accentScale = Vec3(1.1f, 0.45f, 0.08f),
                accentOffset = Vec3(0f, 1.5f, 0f),
                accentColorHex = "#2E7DF0",
                tags = listOf("sign", "traffic_sign"),
            )
        }
        return props
    }

    /** Conversion helper used by the project template. */
    fun color(hex: String): ColorRgba = ColorRgba.fromHex(hex)

    /** Lane list for traffic, derived from [DrivingWorld]. */
    fun lanes(): List<RoadLane> = DrivingWorld.defaultLanes()

    /** Tiny deterministic RNG so generated worlds are reproducible across runs and platforms. */
    class SeededRandom(seed: Int) {
        private var state: Long = (seed.toLong() * 6364136223846793005L + 1442695040888963407L) or 1L

        private fun nextLong(): Long {
            state = state * 6364136223846793005L + 1442695040888963407L
            return state
        }

        fun nextFloat(): Float = ((nextLong() ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF.toFloat()

        fun nextInt(bound: Int): Int = if (bound <= 0) 0 else (nextFloat() * bound).toInt().coerceIn(0, bound - 1)

        fun range(min: Float, max: Float): Float = min + (max - min) * nextFloat()
    }
}
