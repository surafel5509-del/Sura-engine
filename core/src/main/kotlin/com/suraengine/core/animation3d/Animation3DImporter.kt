package com.suraengine.core.animation3d

import com.suraengine.core.assets.gltf.GlbAsset
import com.suraengine.core.assets.gltf.GlbDiagnostic
import com.suraengine.core.assets.gltf.GlbPrimitive
import com.suraengine.core.assets.gltf.GlbSeverity
import com.suraengine.core.math.Vec3
import kotlin.math.sqrt

/** Minimal column-major 4x4 matrix used for bone palettes (no libGDX dependency). */
object Mat4f {
    fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    fun fromTrs(t: Vec3, qx: Float, qy: Float, qz: Float, qw: Float, s: Vec3): FloatArray {
        val xx = qx * qx
        val yy = qy * qy
        val zz = qz * qz
        val xy = qx * qy
        val xz = qx * qz
        val yz = qy * qz
        val wx = qw * qx
        val wy = qw * qy
        val wz = qw * qz
        return floatArrayOf(
            (1f - 2f * (yy + zz)) * s.x, (2f * (xy + wz)) * s.x, (2f * (xz - wy)) * s.x, 0f,
            (2f * (xy - wz)) * s.y, (1f - 2f * (xx + zz)) * s.y, (2f * (yz + wx)) * s.y, 0f,
            (2f * (xz + wy)) * s.z, (2f * (yz - wx)) * s.z, (1f - 2f * (xx + yy)) * s.z, 0f,
            t.x, t.y, t.z, 1f,
        )
    }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += a[k * 4 + row] * b[col * 4 + k]
                out[col * 4 + row] = sum
            }
        }
        return out
    }

    fun transformPoint(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12],
        m[1] * x + m[5] * y + m[9] * z + m[13],
        m[2] * x + m[6] * y + m[10] * z + m[14],
    )

    /** Inverse of an affine matrix (rotation/uniform-or-not scale + translation). */
    fun invertAffine(m: FloatArray): FloatArray {
        val a = m[0]; val b = m[4]; val c = m[8]
        val d = m[1]; val e = m[5]; val f = m[9]
        val g = m[2]; val h = m[6]; val i = m[10]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-8f) return identity()
        val inv = 1f / det
        val r00 = (e * i - f * h) * inv
        val r01 = (c * h - b * i) * inv
        val r02 = (b * f - c * e) * inv
        val r10 = (f * g - d * i) * inv
        val r11 = (a * i - c * g) * inv
        val r12 = (c * d - a * f) * inv
        val r20 = (d * h - e * g) * inv
        val r21 = (b * g - a * h) * inv
        val r22 = (a * e - b * d) * inv
        val tx = m[12]
        val ty = m[13]
        val tz = m[14]
        return floatArrayOf(
            r00, r10, r20, 0f,
            r01, r11, r21, 0f,
            r02, r12, r22, 0f,
            -(r00 * tx + r01 * ty + r02 * tz),
            -(r10 * tx + r11 * ty + r12 * tz),
            -(r20 * tx + r21 * ty + r22 * tz),
            1f,
        )
    }
}

/**
 * Turns a [Pose3D] + [Skeleton3D] into world matrices and a skinning palette.
 *
 * Palette[i] = worldMatrix(bone i) * inverseBindMatrix(i) — exactly what a GPU shader expects in a
 * `mat4 u_bones[]` uniform, and what [CpuSkinner] uses to deform vertices on the CPU.
 */
class SkeletonPoseEvaluator(private val skeleton: Skeleton3D) {

    private val worldMatrices = Array(skeleton.boneCount) { Mat4f.identity() }
    private val palette = Array(skeleton.boneCount) { Mat4f.identity() }
    private val inverseBind: Array<FloatArray> = buildInverseBind()

    val boneCount: Int get() = skeleton.boneCount

    private fun buildInverseBind(): Array<FloatArray> {
        val supplied = skeleton.inverseBindMatrices
        if (supplied != null && supplied.size >= skeleton.boneCount * 16) {
            return Array(skeleton.boneCount) { bone -> supplied.copyOfRange(bone * 16, bone * 16 + 16) }
        }
        // No inverse bind matrices: derive them from the rest pose.
        val restWorld = Array(skeleton.boneCount) { Mat4f.identity() }
        for (index in skeleton.bones.indices) {
            val bone = skeleton.bones[index]
            val local = Mat4f.fromTrs(
                Vec3(bone.restTranslation[0], bone.restTranslation[1], bone.restTranslation[2]),
                bone.restRotation[0], bone.restRotation[1], bone.restRotation[2], bone.restRotation[3],
                Vec3(bone.restScale[0], bone.restScale[1], bone.restScale[2]),
            )
            restWorld[index] = if (bone.parentIndex >= 0) Mat4f.multiply(restWorld[bone.parentIndex], local) else local
        }
        return restWorld.map { Mat4f.invertAffine(it) }.toTypedArray()
    }

    /** Computes world + palette matrices for [pose] and returns the palette. */
    fun evaluate(pose: Pose3D, externalRootMatrix: FloatArray? = null): Array<FloatArray> {
        for (index in skeleton.bones.indices) {
            val bone = skeleton.bones[index]
            val node = pose.nodes[bone.name]
            val local = if (node == null) {
                Mat4f.fromTrs(
                    Vec3(bone.restTranslation[0], bone.restTranslation[1], bone.restTranslation[2]),
                    bone.restRotation[0], bone.restRotation[1], bone.restRotation[2], bone.restRotation[3],
                    Vec3(bone.restScale[0], bone.restScale[1], bone.restScale[2]),
                )
            } else {
                Mat4f.fromTrs(
                    node.translation,
                    node.rotationX, node.rotationY, node.rotationZ, node.rotationW,
                    node.scale,
                )
            }
            val parentWorld = if (bone.parentIndex >= 0) worldMatrices[bone.parentIndex] else externalRootMatrix
            worldMatrices[index] = if (parentWorld != null) Mat4f.multiply(parentWorld, local) else local
            palette[index] = Mat4f.multiply(worldMatrices[index], inverseBind[index])
        }
        return palette
    }

    fun worldMatrix(boneIndex: Int): FloatArray = worldMatrices[boneIndex]

    /** Skeleton-space head/tail positions of a bone for gizmo drawing (tail = child centroid). */
    fun boneHeadPosition(boneIndex: Int): Vec3 {
        val m = worldMatrices[boneIndex]
        return Vec3(m[12], m[13], m[14])
    }
}

/** CPU skinning result for one primitive (parallel arrays, drop-in for a vertex buffer). */
class SkinnedMesh3D(
    val positions: FloatArray,
    val normals: FloatArray?,
    val vertexCount: Int,
)

/** CPU skinning: deforms a glTF primitive with a bone palette. */
object CpuSkinner {

    fun skin(primitive: GlbPrimitive, palette: Array<FloatArray>, jointsPerVertex: Int = 4): SkinnedMesh3D {
        val joints = primitive.joints ?: return SkinnedMesh3D(primitive.positions.copyOf(), primitive.normals?.copyOf(), primitive.vertexCount)
        val weights = primitive.weights ?: return SkinnedMesh3D(primitive.positions.copyOf(), primitive.normals?.copyOf(), primitive.vertexCount)
        val count = primitive.vertexCount
        val outPositions = FloatArray(count * 3)
        val outNormals = primitive.normals?.copyOf()
        val used = minOf(jointsPerVertex, if (count == 0) 0 else weights.size / count)
        for (v in 0 until count) {
            val x = primitive.positions[v * 3]
            val y = primitive.positions[v * 3 + 1]
            val z = primitive.positions[v * 3 + 2]
            var px = 0f
            var py = 0f
            var pz = 0f
            var nx = 0f
            var ny = 0f
            var nz = 0f
            var totalWeight = 0f
            for (j in 0 until used) {
                val weight = weights[v * jointsPerVertex + j]
                if (weight <= 0f) continue
                val boneIndex = joints[v * jointsPerVertex + j]
                val matrix = palette.getOrNull(boneIndex) ?: continue
                val p = Mat4f.transformPoint(matrix, x, y, z)
                px += p[0] * weight; py += p[1] * weight; pz += p[2] * weight
                if (primitive.normals != null) {
                    val ox = primitive.normals[v * 3]
                    val oy = primitive.normals[v * 3 + 1]
                    val oz = primitive.normals[v * 3 + 2]
                    // Rotation-only transform for normals.
                    nx += (matrix[0] * ox + matrix[4] * oy + matrix[8] * oz) * weight
                    ny += (matrix[1] * ox + matrix[5] * oy + matrix[9] * oz) * weight
                    nz += (matrix[2] * ox + matrix[6] * oy + matrix[10] * oz) * weight
                }
                totalWeight += weight
            }
            if (totalWeight <= 0f) {
                outPositions[v * 3] = x
                outPositions[v * 3 + 1] = y
                outPositions[v * 3 + 2] = z
            } else {
                outPositions[v * 3] = px / totalWeight
                outPositions[v * 3 + 1] = py / totalWeight
                outPositions[v * 3 + 2] = pz / totalWeight
            }
            if (outNormals != null) {
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > 1e-5f) {
                    outNormals[v * 3] = nx / len
                    outNormals[v * 3 + 1] = ny / len
                    outNormals[v * 3 + 2] = nz / len
                }
            }
        }
        return SkinnedMesh3D(outPositions, outNormals, count)
    }
}

/** Report produced by an animation import. Never silently drops data. */
data class AnimationImportReport(
    val sourceName: String,
    val clipCount: Int,
    val skeletonBoneCount: Int,
    val channelsImported: Int,
    val channelsDropped: Int,
    val morphChannelsImported: Int,
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
) {
    val ok: Boolean get() = errors.isEmpty() && clipCount > 0

    fun toDiagnostics(): List<GlbDiagnostic> = warnings.map { GlbDiagnostic(GlbSeverity.WARNING, "ANIM_IMPORT_WARNING", it) } +
        errors.map { GlbDiagnostic(GlbSeverity.ERROR, "ANIM_IMPORT_ERROR", it) }

    fun summary(): String = buildString {
        append(sourceName)
        append(": ")
        append(clipCount)
        append(" clip(s), ")
        append(skeletonBoneCount)
        append(" bone(s), ")
        append(channelsImported)
        append(" channel(s)")
        if (channelsDropped > 0) append(", $channelsDropped dropped")
        if (morphChannelsImported > 0) append(", $morphChannelsImported morph channel(s)")
        if (warnings.isNotEmpty()) append(", ${warnings.size} warning(s)")
        if (errors.isNotEmpty()) append(", ${errors.size} error(s)")
    }
}

/** Result of importing a whole glTF/GLB asset's animation data. */
data class AnimationImportResult(
    val clips: List<AnimationClip3D>,
    val skeleton: Skeleton3D?,
    val report: AnimationImportReport,
)

/**
 * Converts glTF animations into engine [AnimationClip3D]s and a [Skeleton3D].
 *
 * Rules kept intentionally explicit (so nothing is silently lost):
 * - TRS channels bind by node name; unknown paths (e.g. `weights`) become morph channels.
 * - CUBICSPLINE keeps its (inTangent, value, outTangent) triples so sampling stays Hermite.
 * - Animation names can collide across files → caller picks a prefix via [namePrefix].
 */
object Animation3DImporter {

    fun import(asset: GlbAsset, namePrefix: String = ""): AnimationImportResult {
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()

        val skeleton = buildSkeleton(asset, warnings)
        val clips = mutableListOf<AnimationClip3D>()
        var channelsImported = 0
        var channelsDropped = 0
        var morphImported = 0

        for (animation in asset.animations) {
            val channels = mutableListOf<NodeChannel3D>()
            val morphChannels = mutableListOf<MorphChannel3D>()
            for (channel in animation.channels) {
                val node = asset.nodes.getOrNull(channel.nodeIndex)
                if (node == null) {
                    channelsDropped++
                    warnings += "${animation.displayName}: channel targets missing node #${channel.nodeIndex}"
                    continue
                }
                val path = ChannelPath3D.fromGltf(channel.path)
                if (path == null) {
                    if (channel.path.equals("weights", ignoreCase = true)) {
                        morphChannels += MorphChannel3D(
                            nodeName = node.displayName,
                            times = channel.times,
                            values = channel.values,
                            morphCount = channel.componentCount,
                        )
                        morphImported++
                    } else {
                        channelsDropped++
                        warnings += "${animation.displayName}: unsupported channel path '${channel.path}' on ${node.displayName}"
                    }
                    continue
                }
                val interp = when (channel.interpolation.uppercase()) {
                    "STEP" -> InterpMode3D.STEP
                    "CUBICSPLINE" -> InterpMode3D.CUBICSPLINE
                    else -> InterpMode3D.LINEAR
                }
                val stride = if (interp == InterpMode3D.CUBICSPLINE) channel.componentCount * 3 else channel.componentCount
                val expected = channel.times.size * stride
                val values = channel.values
                if (values.size < expected) {
                    channelsDropped++
                    warnings += "${animation.displayName}: ${node.displayName}/${channel.path} has ${values.size} values, expected $expected"
                    continue
                }
                if (channel.times.isEmpty()) {
                    channelsDropped++
                    continue
                }
                channels += NodeChannel3D(
                    nodeName = node.displayName,
                    path = path,
                    times = channel.times.copyOf(),
                    values = values.copyOf(),
                    interpolation = interp,
                )
                channelsImported++
            }
            val duration = animation.durationSeconds
            if (duration <= 0f) {
                warnings += "${animation.displayName}: zero-length clip skipped"
                continue
            }
            val name = (namePrefix + animation.displayName).ifBlank { "Clip_${animation.index}" }
            clips += AnimationClip3D(
                name = name,
                durationSeconds = duration,
                loop = true,
                channels = channels,
                morphChannels = morphChannels,
                source = if (namePrefix.isNotBlank()) namePrefix.removeSuffix("_") else "gltf",
            )
        }

        if (asset.skins.isEmpty() && clips.isNotEmpty()) {
            warnings += "Asset has animations but no skin; clips animate plain nodes (transform animation)."
        }
        if (clips.isEmpty() && asset.animations.isNotEmpty()) {
            errors += "Animations were present but none could be converted."
        }

        val report = AnimationImportReport(
            sourceName = asset.name,
            clipCount = clips.size,
            skeletonBoneCount = skeleton?.boneCount ?: 0,
            channelsImported = channelsImported,
            channelsDropped = channelsDropped,
            morphChannelsImported = morphImported,
            warnings = warnings,
            errors = errors,
        )
        return AnimationImportResult(clips, skeleton, report)
    }

    /**
     * Builds the engine skeleton from the file's skin (joint list + inverse bind matrices), falling
     * back to every node with a mesh/skin parent when the asset has no skin.
     */
    fun buildSkeleton(asset: GlbAsset, warnings: MutableList<String> = mutableListOf()): Skeleton3D? {
        val skin = asset.skins.firstOrNull()
        if (skin != null && skin.joints.isNotEmpty()) {
            val jointToBone = HashMap<Int, Int>()
            skin.joints.forEachIndexed { index, joint -> jointToBone[joint] = index }
            val bones = skin.joints.mapIndexed { boneIndex, nodeIndex ->
                val node = asset.nodes.getOrNull(nodeIndex)
                val parentBone = findParentBoneIndex(asset, nodeIndex) { jointToBone[it] }
                val name = node?.displayName ?: "Joint_$nodeIndex"
                if (node == null) warnings += "Skin references missing node #$nodeIndex"
                Bone3D(
                    name = name,
                    parentIndex = parentBone,
                    restTranslation = node?.translation?.copyOf() ?: floatArrayOf(0f, 0f, 0f),
                    restRotation = node?.rotation?.copyOf() ?: floatArrayOf(0f, 0f, 0f, 1f),
                    restScale = node?.scale?.copyOf() ?: floatArrayOf(1f, 1f, 1f),
                )
            }
            val ibm = if (skin.inverseBindMatrices.size == bones.size * 16) skin.inverseBindMatrices else null
            if (ibm == null && bones.isNotEmpty()) {
                warnings += "Skin '${skin.name}' has no inverse bind matrices; using the rest pose instead."
            }
            return Skeleton3D(name = skin.name.ifBlank { asset.name }, bones = bones, inverseBindMatrices = ibm)
        }

        // Transform-only animation: use the animated node hierarchy as the "skeleton".
        val animatedNodes = asset.animations.flatMap { animation -> animation.channels.map { it.nodeIndex } }.toSet()
        if (animatedNodes.isEmpty()) return null
        val included = LinkedHashSet<Int>()
        for (index in animatedNodes.sorted()) {
            var current = index
            var guard = 0
            while (current >= 0 && guard++ < asset.nodes.size) {
                included += current
                current = asset.nodes.indexOfFirst { it.children.contains(current) }
            }
        }
        val ordered = included.filter { it in asset.nodes.indices }.sorted()
        val localIndex = HashMap<Int, Int>()
        ordered.forEachIndexed { local, node -> localIndex[node] = local }
        val bones = ordered.map { nodeIndex ->
            val node = asset.nodes[nodeIndex]
            val parentNode = asset.nodes.indexOfFirst { it.children.contains(nodeIndex) }
            Bone3D(
                name = node.displayName,
                parentIndex = localIndex[parentNode] ?: -1,
                restTranslation = node.translation.copyOf(),
                restRotation = node.rotation.copyOf(),
                restScale = node.scale.copyOf(),
            )
        }
        return Skeleton3D(name = asset.name, bones = bones)
    }

    private fun findParentBoneIndex(asset: GlbAsset, nodeIndex: Int, jointToBone: (Int) -> Int?): Int {
        var current = nodeIndex
        var guard = 0
        while (guard++ < asset.nodes.size) {
            val parent = asset.nodes.indexOfFirst { it.children.contains(current) }
            if (parent < 0) return -1
            val bone = jointToBone(parent)
            if (bone != null) return bone
            current = parent
        }
        return -1
    }
}
