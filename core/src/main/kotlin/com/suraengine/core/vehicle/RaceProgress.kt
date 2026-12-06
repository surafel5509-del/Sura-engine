package com.suraengine.core.vehicle

import com.suraengine.core.scene.Scene
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Persists career progress for Apex Drift to `Assets/Save/race_progress.json` (atomic write through a
 * temp file). Missing or corrupt saves fall back to a fresh career instead of throwing, and the
 * failure is reported through [loadResult] so the UI can say so honestly.
 */
class RaceProgressStore(private val projectRoot: Path) {
    var loadResult: String? = null
        private set

    private val file: Path get() = projectRoot.resolve(FILE)

    fun load(): RaceProgress {
        if (!Files.exists(file)) {
            loadResult = null
            return RaceProgress()
        }
        return runCatching {
            val text = String(Files.readAllBytes(file), StandardCharsets.UTF_8)
            val json = JsonCodec.parseObject(text)
            RaceProgress(
                credits = json.int("credits", 2500),
                xp = json.int("xp", 0),
                bestLapMs = json.long("bestLapMs", 0L),
                bestTotalMs = json.long("bestTotalMs", 0L),
                racesFinished = json.int("racesFinished", 0),
                lapsDriven = json.int("lapsDriven", 0),
                driftScore = json.int("driftScore", 0),
            ).also { loadResult = "Loaded career save." }
        }.getOrElse { error ->
            loadResult = "Career save was unreadable (${error.message}); starting a new career."
            RaceProgress()
        }
    }

    fun save(progress: RaceProgress): Boolean = runCatching {
        Files.createDirectories(file.parent)
        val json = JsonValue.JObject()
            .put("version", 1)
            .put("credits", progress.credits)
            .put("xp", progress.xp)
            .put("bestLapMs", progress.bestLapMs)
            .put("bestTotalMs", progress.bestTotalMs)
            .put("racesFinished", progress.racesFinished)
            .put("lapsDriven", progress.lapsDriven)
            .put("driftScore", progress.driftScore)
        val tmp = projectRoot.resolve("$FILE.tmp")
        Files.write(tmp, JsonCodec.stringify(json).toByteArray(StandardCharsets.UTF_8))
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)

    companion object {
        const val FILE = "Assets/Save/race_progress.json"
    }
}

/**
 * Reads the circuit authored in the scene.
 *
 * Gates are ordinary scene objects whose names start with `Checkpoint_` or `StartFinish`, so the
 * track can be edited visually. They are sorted by their numeric suffix. If a scene has no gates the
 * bundled city circuit is used, and the caller is told through [source] (shown on the HUD) rather
 * than silently pretending the scene is authored.
 */
class TrackDefinitionReader(private val scene: Scene) {
    var source: String = "bundled city circuit"
        private set

    fun read(): RaceTrack {
        val gates = scene.objects.values
            .filter { scene.isActiveInHierarchy(it.id) }
            .mapNotNull { obj ->
                val name = obj.name
                val startFinish = name.equals("StartFinish", ignoreCase = true) ||
                    name.equals("Start_Finish", ignoreCase = true)
                val checkpoint = name.startsWith("Checkpoint_", ignoreCase = true)
                if (!startFinish && !checkpoint) return@mapNotNull null
                val index = if (startFinish) {
                    0
                } else {
                    name.substringAfterLast('_').toIntOrNull() ?: return@mapNotNull null
                }
                TrackGate(
                    index = index,
                    position = obj.transform.position.copyOf(),
                    radius = if (startFinish) 16f else 15f,
                    isStartFinish = startFinish,
                )
            }
            .sortedBy { it.index }
        if (gates.size < 3 || gates.first().index != 0) {
            source = "bundled city circuit (add StartFinish + Checkpoint_1..N objects to author your own)"
            return RaceTrack.cityCircuit()
        }
        val path = gates.sortedBy { it.index }.map { it.position }
        source = "scene gates (${gates.size - 1} checkpoints)"
        return RaceTrack(
            name = scene.name.ifBlank { "Apex Circuit" },
            widthMeters = 18f,
            path = path,
            gates = gates.sortedBy { it.index },
        )
    }
}
