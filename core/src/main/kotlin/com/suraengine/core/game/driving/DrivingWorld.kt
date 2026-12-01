package com.suraengine.core.game.driving

import com.suraengine.core.math.Vec3
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Weather presets. Each one changes grip, visibility and the sky the renderer should use. */
enum class WeatherKind(val displayName: String, val skyPreset: String, val wetness: Float, val visibilityM: Float) {
    CLEAR("Clear", "SUNNY_DAY", 0f, 900f),
    CLOUDY("Cloudy", "OVERCAST_STUDIO", 0.05f, 620f),
    RAIN("Rain", "OVERCAST_STUDIO", 0.55f, 320f),
    STORM("Thunderstorm", "CYBERPUNK_NEON", 0.85f, 180f),
    FOG("Fog", "OVERCAST_STUDIO", 0.25f, 90f),
    ;

    companion object {
        fun fromKey(key: String): WeatherKind =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: CLEAR
    }
}

/** Deterministic weather machine: transitions every few minutes, biased by [seed]. */
class WeatherSystem(var kind: WeatherKind = WeatherKind.CLEAR, private val seed: Int = 7) {
    var wetness: Float = kind.wetness
        private set
    var visibilityM: Float = kind.visibilityM
        private set
    var windSpeedMs: Float = 2.5f
        private set
    private var elapsed = 0f
    private var nextChange = 90f

    val gripModifier: Float get() = (1f - wetness * 0.30f).coerceIn(0.55f, 1f)

    fun force(kind: WeatherKind) {
        this.kind = kind
        wetness = kind.wetness
        visibilityM = kind.visibilityM
        elapsed = 0f
        nextChange = 90f
    }

    fun advance(dt: Float) {
        elapsed += dt
        val targetWet = kind.wetness
        wetness += (targetWet - wetness) * (1f - kotlin.math.exp(-0.4f * dt))
        visibilityM += (kind.visibilityM - visibilityM) * (1f - kotlin.math.exp(-0.6f * dt))
        windSpeedMs = 1.5f + kind.wetness * 9f
        if (elapsed > nextChange) {
            elapsed = 0f
            nextChange = 75f + (TerrainNoise.hash01(seed, (wetness * 100).toInt(), (elapsed * 10).toInt())) * 90f
            val roll = TerrainNoise.hash01(seed, kind.ordinal + 1, (nextChange * 3).toInt())
            kind = when {
                roll < 0.34f -> WeatherKind.CLEAR
                roll < 0.58f -> WeatherKind.CLOUDY
                roll < 0.76f -> WeatherKind.RAIN
                roll < 0.88f -> WeatherKind.FOG
                else -> WeatherKind.STORM
            }
        }
    }
}

/** Small deterministic hash helper shared by weather/traffic (keeps the model testable). */
internal object TerrainNoise {
    fun hash01(a: Int, b: Int, seed: Int): Float {
        var h = a * 374761393 + b * 668265263 + seed * 1274126177
        h = (h xor (h shr 13)) * 1274126177
        h = h xor (h shr 16)
        return (h and 0x7FFFFFFF) / 2147483647f
    }
}

/** 24-hour clock. `timeScale` is game-seconds per real second (60 = 1 min per second). */
class DayNightCycle(
    var hour: Float = 8.5f,
    var timeScale: Float = 60f,
) {
    fun advance(dt: Float) {
        hour = (hour + dt * timeScale / 3600f) % 24f
    }

    val isNight: Boolean get() = hour < 6.2f || hour > 19.4f

    /** Direction pointing *towards* the sun (Y up). Y &lt; 0 at night. */
    fun sunDirection(): Vec3 {
        val sunAngle = ((hour - 6f) / 12f) * Math.PI.toFloat()
        val y = sin(sunAngle)
        val horizontal = cos(sunAngle)
        return Vec3(horizontal * 0.55f, y, horizontal * 0.84f)
    }

    val ambientFactor: Float get() = when {
        isNight -> 0.18f
        hour < 7.5f -> 0.18f + (hour - 6.2f) / 1.3f * 0.62f
        hour > 17.5f -> 0.80f - (hour - 17.5f) / 1.9f * 0.62f
        else -> 0.8f
    }

    fun clockText(): String {
        val h = hour.toInt().coerceIn(0, 23)
        val m = ((hour - h) * 60f).toInt().coerceIn(0, 59)
        return String.format("%02d:%02d", h, m)
    }

    val skyPresetName: String get() = when {
        hour < 5.5f || hour > 20.5f -> "NIGHT_STARFIELD"
        hour < 7.8f || hour > 18.2f -> "GOLDEN_SUNSET"
        else -> "SUNNY_DAY"
    }
}

/** A drivable lane used by traffic AI and mission checkpoints. */
data class RoadLane(
    val id: String,
    val points: List<Vec3>,
    val speedLimitKph: Float = 60f,
) {
    val loopLength: Float by lazy(LazyThreadSafetyMode.NONE) {
        var total = 0f
        for (i in 0 until points.size) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val dx = b.x - a.x
            val dz = b.z - a.z
            total += kotlin.math.sqrt(dx * dx + dz * dz)
        }
        total
    }

    /** World position at [distance] metres along the loop. */
    fun pointAt(distance: Float): Vec3 {
        if (points.isEmpty()) return Vec3.ZERO
        if (points.size == 1 || loopLength <= 0.001f) return points[0]
        var remaining = ((distance % loopLength) + loopLength) % loopLength
        for (i in 0 until points.size) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val dx = b.x - a.x
            val dz = b.z - a.z
            val segment = kotlin.math.sqrt(dx * dx + dz * dz)
            if (remaining <= segment && segment > 0.0001f) {
                val t = remaining / segment
                return Vec3(a.x + dx * t, a.y + (b.y - a.y) * t, a.z + dz * t)
            }
            remaining -= segment
        }
        return points[0]
    }
}

/** One AI car. Follows a lane at the lane speed limit and keeps a gap to the car ahead. */
data class TrafficCar(
    val id: Int,
    val spec: VehicleSpec,
    var laneIndex: Int,
    var distance: Float,
    var speedMs: Float = 0f,
)

/**
 * Traffic simulation: cars advance along lanes, slow for the car ahead, and respect a global
 * red-light phase. It is deliberately cheap (no per-car raycasts) so dozens of cars run on mobile.
 */
class TrafficSystem(
    private val lanes: List<RoadLane>,
    private val seed: Int = 11,
    density: Int = 18,
) {
    val cars: MutableList<TrafficCar> = mutableListOf()
    var lightsGreen: Boolean = true
        private set
    private var lightTimer = 14f
    /** Cars within 30 m of the player on the last update (HUD / audio density). */
    var nearbyCars: Int = 0
        private set

    init {
        repeat(density) { index ->
            if (lanes.isEmpty()) return@repeat
            val laneIndex = index % lanes.size
            val lane = lanes[laneIndex]
            val spec = VehicleSpec.CATALOGUE[1 + (index % 5)]
            cars.add(
                TrafficCar(
                    id = index,
                    spec = spec,
                    laneIndex = laneIndex,
                    distance = (lane.loopLength / max(1, density / lanes.size)) *
                        (index / lanes.size.coerceAtLeast(1)) +
                        TerrainNoise.hash01(index, laneIndex, seed) * 20f,
                    speedMs = lane.speedLimitKph / 3.6f * 0.6f,
                ),
            )
        }
    }

    fun update(dt: Float, playerPosition: Vec3, playerSpeedMs: Float) {
        if (lanes.isEmpty()) return
        lightTimer -= dt
        if (lightTimer <= 0f) {
            lightsGreen = !lightsGreen
            lightTimer = if (lightsGreen) 16f else 9f
        }
        nearbyCars = 0
        for (car in cars) {
            val lane = lanes[car.laneIndex]
            val limit = lane.speedLimitKph / 3.6f
            val pos = lane.pointAt(car.distance)
            val gap = closestCarAhead(car, lane)
            val desired = when {
                !lightsGreen && withinIntersection(pos) -> 0f
                gap < 6f -> 0f
                gap < 18f -> limit * 0.45f
                else -> limit
            }
            val accel = ((desired - car.speedMs) * 1.6f).coerceIn(-9f, 3.4f)
            car.speedMs = (car.speedMs + accel * dt).coerceIn(0f, limit)
            car.distance += car.speedMs * dt
            if (DrivingMath.distance2D(pos, playerPosition) < 30f) nearbyCars++
            if (playerSpeedMs > 30f && DrivingMath.distance2D(pos, playerPosition) < 6f) {
                // Player forced a gap: AI brakes hard to avoid the player.
                car.speedMs *= 0.6f
            }
        }
    }

    fun carsNear(player: Vec3, radius: Float): List<TrafficCar> = cars.filter {
        val lane = lanes[it.laneIndex]
        DrivingMath.distance2D(lane.pointAt(it.distance), player) <= radius
    }

    fun positionOf(car: TrafficCar): Vec3 = lanes[car.laneIndex].pointAt(car.distance)

    fun headingOf(car: TrafficCar): Float {
        val lane = lanes[car.laneIndex]
        val ahead = lane.pointAt(car.distance + 4f)
        val here = lane.pointAt(car.distance)
        return DrivingMath.headingTowards(here, ahead)
    }

    private fun closestCarAhead(car: TrafficCar, lane: RoadLane): Float {
        var closest = Float.MAX_VALUE
        for (other in cars) {
            if (other.id == car.id || other.laneIndex != car.laneIndex) continue
            var d = other.distance - car.distance
            if (d < 0f) d += lane.loopLength
            if (d in 0.001f..closest) closest = d
        }
        return closest
    }

    private fun withinIntersection(pos: Vec3): Boolean {
        // Intersections sit on a 40 m grid where the two ring roads cross.
        val gx = (pos.x / 40f).toInt().toFloat() * 40f
        val gz = (pos.z / 40f).toInt().toFloat() * 40f
        return abs(pos.x - gx) < 6f && abs(pos.z - gz) < 6f
    }
}

enum class MissionType(val displayName: String) {
    CHECKPOINT_RACE("Checkpoint Race"),
    TIME_TRIAL("Time Trial"),
    DELIVERY("Delivery"),
    DRIFT("Drift Challenge"),
    PARKING("Parking Mission"),
}

data class Mission(
    val id: String,
    val title: String,
    val type: MissionType,
    val checkpoints: List<Vec3>,
    val timeLimitSeconds: Float = 180f,
    val rewardCash: Int = 1_200,
    val rewardXp: Int = 120,
    val targetDriftScore: Float = 0f,
)

enum class MissionStatus { IDLE, RUNNING, COMPLETED, FAILED }

/** Runs one mission: gates in order, timer pressure, drift scoring, cash + XP rewards. */
class MissionRunner(val mission: Mission) {
    var status: MissionStatus = MissionStatus.IDLE
        private set
    var nextCheckpoint: Int = 0
        private set
    var elapsed: Float = 0f
        private set
    var driftScore: Float = 0f
        private set
    var rewardGranted: Int = 0
        private set
    var lastMessage: String = ""

    val progressLabel: String
        get() = when (status) {
            MissionStatus.IDLE -> "${mission.title} — press START"
            MissionStatus.COMPLETED -> "COMPLETE — +${mission.rewardCash} cash"
            MissionStatus.FAILED -> "FAILED — retry from the mission menu"
            MissionStatus.RUNNING -> {
                val gate = "%d/%d".format(nextCheckpoint, mission.checkpoints.size)
                val time = String.format("%.1fs", max(0f, mission.timeLimitSeconds - elapsed))
                val prefix = when (mission.type) {
                    MissionType.DRIFT -> "DRIFT %.0f / %.0f".format(driftScore, mission.targetDriftScore)
                    else -> "GATE $gate"
                }
                "$prefix · $time"
            }
        }

    fun start() {
        status = MissionStatus.RUNNING
        nextCheckpoint = 0
        elapsed = 0f
        driftScore = 0f
        rewardGranted = 0
        lastMessage = "Mission started: ${mission.title}"
    }

    /**
     * Advances the mission. Returns the cash reward the first time the mission completes (0 later).
     */
    fun update(dt: Float, position: Vec3, speedMs: Float, drifting: Boolean): Int {
        if (status != MissionStatus.RUNNING) return 0
        elapsed += dt
        if (mission.type == MissionType.DRIFT && drifting) driftScore += speedMs * dt * 2.4f
        if (elapsed > mission.timeLimitSeconds) {
            status = MissionStatus.FAILED
            lastMessage = "Out of time"
            return 0
        }
        if (mission.type == MissionType.DRIFT) {
            if (driftScore >= mission.targetDriftScore) return complete()
            return 0
        }
        val target = mission.checkpoints.getOrNull(nextCheckpoint)
        if (target != null && DrivingMath.distance2D(position, target) <= 9f) {
            nextCheckpoint++
            lastMessage = "Checkpoint ${nextCheckpoint}/${mission.checkpoints.size}"
            if (nextCheckpoint >= mission.checkpoints.size) return complete()
        }
        return 0
    }

    private fun complete(): Int {
        status = MissionStatus.COMPLETED
        lastMessage = "Mission complete: ${mission.title}"
        val reward = mission.rewardCash
        rewardGranted = reward
        return reward
    }
}

/** Garage / progression state with JSON persistence (cash, owned cars, paint, upgrades, missions). */
class GarageSystem(
    var cash: Int = 4_500,
    var xp: Int = 0,
) {
    val ownedVehicles: MutableSet<String> = linkedSetOf(VehicleSpec.starter().id)
    var activeVehicleId: String = VehicleSpec.starter().id
    var activePaintHex: String = VehicleSpec.starter().paintHex
    val upgrades: MutableMap<String, PerformanceUpgrade> = LinkedHashMap()
    val paints: MutableMap<String, String> = LinkedHashMap()
    val completedMissions: MutableSet<String> = linkedSetOf()
    var totalDistanceKm: Float = 0f

    fun vehicle(id: String): VehicleSpec = VehicleSpec.byId(id)

    fun upgradeFor(id: String): PerformanceUpgrade = upgrades.getOrPut(id) { PerformanceUpgrade() }

    fun paintFor(id: String): String = paints[id] ?: VehicleSpec.byId(id).paintHex

    fun owns(id: String): Boolean = id in ownedVehicles

    fun priceOf(id: String): Int = 2_500 + VehicleSpec.byId(id).vehicleClass.ordinal * 3_200

    fun purchase(id: String): Boolean {
        if (owns(id)) return false
        val price = priceOf(id)
        if (cash < price) return false
        cash -= price
        ownedVehicles.add(id)
        activeVehicleId = id
        activePaintHex = paintFor(id)
        return true
    }

    fun select(id: String): Boolean {
        if (!owns(id)) return false
        activeVehicleId = id
        activePaintHex = paintFor(id)
        return true
    }

    fun paint(id: String, hex: String) {
        paints[id] = hex
        if (id == activeVehicleId) activePaintHex = hex
    }

    fun upgrade(id: String, part: UpgradePart): Boolean {
        val current = upgradeFor(id)
        val cost = current.nextUpgradeCost()
        if (cash < cost) return false
        cash -= cost
        upgrades[id] = current.upgraded(part)
        return true
    }

    fun award(cashAmount: Int, xpAmount: Int, missionId: String? = null) {
        cash += cashAmount
        xp += xpAmount
        missionId?.let { completedMissions.add(it) }
    }

    fun level(): Int = 1 + xp / 500

    fun toJson(): String {
        val root = JsonValue.JObject()
            .put("version", 1)
            .put("cash", cash)
            .put("xp", xp)
            .put("activeVehicle", activeVehicleId)
            .put("activePaint", activePaintHex)
            .put("totalDistanceKm", totalDistanceKm.toDouble())
        val owned = JsonValue.JArray()
        ownedVehicles.forEach { owned.add(it) }
        root.put("owned", owned)
        val paintObj = JsonValue.JObject()
        paints.forEach { (k, v) -> paintObj.put(k, v) }
        root.put("paints", paintObj)
        val upgradeObj = JsonValue.JObject()
        upgrades.forEach { (id, u) ->
            upgradeObj.put(
                id,
                JsonValue.JObject()
                    .put("engine", u.engineLevel)
                    .put("brakes", u.brakeLevel)
                    .put("tyres", u.tyreLevel)
                    .put("suspension", u.suspensionLevel),
            )
        }
        root.put("upgrades", upgradeObj)
        val done = JsonValue.JArray()
        completedMissions.forEach { done.add(it) }
        root.put("completedMissions", done)
        return JsonCodec.stringify(root)
    }

    companion object {
        fun fromJson(text: String): GarageSystem {
            val root = JsonCodec.parseObject(text)
            val garage = GarageSystem(cash = root.int("cash", 4_500), xp = root.int("xp", 0))
            root.array("owned")?.items?.forEach { value ->
                (value as? JsonValue.JString)?.value?.let { garage.ownedVehicles.add(it) }
            }
            garage.activeVehicleId = root.string("activeVehicle", VehicleSpec.starter().id)
            garage.activePaintHex = root.string("activePaint", garage.paintFor(garage.activeVehicleId))
            garage.totalDistanceKm = root.float("totalDistanceKm", 0f)
            root.obj("paints")?.fields?.forEach { (id, value) ->
                (value as? JsonValue.JString)?.value?.let { garage.paints[id] = it }
            }
            root.obj("upgrades")?.fields?.forEach { (id, value) ->
                val obj = value as? JsonValue.JObject ?: return@forEach
                garage.upgrades[id] = PerformanceUpgrade(
                    engineLevel = obj.int("engine", 0),
                    brakeLevel = obj.int("brakes", 0),
                    tyreLevel = obj.int("tyres", 0),
                    suspensionLevel = obj.int("suspension", 0),
                )
            }
            root.array("completedMissions")?.items?.forEach { value ->
                (value as? JsonValue.JString)?.value?.let { garage.completedMissions.add(it) }
            }
            return garage
        }
    }
}

/**
 * The game itself: ties the vehicle simulation to the world clock, weather, traffic and missions and
 * produces the HUD. The runtime just feeds it input and draws the result, which keeps the whole game
 * loop unit-testable without a GL context.
 */
class DrivingSession(
    val garage: GarageSystem = GarageSystem(),
    val world: DrivingWorld? = null,
    val mission: Mission? = world?.missions?.firstOrNull(),
) {
    val spec: VehicleSpec get() = garage.vehicle(garage.activeVehicleId)
    val simulator: VehicleSimulator = VehicleSimulator(
        spec = spec,
        upgrade = garage.upgradeFor(garage.activeVehicleId),
        state = VehicleState(
            position = world?.spawnPoint ?: Vec3(0f, 0.4f, 0f),
            headingRad = world?.spawnHeadingRad ?: 0f,
            fuelLitres = spec.fuelCapacityLitres,
        ),
    )
    val dayNight: DayNightCycle = DayNightCycle(hour = world?.startHour ?: 8.5f)
    val weather: WeatherSystem = WeatherSystem(seed = world?.seed ?: 7)
    val traffic: TrafficSystem = TrafficSystem(world?.lanes ?: emptyList(), density = world?.trafficDensity ?: 12)
    val missionRunner: MissionRunner? = mission?.let { MissionRunner(it) }

    var currentSurface: SurfaceType = SurfaceType.ASPHALT
    var elapsedSeconds: Float = 0f
    var lastEvent: String = "Ready"

    fun startMission(): Boolean {
        val runner = missionRunner ?: return false
        runner.start()
        lastEvent = runner.lastMessage
        return true
    }

    /**
     * Advances the game by [dt].
     *
     * @param groundSurface surface under the wheels (the runtime maps it from the world layout);
     *   wet weather automatically upgrades it to [SurfaceType.WET_ASPHALT].
     */
    fun step(dt: Float, input: VehicleInput, groundSurface: SurfaceType = SurfaceType.ASPHALT) {
        elapsedSeconds += dt
        dayNight.advance(dt)
        weather.advance(dt)
        val state = simulator.state
        currentSurface = when {
            weather.wetness > 0.2f && groundSurface == SurfaceType.ASPHALT -> SurfaceType.WET_ASPHALT
            else -> groundSurface
        }
        simulator.step(dt, input, currentSurface, weather.wetness)
        traffic.update(dt, state.position, state.speedMs)
        garage.totalDistanceKm = simulator.state.odometerKm
        val runner = missionRunner
        if (runner != null) {
            val reward = runner.update(dt, state.position, state.speedMs, state.driftAngleRad > 0.08f)
            if (reward > 0) {
                garage.award(reward, mission?.rewardXp ?: 0, mission?.id)
                lastEvent = "Reward +\$$reward"
            }
        }
        // Physical bounds of the map keep the player inside the playable world.
        val half = world?.mapHalfExtent ?: Float.MAX_VALUE
        if (half != Float.MAX_VALUE) {
            state.position.x = state.position.x.coerceIn(-half, half)
            state.position.z = state.position.z.coerceIn(-half, half)
        }
        simulator.state.headlightsOn = dayNight.isNight || weather.visibilityM < 220f
    }

    /** Compact HUD block used by the in-game overlay. */
    fun hudText(): String {
        val s = simulator.state
        val gearText = when {
            s.gear < 0 -> "R"
            s.gear == 0 -> "N"
            else -> s.gear.toString()
        }
        val drs = if (s.driftAngleRad > 0.08f) " DRIFT" else ""
        val missionLine = missionRunner?.progressLabel ?: "Free Roam"
        val fuelPct = (s.fuelLitres / spec.fuelCapacityLitres * 100f).toInt().coerceIn(0, 100)
        val dmg = (s.damage * 100f).toInt()
        return buildString {
            appendLine("${s.speedKph.toInt()} km/h   GEAR $gearText   ${s.engineRpm.toInt()} rpm$drs")
            appendLine("FUEL $fuelPct%   DAMAGE $dmg%   ${dayNight.clockText()}  ${weather.kind.displayName}  ${weather.visibilityM.toInt()}m")
            appendLine("$missionLine   CASH \$${garage.cash}   LVL ${garage.level()}")
            if (lastEvent.isNotBlank()) append(lastEvent)
        }
    }
}

/** Static description of the open world: spawn, lanes, missions and map bounds. */
data class DrivingWorld(
    val name: String = "Crimson Dune",
    val seed: Int = 2026,
    val mapHalfExtent: Float = 900f,
    val spawnPoint: Vec3 = Vec3(0f, 0.4f, 0f),
    val spawnHeadingRad: Float = 0f,
    val startHour: Float = 8.5f,
    val trafficDensity: Int = 18,
    val lanes: List<RoadLane> = defaultLanes(),
    val missions: List<Mission> = defaultMissions(),
) {
    companion object {
        fun defaultLanes(): List<RoadLane> {
            val ring = (0 until 16).map { step ->
                val angle = step / 16f * Math.PI.toFloat() * 2f
                val radius = 240f
                Vec3(cos(angle) * radius, 0.05f, sin(angle) * radius)
            }
            val highway = listOf(
                Vec3(-600f, 0.05f, -80f),
                Vec3(-260f, 0.05f, -80f),
                Vec3(0f, 0.05f, -80f),
                Vec3(260f, 0.05f, -80f),
                Vec3(600f, 0.05f, -80f),
                Vec3(600f, 0.05f, -110f),
                Vec3(0f, 0.05f, -110f),
                Vec3(-600f, 0.05f, -110f),
            )
            val cityGrid = listOf(
                Vec3(-120f, 0.05f, 120f), Vec3(120f, 0.05f, 120f),
                Vec3(120f, 0.05f, 40f), Vec3(-120f, 0.05f, 40f),
            )
            return listOf(
                RoadLane("ring", ring, 90f),
                RoadLane("highway", highway, 130f),
                RoadLane("city", cityGrid, 55f),
            )
        }

        fun defaultMissions(): List<Mission> = listOf(
            Mission(
                id = "dune_sprint",
                title = "Dune Sprint",
                type = MissionType.CHECKPOINT_RACE,
                checkpoints = listOf(Vec3(140f, 0.5f, 0f), Vec3(240f, 0.5f, 120f), Vec3(120f, 0.5f, 240f), Vec3(0f, 0.5f, 120f)),
                timeLimitSeconds = 150f,
                rewardCash = 1_500,
                rewardXp = 150,
            ),
            Mission(
                id = "highway_run",
                title = "Highway Run",
                type = MissionType.TIME_TRIAL,
                checkpoints = listOf(Vec3(-400f, 0.5f, -95f), Vec3(0f, 0.5f, -95f), Vec3(400f, 0.5f, -95f)),
                timeLimitSeconds = 95f,
                rewardCash = 2_200,
                rewardXp = 220,
            ),
            Mission(
                id = "drift_arena",
                title = "Drift Arena",
                type = MissionType.DRIFT,
                checkpoints = emptyList(),
                timeLimitSeconds = 120f,
                rewardCash = 1_800,
                rewardXp = 180,
                targetDriftScore = 900f,
            ),
        )
    }
}
