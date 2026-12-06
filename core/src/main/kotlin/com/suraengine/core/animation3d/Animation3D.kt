package com.suraengine.core.animation3d

import com.suraengine.core.math.Vec3
import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import kotlin.math.max
import kotlin.math.sqrt

/** Interpolation used between two keys of a skeletal channel. */
enum class InterpMode3D { STEP, LINEAR, CUBICSPLINE }

/** TRS channel paths (morph weights are carried by [MorphChannel3D]). */
enum class ChannelPath3D(val gltfName: String) {
    TRANSLATION("translation"),
    ROTATION("rotation"),
    SCALE("scale"),
    ;

    companion object {
        fun fromGltf(name: String): ChannelPath3D? = when (name.lowercase()) {
            "translation" -> TRANSLATION
            "rotation" -> ROTATION
            "scale" -> SCALE
            else -> null
        }
    }
}

/** A single TRS animation channel bound to a node name. */
data class NodeChannel3D(
    val nodeName: String,
    val path: ChannelPath3D,
    val times: FloatArray,
    /** Flat key values: 3 per key for TRS, 4 for rotation quaternions. */
    val values: FloatArray,
    val interpolation: InterpMode3D = InterpMode3D.LINEAR,
) {
    val components: Int get() = if (path == ChannelPath3D.ROTATION) 4 else 3
    val keyCount: Int get() = times.size
    val duration: Float get() = times.lastOrNull() ?: 0f

    init {
        require(values.size >= times.size * components) {
            "Channel $nodeName/${path.name} has ${values.size} values for ${times.size} keys"
        }
    }

    /** Samples the channel at [time] into [out] (length 3 or 4). */
    fun sample(time: Float, out: FloatArray) {
        if (times.isEmpty()) return
        val clamped = time.coerceIn(times.first(), times.last())
        if (times.size == 1 || clamped <= times.first()) {
            copyKey(0, out)
            return
        }
        var index = 0
        while (index < times.size - 2 && times[index + 1] < clamped) index++
        val t0 = times[index]
        val t1 = times[index + 1]
        val span = (t1 - t0).coerceAtLeast(0.00001f)
        val alpha = ((clamped - t0) / span).coerceIn(0f, 1f)
        when (interpolation) {
            InterpMode3D.STEP -> copyKey(index, out)
            InterpMode3D.LINEAR -> {
                for (c in 0 until components) {
                    val a = values[index * components + c]
                    val b = values[(index + 1) * components + c]
                    out[c] = a + (b - a) * alpha
                }
                if (path == ChannelPath3D.ROTATION) normalizeQuat(out)
            }
            InterpMode3D.CUBICSPLINE -> {
                // glTF stores (inTangent, value, outTangent) per key. Hermite interpolation.
                val stride = components * 3
                val base0 = index * stride + components
                val base1 = (index + 1) * stride + components
                val dt = span
                val a2 = alpha * alpha
                val a3 = a2 * alpha
                val h00 = 2f * a3 - 3f * a2 + 1f
                val h10 = a3 - 2f * a2 + alpha
                val h01 = -2f * a3 + 3f * a2
                val h11 = a3 - a2
                for (c in 0 until components) {
                    val v0 = values[base0 + c]
                    val v1 = values[base1 + c]
                    // Out-tangent of the first key, in-tangent of the second (glTF layout).
                    val m0 = values[base0 + components + c] * dt
                    val m1 = values[base1 - components + c] * dt
                    out[c] = h00 * v0 + h10 * m0 + h01 * v1 + h11 * m1
                }
                if (path == ChannelPath3D.ROTATION) normalizeQuat(out)
            }
        }
    }

    private fun copyKey(index: Int, out: FloatArray) {
        for (c in 0 until components) out[c] = values[index * components + c]
    }

    private fun normalizeQuat(q: FloatArray) {
        val len = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        if (len < 0.00001f) {
            q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f
        } else {
            for (i in 0..3) q[i] /= len
        }
    }
}

/** Morph-target weights channel (index = morph target). */
data class MorphChannel3D(
    val nodeName: String,
    val times: FloatArray,
    val values: FloatArray,
    val morphCount: Int,
)

/** Events fired at a given time, useful for footstep/impact/audio hooks. */
data class AnimationEvent3D(val time: Float, val name: String)

/** Immutable sampled pose of one node. */
data class NodePose(
    var translation: Vec3 = Vec3.ZERO,
    var rotationX: Float = 0f,
    var rotationY: Float = 0f,
    var rotationZ: Float = 0f,
    var rotationW: Float = 1f,
    var scale: Vec3 = Vec3(1f, 1f, 1f),
) {
    fun copyOf(): NodePose = NodePose(
        translation = translation.copyOf(),
        rotationX = rotationX,
        rotationY = rotationY,
        rotationZ = rotationZ,
        rotationW = rotationW,
        scale = scale.copyOf(),
    )

    fun setQuat(x: Float, y: Float, z: Float, w: Float) {
        rotationX = x; rotationY = y; rotationZ = z; rotationW = w
    }
}

/** A full skeletal pose: node name → local TRS. */
class Pose3D(val nodes: MutableMap<String, NodePose> = LinkedHashMap()) {
    fun node(name: String): NodePose = nodes.getOrPut(name) { NodePose() }

    fun copyOf(): Pose3D = Pose3D(nodes.mapValues { it.value.copyOf() }.toMutableMap())

    fun names(): Set<String> = nodes.keys
}

/**
 * A 3D skeletal animation clip: node TRS channels, morph channels, events and root-motion data.
 *
 * Clips are pure data (no libGDX types) so they can be authored in the editor, imported from glTF,
 * blended at runtime and unit tested headless.
 */
data class AnimationClip3D(
    val name: String,
    val durationSeconds: Float,
    val loop: Boolean = true,
    val channels: List<NodeChannel3D> = emptyList(),
    val morphChannels: List<MorphChannel3D> = emptyList(),
    val events: List<AnimationEvent3D> = emptyList(),
    val rootMotionTrack: Boolean = false,
    val source: String = "authored",
) {
    val trackNodeNames: Set<String> get() = channels.map { it.nodeName }.toSet()
    val keyCount: Int get() = channels.sumOf { it.keyCount }

    /** Samples this clip into [into] (created when null) and returns it. */
    fun sample(timeSeconds: Float, into: Pose3D = Pose3D()): Pose3D {
        val t = clampTime(timeSeconds)
        val buffer = FloatArray(4)
        for (channel in channels) {
            channel.sample(t, buffer)
            val pose = into.node(channel.nodeName)
            when (channel.path) {
                ChannelPath3D.TRANSLATION -> pose.translation = Vec3(buffer[0], buffer[1], buffer[2])
                ChannelPath3D.SCALE -> pose.scale = Vec3(buffer[0], buffer[1], buffer[2])
                ChannelPath3D.ROTATION -> pose.setQuat(buffer[0], buffer[1], buffer[2], buffer[3])
            }
        }
        return into
    }

    fun clampTime(timeSeconds: Float): Float = when {
        durationSeconds <= 0f -> 0f
        loop -> ((timeSeconds % durationSeconds) + durationSeconds) % durationSeconds
        else -> timeSeconds.coerceIn(0f, durationSeconds)
    }

    fun eventsBetween(from: Float, to: Float): List<AnimationEvent3D> {
        if (events.isEmpty()) return emptyList()
        val a = clampTime(from)
        val b = clampTime(to)
        return if (a <= b) events.filter { it.time > a && it.time <= b }
        else events.filter { it.time > a || it.time <= b }
    }

    fun toJson(): JsonValue.JObject {
        val channelArray = JsonValue.JArray()
        channels.forEach { channel ->
            val times = JsonValue.JArray()
            channel.times.forEach { times.add(it) }
            val values = JsonValue.JArray()
            channel.values.forEach { values.add(it) }
            channelArray.add(
                JsonValue.JObject()
                    .put("node", channel.nodeName)
                    .put("path", channel.path.name)
                    .put("interpolation", channel.interpolation.name)
                    .put("times", times)
                    .put("values", values),
            )
        }
        val eventArray = JsonValue.JArray()
        events.forEach { event ->
            eventArray.add(JsonValue.JObject().put("time", event.time).put("name", event.name))
        }
        return JsonValue.JObject()
            .put("format", FORMAT)
            .put("schemaVersion", SCHEMA)
            .put("name", name)
            .put("duration", durationSeconds)
            .put("loop", loop)
            .put("rootMotion", rootMotionTrack)
            .put("source", source)
            .put("channels", channelArray)
            .put("events", eventArray)
    }

    fun toJsonString(pretty: Boolean = true): String = JsonCodec.stringify(toJson(), pretty)

    companion object {
        const val FORMAT = "sura-anim3d"
        const val SCHEMA = 1
        const val FILE_SUFFIX = ".suraanim3d.json"

        fun fromJson(root: JsonValue.JObject): AnimationClip3D {
            val channels = root.array("channels")?.items?.mapNotNull { value ->
                val obj = value as? JsonValue.JObject ?: return@mapNotNull null
                val path = ChannelPath3D.entries.firstOrNull { it.name == obj.string("path") } ?: return@mapNotNull null
                val interp = InterpMode3D.entries.firstOrNull { it.name == obj.string("interpolation") } ?: InterpMode3D.LINEAR
                val times = obj.array("times")?.items
                    ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                    ?.toFloatArray() ?: return@mapNotNull null
                val values = obj.array("values")?.items
                    ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                    ?.toFloatArray() ?: return@mapNotNull null
                val node = obj.string("node")
                if (node.isBlank() || times.isEmpty()) return@mapNotNull null
                runCatching { NodeChannel3D(node, path, times, values, interp) }.getOrNull()
            } ?: emptyList()
            val events = root.array("events")?.items?.mapNotNull { value ->
                val obj = value as? JsonValue.JObject ?: return@mapNotNull null
                AnimationEvent3D(obj.float("time"), obj.string("name"))
            } ?: emptyList()
            return AnimationClip3D(
                name = root.string("name", "Clip"),
                durationSeconds = root.float("duration", channels.maxOfOrNull { it.duration } ?: 0f),
                loop = root.bool("loop", true),
                channels = channels,
                events = events,
                rootMotionTrack = root.bool("rootMotion", false),
                source = root.string("source", "file"),
            )
        }

        fun fromJsonString(text: String): AnimationClip3D = fromJson(JsonCodec.parseObject(text))
    }
}

/** Blending helpers for poses (cross-fade, additive layering, masks). */
object Pose3DBlender {

    /** Linear/most-short-path blend between two poses; missing nodes fall back to [a]. */
    fun blend(a: Pose3D, b: Pose3D, t: Float): Pose3D {
        val alpha = t.coerceIn(0f, 1f)
        val out = a.copyOf()
        for ((name, pb) in b.nodes) {
            val pa = out.nodes[name] ?: NodePose()
            val blended = NodePose()
            val qa = floatArrayOf(pa.rotationX, pa.rotationY, pa.rotationZ, pa.rotationW)
            val qb = floatArrayOf(pb.rotationX, pb.rotationY, pb.rotationZ, pb.rotationW)
            var dot = qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3]
            if (dot < 0f) {
                dot = -dot
                for (i in 0..3) qb[i] = -qb[i]
            }
            val q = FloatArray(4)
            for (i in 0..3) q[i] = qa[i] + (qb[i] - qa[i]) * alpha
            val len = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]).coerceAtLeast(0.00001f)
            blended.translation = lerp(pa.translation, pb.translation, alpha)
            blended.setQuat(q[0] / len, q[1] / len, q[2] / len, q[3] / len)
            blended.scale = lerp(pa.scale, pb.scale, alpha)
            out.nodes[name] = blended
        }
        return out
    }

    /** Adds [layer] on top of [base] where [weight] > 0 (rotation deltas, translation offsets). */
    fun additive(base: Pose3D, layer: Pose3D, weight: Float): Pose3D {
        val w = weight.coerceIn(0f, 1f)
        if (w <= 0f) return base
        val out = base.copyOf()
        for ((name, pl) in layer.nodes) {
            val pb = out.nodes[name] ?: NodePose()
            val qa = floatArrayOf(pb.rotationX, pb.rotationY, pb.rotationZ, pb.rotationW)
            val qb = floatArrayOf(pl.rotationX, pl.rotationY, pl.rotationZ, pl.rotationW)
            // Delta = inverse(base) * layer, scaled by weight.
            val inv = floatArrayOf(-qa[0], -qa[1], -qa[2], qa[3])
            val delta = quatMul(inv, qb)
            val scaled = slerpToIdentity(delta, w)
            val finalQ = quatMul(qa, scaled)
            pb.setQuat(finalQ[0], finalQ[1], finalQ[2], finalQ[3])
            pb.translation = Vec3(
                pb.translation.x + pl.translation.x * w,
                pb.translation.y + pl.translation.y * w,
                pb.translation.z + pl.translation.z * w,
            )
            out.nodes[name] = pb
        }
        return out
    }

    /** Restricts [source] to the given node names (bone masks for upper-body layers). */
    fun mask(source: Pose3D, allowed: Set<String>): Pose3D {
        val out = Pose3D()
        for ((name, pose) in source.nodes) {
            if (name in allowed) out.nodes[name] = pose.copyOf()
        }
        return out
    }

    private fun lerp(a: Vec3, b: Vec3, t: Float): Vec3 = Vec3(
        a.x + (b.x - a.x) * t,
        a.y + (b.y - a.y) * t,
        a.z + (b.z - a.z) * t,
    )

    private fun quatMul(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
    )

    private fun slerpToIdentity(q: FloatArray, t: Float): FloatArray {
        // Shortest-path slerp between identity (0,0,0,1) and q, scaled by t.
        var x = q[0]
        var y = q[1]
        var z = q[2]
        var w = q[3]
        if (w < 0f) {
            x = -x; y = -y; z = -z; w = -w
        }
        val cosHalf = w.coerceIn(-1f, 1f)
        val angle = kotlin.math.acos(cosHalf)
        val sinHalf = sqrt(max(0f, 1f - cosHalf * cosHalf))
        if (sinHalf < 0.0001f) return floatArrayOf(0f, 0f, 0f, 1f)
        val tAngle = angle * t
        val s0 = kotlin.math.sin(angle - tAngle) / sinHalf
        val s1 = kotlin.math.sin(tAngle) / sinHalf
        return floatArrayOf(x * s1, y * s1, z * s1, s0 + s1 * w)
    }
}

/** Root-motion extraction: converts a hip/root translation channel into movement deltas. */
object RootMotion3D {

    /**
     * Extracts the horizontal displacement of [rootNode] between two times, useful to move the
     * character capsule while the clip itself is played in place (or not).
     */
    fun delta(clip: AnimationClip3D, rootNode: String, fromSeconds: Float, toSeconds: Float): Vec3 {
        val channel = clip.channels.firstOrNull {
            it.nodeName == rootNode && it.path == ChannelPath3D.TRANSLATION
        } ?: return Vec3.ZERO
        // Clamp (never wrap) so displacement over a full looping clip stays meaningful.
        val a = FloatArray(3)
        val b = FloatArray(3)
        channel.sample(fromSeconds.coerceIn(0f, clip.durationSeconds), a)
        channel.sample(toSeconds.coerceIn(0f, clip.durationSeconds), b)
        return Vec3(b[0] - a[0], 0f, b[2] - a[2])
    }

    /** Total distance travelled by the root over the clip. */
    fun totalDistance(clip: AnimationClip3D, rootNode: String): Float {
        val d = delta(clip, rootNode, 0f, clip.durationSeconds)
        return sqrt(d.x * d.x + d.z * d.z)
    }
}
