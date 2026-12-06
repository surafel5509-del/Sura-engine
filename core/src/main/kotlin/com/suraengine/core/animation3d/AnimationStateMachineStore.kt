package com.suraengine.core.animation3d

import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads and writes animation state machines as project assets.
 *
 * File format (`Assets/Animations3D/<name>.states.json`):
 * ```
 * {
 *   "format": "sura-anim3d-states", "schemaVersion": 1, "default": "idle",
 *   "states": [{"name":"idle","clip":"Hero/Idle","speed":1.0,"loop":true}],
 *   "transitions": [{"from":"idle","to":"walk","duration":0.2,"parameter":"speed","min":0.15}],
 *   "parameters": [{"name":"speed","default":0}]
 * }
 * ```
 * Clips are referenced by name and resolved against the library the caller supplies; a missing clip
 * is reported (never silently replaced) so a broken machine is visible instead of freezing the rig.
 */
object AnimationStateMachineStore {

    const val FORMAT = "sura-anim3d-states"
    const val SCHEMA = 1
    const val FILE_SUFFIX = ".states.json"

    data class LoadResult(
        val machine: AnimationStateMachine?,
        val warnings: List<String> = emptyList(),
    )

    fun load(file: Path?, clips: List<AnimationClip3D>): AnimationStateMachine? =
        loadReport(file, clips).machine

    fun loadReport(file: Path?, clips: List<AnimationClip3D>): LoadResult {
        if (file == null || !Files.exists(file)) {
            return LoadResult(null, listOf("State machine file not found: ${file?.fileName}"))
        }
        val root = runCatching {
            JsonCodec.parseObject(String(Files.readAllBytes(file), Charsets.UTF_8))
        }.getOrElse { ex -> return LoadResult(null, listOf("State machine is not valid JSON: ${ex.message}")) }

        val warnings = mutableListOf<String>()
        val byName = clips.associateBy { it.name }
        val states = root.array("states")?.items?.mapNotNull { value ->
            val obj = value as? JsonValue.JObject ?: return@mapNotNull null
            val stateName = obj.string("name").ifBlank { return@mapNotNull null }
            val clipName = obj.string("clip", stateName)
            val clip = byName[clipName] ?: byName.values.firstOrNull {
                it.name.equals(clipName, ignoreCase = true) ||
                    it.name.substringAfterLast('_').equals(clipName.substringAfterLast('_'), ignoreCase = true)
            }
            if (clip == null) {
                warnings += "State '$stateName' references missing clip '$clipName'"
                return@mapNotNull null
            }
            AnimationState3D(
                name = stateName,
                clip = clip,
                speed = obj.float("speed", 1f).coerceAtLeast(0f),
                loop = obj.bool("loop", clip.loop),
                startOffset = obj.float("startOffset", 0f),
            )
        } ?: emptyList()

        if (states.isEmpty()) {
            return LoadResult(null, warnings + "State machine has no usable states")
        }

        val transitions = root.array("transitions")?.items?.mapNotNull { value ->
            val obj = value as? JsonValue.JObject ?: return@mapNotNull null
            val from = obj.string("from")
            val to = obj.string("to")
            if (from.isBlank() || to.isBlank()) return@mapNotNull null
            if (states.none { it.name == from } || states.none { it.name == to }) {
                warnings += "Transition $from → $to references an unknown state"
                return@mapNotNull null
            }
            AnimationTransition3D(
                from = from,
                to = to,
                duration = obj.float("duration", 0.2f),
                parameter = obj.nullableString("parameter")?.takeIf { it.isNotBlank() },
                minValue = obj.float("min", Float.NEGATIVE_INFINITY),
                maxValue = obj.float("max", Float.MAX_VALUE),
                hasExitTime = obj.bool("hasExitTime", false),
                exitTime = obj.float("exitTime", 0.85f),
            )
        } ?: emptyList()

        val defaultState = root.string("default").takeIf { name -> states.any { it.name == name } }
            ?: states.first().name
        val machine = AnimationStateMachine(states, transitions, defaultState)
        root.array("parameters")?.items?.forEach { value ->
            val obj = value as? JsonValue.JObject ?: return@forEach
            val name = obj.string("name")
            if (name.isNotBlank()) machine.setParameter(name, obj.float("default", 0f))
        }
        return LoadResult(machine, warnings)
    }

    fun save(file: Path, machine: AnimationStateMachine) {
        val root = toJson(machine)
        Files.createDirectories(file.parent)
        Files.write(file, JsonCodec.stringify(root, pretty = true).toByteArray(Charsets.UTF_8))
    }

    fun toJson(machine: AnimationStateMachine): JsonValue.JObject {
        val stateArray = JsonValue.JArray()
        for (state in machine.states) {
            stateArray.add(
                JsonValue.JObject()
                    .put("name", state.name)
                    .put("clip", state.clip.name)
                    .put("speed", state.speed)
                    .put("loop", state.loop)
                    .put("startOffset", state.startOffset),
            )
        }
        val transitionArray = JsonValue.JArray()
        for (transition in machine.transitions) {
            val obj = JsonValue.JObject()
                .put("from", transition.from)
                .put("to", transition.to)
                .put("duration", transition.duration)
            transition.parameter?.let { obj.put("parameter", it) }
            if (transition.minValue != Float.NEGATIVE_INFINITY) obj.put("min", transition.minValue)
            if (transition.maxValue != Float.MAX_VALUE) obj.put("max", transition.maxValue)
            if (transition.hasExitTime) {
                obj.put("hasExitTime", true)
                obj.put("exitTime", transition.exitTime)
            }
            transitionArray.add(obj)
        }
        val parameterArray = JsonValue.JArray()
        for ((name, value) in machine.parameters) {
            parameterArray.add(JsonValue.JObject().put("name", name).put("default", value))
        }
        return JsonValue.JObject()
            .put("format", FORMAT)
            .put("schemaVersion", SCHEMA)
            .put("default", machine.defaultStateName)
            .put("states", stateArray)
            .put("transitions", transitionArray)
            .put("parameters", parameterArray)
    }
}
