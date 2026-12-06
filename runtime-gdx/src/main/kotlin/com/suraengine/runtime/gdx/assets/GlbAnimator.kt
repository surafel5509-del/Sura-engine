package com.suraengine.runtime.gdx.assets

import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.suraengine.core.assets.gltf.GlbAnimation
import com.suraengine.core.assets.gltf.GlbAnimationChannel

/**
 * Plays the animation clips that were imported from a GLB file.
 *
 * Channels are evaluated exactly as glTF 2.0 specifies (LINEAR with vector lerp / quaternion slerp,
 * STEP holds the previous key) and written onto the real libGDX nodes, so node-hierarchy animations
 * (wheels, doors, props, mech parts) play in the editor viewport, in Game mode and in exported builds.
 */
class GlbAnimationPlayer(private val built: GlbModelBuilder.BuiltGlbModel) {

    private val animations: List<GlbAnimation> = built.asset.animations
    var clipIndex: Int = if (animations.isNotEmpty()) 0 else -1
    var speed: Float = 1f
    var loop: Boolean = true
    var playing: Boolean = false
        private set
    var timeSeconds: Float = 0f
        private set

    val clipNames: List<String> get() = animations.map { it.displayName }
    val hasClips: Boolean get() = animations.isNotEmpty()
    val currentClip: GlbAnimation? get() = animations.getOrNull(clipIndex)

    fun play(index: Int = clipIndex) {
        if (animations.isEmpty()) return
        clipIndex = index.coerceIn(0, animations.size - 1)
        playing = true
    }

    fun play(name: String) {
        val index = animations.indexOfFirst { it.name == name || it.displayName == name }
        if (index >= 0) play(index)
    }

    fun pause() {
        playing = false
    }

    fun stop() {
        playing = false
        timeSeconds = 0f
    }

    fun seek(seconds: Float) {
        val clip = currentClip ?: return
        timeSeconds = seconds.coerceIn(0f, clip.durationSeconds)
    }

    /** Advances time and writes the resulting pose onto [instance]'s nodes. */
    fun update(deltaSeconds: Float, instance: ModelInstance) {
        val clip = currentClip
        if (clip == null) return
        if (playing) {
            timeSeconds += deltaSeconds * speed
            val duration = clip.durationSeconds
            if (duration > 0f && timeSeconds > duration) {
                timeSeconds = if (loop) timeSeconds % duration else duration
                if (!loop) playing = false
            }
        }
        applyPose(timeSeconds, clip, instance)
    }

    fun applyPose(seconds: Float, instance: ModelInstance) {
        val clip = currentClip ?: return
        applyPose(seconds, clip, instance)
    }

    private fun applyPose(seconds: Float, clip: GlbAnimation, instance: ModelInstance) {
        for (channel in clip.channels) {
            val nodeName = built.nodeNameById[channel.nodeIndex] ?: continue
            val node = instance.getNode(nodeName) ?: continue
            when (channel.path) {
                "translation" -> {
                    sampleVector(channel, seconds, 3)?.let {
                        node.translation.set(it[0], it[1], it[2])
                    }
                }
                "scale" -> {
                    sampleVector(channel, seconds, 3)?.let {
                        node.scale.set(it[0], it[1], it[2])
                    }
                }
                "rotation" -> {
                    sampleQuaternion(channel, seconds)?.let {
                        node.rotation.set(it.x, it.y, it.z, it.w)
                    }
                }
                // Morph target weights are imported; GPU morphing is a documented roadmap item.
            }
        }
        instance.calculateTransforms()
    }

    private fun locate(channel: GlbAnimationChannel, seconds: Float): Pair<Int, Float>? {
        val times = channel.times
        if (times.isEmpty()) return null
        if (seconds <= times[0]) return 0 to 0f
        if (seconds >= times[times.size - 1]) return (times.size - 1) to 0f
        var low = 0
        var high = times.size - 1
        while (low + 1 < high) {
            val mid = (low + high) / 2
            if (times[mid] <= seconds) low = mid else high = mid
        }
        val span = times[high] - times[low]
        val t = if (span <= 1e-6f) 0f else (seconds - times[low]) / span
        return low to t
    }

    private fun sampleVector(channel: GlbAnimationChannel, seconds: Float, components: Int): FloatArray? {
        val (index, t) = locate(channel, seconds) ?: return null
        val stride = channel.componentCount.coerceAtLeast(components)
        val base = index * stride
        if (base + components > channel.values.size) return null
        if (channel.interpolation == "STEP" || t <= 0f) {
            return FloatArray(components) { channel.values[base + it] }
        }
        val nextBase = (index + 1) * stride
        if (nextBase + components > channel.values.size) {
            return FloatArray(components) { channel.values[base + it] }
        }
        return FloatArray(components) { c ->
            val a = channel.values[base + c]
            val b = channel.values[nextBase + c]
            a + (b - a) * t
        }
    }

    private fun sampleQuaternion(channel: GlbAnimationChannel, seconds: Float): Quaternion? {
        val (index, t) = locate(channel, seconds) ?: return null
        val stride = channel.componentCount.coerceAtLeast(4)
        val base = index * stride
        if (base + 4 > channel.values.size) return null
        val a = Quaternion(
            channel.values[base],
            channel.values[base + 1],
            channel.values[base + 2],
            channel.values[base + 3],
        )
        if (channel.interpolation == "STEP" || t <= 0f) return a
        val nextBase = (index + 1) * stride
        if (nextBase + 4 > channel.values.size) return a
        val b = Quaternion(
            channel.values[nextBase],
            channel.values[nextBase + 1],
            channel.values[nextBase + 2],
            channel.values[nextBase + 3],
        )
        return a.slerp(b, t)
    }

    companion object {
        /** Convenience: full pose write followed by skinning, in one call. */
        fun updateAll(player: GlbAnimationPlayer?, skinner: CpuSkinner?, deltaSeconds: Float, instance: ModelInstance) {
            player?.update(deltaSeconds, instance)
            skinner?.update(instance)
        }
    }
}

/**
 * CPU linear-blend skinning.
 *
 * glTF skins store per-vertex joint indices/weights plus inverse bind matrices. For each frame we
 * build `jointMatrix = globalJointTransform * inverseBindMatrix`, blend up to four influences per
 * vertex and upload the deformed positions/normals back into the primitive's mesh. This produces
 * real skeletal deformation on every Android GPU (no custom vertex shader required), with a vertex
 * budget so huge characters can fall back to bind pose instead of stalling the frame.
 */
class CpuSkinner(
    private val built: GlbModelBuilder.BuiltGlbModel,
    private val maxVertices: Int = 40_000,
) {
    private val scratchVector = Vector3()
    private val working = HashMap<Int, FloatArray>()

    var active: Boolean = built.skinned.isNotEmpty()
    var lastSkinnedVertices: Int = 0
        private set

    fun update(instance: ModelInstance) {
        if (!active) return
        var skinnedVertices = 0
        built.skinned.forEachIndexed { skinIndex, skinned ->
            val vertexCount = skinned.baseVertices.size / skinned.layout.floatsPerVertex
            if (vertexCount > maxVertices) return@forEachIndexed
            if (skinned.layout.floatsPerVertex <= 0) return@forEachIndexed
            val jointsPerVertex = (skinned.joints.size / vertexCount).coerceAtLeast(1)
            val weightsPerVertex = (skinned.weights.size / vertexCount).coerceAtLeast(1)

            // Resolve the joint matrices for this skin.
            val matrices = Array(skinned.jointNodeIds.size) { Matrix4() }
            skinned.jointNodeIds.forEachIndexed { jointIndex, nodeId ->
                val nodeName = built.nodeNameById[nodeId]
                val node = nodeName?.let { instance.getNode(it) }
                val inverseBind = Matrix4()
                val base = jointIndex * 16
                if (base + 16 <= skinned.inverseBindMatrices.size) {
                    val m = skinned.inverseBindMatrices
                    inverseBind.set(floatArrayOf(
                        m[base], m[base + 1], m[base + 2], m[base + 3],
                        m[base + 4], m[base + 5], m[base + 6], m[base + 7],
                        m[base + 8], m[base + 9], m[base + 10], m[base + 11],
                        m[base + 12], m[base + 13], m[base + 14], m[base + 15],
                    ))
                } else {
                    inverseBind.idt()
                }
                matrices[jointIndex] = if (node != null) {
                    Matrix4(node.globalTransform).mul(inverseBind)
                } else {
                    inverseBind
                }
            }

            val cached = working[skinIndex]
            val target = if (cached == null || cached.size != skinned.baseVertices.size) {
                skinned.baseVertices.copyOf().also { working[skinIndex] = it }
            } else {
                skinned.baseVertices.copyInto(cached)
                cached
            }

            val layout = skinned.layout
            for (v in 0 until vertexCount) {
                val vBase = v * layout.floatsPerVertex
                val px = skinned.baseVertices[vBase + layout.positionOffset]
                val py = skinned.baseVertices[vBase + layout.positionOffset + 1]
                val pz = skinned.baseVertices[vBase + layout.positionOffset + 2]
                var outX = 0f
                var outY = 0f
                var outZ = 0f
                var nx = 0f
                var ny = 0f
                var nz = 0f
                var totalWeight = 0f
                for (i in 0 until 4) {
                    val jointSlot = skinned.joints.getOrNull(v * jointsPerVertex + i) ?: continue
                    val weight = skinned.weights.getOrNull(v * weightsPerVertex + i) ?: continue
                    if (weight <= 0.0001f) continue
                    val matrix = matrices.getOrNull(jointSlot) ?: continue
                    scratchVector.set(px, py, pz).mul(matrix)
                    outX += scratchVector.x * weight
                    outY += scratchVector.y * weight
                    outZ += scratchVector.z * weight
                    if (layout.normalOffset >= 0) {
                        scratchVector.set(
                            skinned.baseVertices[vBase + layout.normalOffset],
                            skinned.baseVertices[vBase + layout.normalOffset + 1],
                            skinned.baseVertices[vBase + layout.normalOffset + 2],
                        )
                        val rx = matrix.`val`[Matrix4.M00] * scratchVector.x + matrix.`val`[Matrix4.M01] * scratchVector.y + matrix.`val`[Matrix4.M02] * scratchVector.z
                        val ry = matrix.`val`[Matrix4.M10] * scratchVector.x + matrix.`val`[Matrix4.M11] * scratchVector.y + matrix.`val`[Matrix4.M12] * scratchVector.z
                        val rz = matrix.`val`[Matrix4.M20] * scratchVector.x + matrix.`val`[Matrix4.M21] * scratchVector.y + matrix.`val`[Matrix4.M22] * scratchVector.z
                        nx += rx * weight
                        ny += ry * weight
                        nz += rz * weight
                    }
                    totalWeight += weight
                }
                if (totalWeight <= 0.0001f) continue
                target[vBase + layout.positionOffset] = outX
                target[vBase + layout.positionOffset + 1] = outY
                target[vBase + layout.positionOffset + 2] = outZ
                if (layout.normalOffset >= 0) {
                    val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                    if (len > 1e-5f) {
                        target[vBase + layout.normalOffset] = nx / len
                        target[vBase + layout.normalOffset + 1] = ny / len
                        target[vBase + layout.normalOffset + 2] = nz / len
                    }
                }
            }

            skinned.mesh.setVertices(target, 0, target.size)
            skinnedVertices += vertexCount
        }
        lastSkinnedVertices = skinnedVertices
    }
}
