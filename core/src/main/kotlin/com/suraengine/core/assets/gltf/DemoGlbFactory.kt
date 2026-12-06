package com.suraengine.core.assets.gltf

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates a small, valid, **rigged and animated** GLB (glTF 2.0 binary) used by the bundled demo
 * project templates.
 *
 * Shipping a generated asset instead of a binary blob in the repository has three benefits:
 *  - the demo exercises the real import pipeline (nodes → skeleton → clips → `.suraanim3d.json`),
 *  - the file is deterministic, so tests can assert on exact bone/clip counts,
 *  - nothing is hidden: the geometry, hierarchy and keyframes are readable Kotlin.
 *
 * The rig is a box robot: `Root → Torso/Head/Arm_L_Pivot → Arm_L`, `Arm_R_Pivot → Arm_R`, with two
 * node-transform clips (`Idle`, `Wave`) that rotate the shoulder pivots.
 */
object DemoGlbFactory {

    const val FILE_NAME = "warden_robot.glb"
    const val MODEL_NAME = "warden_robot"

    /** Node names, in the order they are written. */
    val NODE_NAMES = listOf("Root", "Torso", "Head", "Arm_L_Pivot", "Arm_R_Pivot", "Arm_L", "Arm_R")

    /** Clip names in the order they are written. */
    val CLIP_NAMES = listOf("Idle", "Wave")

    fun buildBytes(): ByteArray {
        val geometry = boxGeometry()
        val positions = geometry.first
        val normals = geometry.second
        val indices = geometry.third

        val idle = clipKeys(cycle = listOf(0f, 0.55f, -0.55f, 0f), times = floatArrayOf(0f, 0.7f, 1.4f, 2.1f))
        val wave = clipKeys(cycle = listOf(0f, 1.9f, 0.2f, 1.9f, 0f), times = floatArrayOf(0f, 0.4f, 0.8f, 1.2f, 1.6f))

        // ---- Binary buffer -----------------------------------------------------------------
        val bin = BinaryBuilder()
        val positionView = bin.addFloats(positions)
        val normalView = bin.addFloats(normals)
        val indexView = bin.addShorts(indices)

        val idleTimesView = bin.addFloats(idle.times)
        val idleArmLView = bin.addFloats(idle.armLeftQuats)
        val idleArmRView = bin.addFloats(idle.armRightQuats)
        val idleHeadView = bin.addFloats(idle.headQuats)

        val waveTimesView = bin.addFloats(wave.times)
        val waveArmLView = bin.addFloats(wave.armLeftQuats)
        val waveArmRView = bin.addFloats(wave.armRightQuats)
        val waveHeadView = bin.addFloats(wave.headQuats)

        val json = buildString {
            append("{")
            append("\"asset\":{\"version\":\"2.0\",\"generator\":\"SURA Engine DemoGlbFactory\"},")
            append("\"scene\":0,")
            append("\"scenes\":[{\"name\":\"WardenScene\",\"nodes\":[0]}],")
            append("\"nodes\":[")
            append("{\"name\":\"Root\",\"children\":[1,2,3,4]},")
            append("{\"name\":\"Torso\",\"mesh\":0,\"translation\":[0,1.0,0],\"scale\":[0.52,0.78,0.32]},")
            append("{\"name\":\"Head\",\"mesh\":0,\"translation\":[0,1.72,0],\"scale\":[0.34,0.34,0.34]},")
            append("{\"name\":\"Arm_L_Pivot\",\"translation\":[-0.62,1.5,0],\"children\":[5]},")
            append("{\"name\":\"Arm_R_Pivot\",\"translation\":[0.62,1.5,0],\"children\":[6]},")
            append("{\"name\":\"Arm_L\",\"mesh\":0,\"translation\":[0,-0.26,0],\"scale\":[0.16,0.52,0.16]},")
            append("{\"name\":\"Arm_R\",\"mesh\":0,\"translation\":[0,-0.26,0],\"scale\":[0.16,0.52,0.16]}")
            append("],")
            append("\"meshes\":[{\"name\":\"BoxMesh\",\"primitives\":[{")
            append("\"attributes\":{\"POSITION\":0,\"NORMAL\":1},")
            append("\"indices\":2,\"material\":0,\"mode\":4}]}],")
            append("\"materials\":[{\"name\":\"Bronze\",\"pbrMetallicRoughness\":{")
            append("\"baseColorFactor\":[0.82,0.55,0.22,1.0],\"metallicFactor\":0.35,\"roughnessFactor\":0.55}}],")
            append("\"accessors\":[")
            append("{\"bufferView\":$positionView,\"componentType\":5126,\"count\":${positions.size / 3},\"type\":\"VEC3\",")
            append("\"min\":[-0.5,-0.5,-0.5],\"max\":[0.5,0.5,0.5]},")
            append("{\"bufferView\":$normalView,\"componentType\":5126,\"count\":${normals.size / 3},\"type\":\"VEC3\"},")
            append("{\"bufferView\":$indexView,\"componentType\":5123,\"count\":${indices.size},\"type\":\"SCALAR\"},")
            append("{\"bufferView\":$idleTimesView,\"componentType\":5126,\"count\":${idle.times.size},\"type\":\"SCALAR\",")
            append("\"min\":[0.0],\"max\":[${idle.times.last()}]},")
            append("{\"bufferView\":$idleArmLView,\"componentType\":5126,\"count\":${idle.times.size},\"type\":\"VEC4\"},")
            append("{\"bufferView\":$idleArmRView,\"componentType\":5126,\"count\":${idle.times.size},\"type\":\"VEC4\"},")
            append("{\"bufferView\":$idleHeadView,\"componentType\":5126,\"count\":${idle.times.size},\"type\":\"VEC4\"},")
            append("{\"bufferView\":$waveTimesView,\"componentType\":5126,\"count\":${wave.times.size},\"type\":\"SCALAR\",")
            append("\"min\":[0.0],\"max\":[${wave.times.last()}]},")
            append("{\"bufferView\":$waveArmLView,\"componentType\":5126,\"count\":${wave.times.size},\"type\":\"VEC4\"},")
            append("{\"bufferView\":$waveArmRView,\"componentType\":5126,\"count\":${wave.times.size},\"type\":\"VEC4\"},")
            append("{\"bufferView\":$waveHeadView,\"componentType\":5126,\"count\":${wave.times.size},\"type\":\"VEC4\"}")
            append("],")
            append("\"bufferViews\":[")
            append("{\"buffer\":0,\"byteOffset\":0,\"byteLength\":${positions.size * 4},\"target\":34962},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(normalView)},\"byteLength\":${normals.size * 4},\"target\":34962},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(indexView)},\"byteLength\":${indices.size * 2},\"target\":34963},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(idleTimesView)},\"byteLength\":${idle.times.size * 4}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(idleArmLView)},\"byteLength\":${idle.times.size * 16}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(idleArmRView)},\"byteLength\":${idle.times.size * 16}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(idleHeadView)},\"byteLength\":${idle.times.size * 16}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(waveTimesView)},\"byteLength\":${wave.times.size * 4}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(waveArmLView)},\"byteLength\":${wave.times.size * 16}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(waveArmRView)},\"byteLength\":${wave.times.size * 16}},")
            append("{\"buffer\":0,\"byteOffset\":${bin.offsetOf(waveHeadView)},\"byteLength\":${wave.times.size * 16}}")
            append("],")
            append("\"buffers\":[{\"byteLength\":${bin.size}}],")
            append("\"animations\":[")
            append("{\"name\":\"Idle\",\"channels\":[")
            append("{\"sampler\":0,\"target\":{\"node\":3,\"path\":\"rotation\"}},")
            append("{\"sampler\":1,\"target\":{\"node\":4,\"path\":\"rotation\"}},")
            append("{\"sampler\":2,\"target\":{\"node\":2,\"path\":\"rotation\"}}")
            append("],\"samplers\":[")
            append("{\"input\":3,\"output\":4,\"interpolation\":\"LINEAR\"},")
            append("{\"input\":3,\"output\":5,\"interpolation\":\"LINEAR\"},")
            append("{\"input\":3,\"output\":6,\"interpolation\":\"LINEAR\"}]},")
            append("{\"name\":\"Wave\",\"channels\":[")
            append("{\"sampler\":0,\"target\":{\"node\":3,\"path\":\"rotation\"}},")
            append("{\"sampler\":1,\"target\":{\"node\":4,\"path\":\"rotation\"}},")
            append("{\"sampler\":2,\"target\":{\"node\":2,\"path\":\"rotation\"}}")
            append("],\"samplers\":[")
            append("{\"input\":7,\"output\":8,\"interpolation\":\"LINEAR\"},")
            append("{\"input\":7,\"output\":9,\"interpolation\":\"LINEAR\"},")
            append("{\"input\":7,\"output\":10,\"interpolation\":\"LINEAR\"}]}")
            append("]")
            append("}")
        }

        return packGlb(json, bin.toByteArray())
    }

    // ---- helpers ------------------------------------------------------------------------------

    private data class ClipKeys(
        val times: FloatArray,
        val armLeftQuats: FloatArray,
        val armRightQuats: FloatArray,
        val headQuats: FloatArray,
    )

    /** Builds mirrored Z-axis shoulder rotations plus a small head sway. */
    private fun clipKeys(cycle: List<Float>, times: FloatArray): ClipKeys {
        val armLeft = FloatArray(times.size * 4)
        val armRight = FloatArray(times.size * 4)
        val head = FloatArray(times.size * 4)
        cycle.forEachIndexed { index, angle ->
            // Arm_L swings forward (+Z rotation), Arm_R mirrors it.
            quatZ(angle, armLeft, index * 4)
            quatZ(-angle * 0.85f, armRight, index * 4)
            quatX(angle * 0.08f, head, index * 4)
        }
        return ClipKeys(times, armLeft, armRight, head)
    }

    private fun quatZ(angle: Float, out: FloatArray, offset: Int) {
        out[offset] = 0f
        out[offset + 1] = 0f
        out[offset + 2] = sin(angle / 2f)
        out[offset + 3] = cos(angle / 2f)
    }

    private fun quatX(angle: Float, out: FloatArray, offset: Int) {
        out[offset] = sin(angle / 2f)
        out[offset + 1] = 0f
        out[offset + 2] = 0f
        out[offset + 3] = cos(angle / 2f)
    }

    private fun boxGeometry(): Triple<FloatArray, FloatArray, ShortArray> {
        val faces: List<Pair<FloatArray, FloatArray>> = listOf(
            // normal, then 4 corners (counter-clockwise seen from outside)
            Pair(floatArrayOf(0f, 0f, 1f), floatArrayOf(-0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f)),
            Pair(floatArrayOf(0f, 0f, -1f), floatArrayOf(0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f)),
            Pair(floatArrayOf(1f, 0f, 0f), floatArrayOf(0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f)),
            Pair(floatArrayOf(-1f, 0f, 0f), floatArrayOf(-0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f)),
            Pair(floatArrayOf(0f, 1f, 0f), floatArrayOf(-0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f)),
            Pair(floatArrayOf(0f, -1f, 0f), floatArrayOf(-0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f)),
        )
        val positions = FloatArray(24 * 3)
        val normals = FloatArray(24 * 3)
        val indices = ShortArray(36)
        faces.forEachIndexed { face, (normal, corners) ->
            for (v in 0 until 4) {
                val p = (face * 4 + v) * 3
                positions[p] = corners[v * 3]
                positions[p + 1] = corners[v * 3 + 1]
                positions[p + 2] = corners[v * 3 + 2]
                normals[p] = normal[0]
                normals[p + 1] = normal[1]
                normals[p + 2] = normal[2]
            }
            val base = face * 4
            val i = face * 6
            indices[i] = (base).toShort()
            indices[i + 1] = (base + 1).toShort()
            indices[i + 2] = (base + 2).toShort()
            indices[i + 3] = (base).toShort()
            indices[i + 4] = (base + 2).toShort()
            indices[i + 5] = (base + 3).toShort()
        }
        return Triple(positions, normals, indices)
    }

    private class BinaryBuilder {
        private val buffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        private val offsets = mutableMapOf<String, Int>()
        private var counter = 0

        val size: Int get() = buffer.position()

        fun addFloats(values: FloatArray): String {
            val key = "view${counter++}"
            offsets[key] = buffer.position()
            align(4)
            offsets[key] = buffer.position()
            values.forEach { buffer.putFloat(it) }
            return key
        }

        fun addShorts(values: ShortArray): String {
            val key = "view${counter++}"
            align(2)
            offsets[key] = buffer.position()
            values.forEach { buffer.putShort(it) }
            return key
        }

        fun offsetOf(key: String): Int = offsets[key] ?: 0

        fun toByteArray(): ByteArray {
            align(4)
            val out = ByteArray(buffer.position())
            buffer.flip()
            buffer.get(out)
            return out
        }

        private fun align(alignment: Int) {
            while (buffer.position() % alignment != 0) buffer.put(0)
        }
    }

    private fun packGlb(json: String, bin: ByteArray): ByteArray {
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPadded = (jsonBytes.size + 3) / 4 * 4
        val binPadded = (bin.size + 3) / 4 * 4
        val total = 12 + 8 + jsonPadded + 8 + binPadded
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67) // "glTF"
        out.putInt(2)
        out.putInt(total)
        out.putInt(jsonPadded)
        out.putInt(0x4E4F534A) // "JSON"
        out.put(jsonBytes)
        repeat(jsonPadded - jsonBytes.size) { out.put(' '.code.toByte()) }
        out.putInt(binPadded)
        out.putInt(0x004E4942) // "BIN"
        out.put(bin)
        repeat(binPadded - bin.size) { out.put(0) }
        return out.array()
    }
}
