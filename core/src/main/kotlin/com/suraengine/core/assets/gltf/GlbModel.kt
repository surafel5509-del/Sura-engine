package com.suraengine.core.assets.gltf

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * SURA STUDIO v4.1 — Khronos glTF 2.0 / GLB 3D asset model.
 *
 * This is the engine-neutral representation produced by [GlbReader] and consumed by the libGDX
 * runtime model builder, the import preview dialog, the material editor and the skeletal animation
 * player. It intentionally keeps every attribute the file contains (tangents, vertex colours,
 * joint indices/weights, morph targets, samplers, inverse bind matrices) so nothing is silently
 * thrown away before the user decides what to do with it.
 */

enum class GlbSeverity { INFO, WARNING, ERROR }

data class GlbDiagnostic(
    val severity: GlbSeverity,
    val code: String,
    val message: String,
) {
    fun format(): String = "[${severity.name}] $code — $message"
}

class GlbFormatException(message: String) : Exception(message)

// ---------------------------------------------------------------------------------------------
// Textures & materials
// ---------------------------------------------------------------------------------------------

data class GlbSampler(
    val magFilter: Int = 9729,
    val minFilter: Int = 9987,
    val wrapS: Int = 10497,
    val wrapT: Int = 10497,
) {
    companion object {
        /** glTF defaults: LINEAR mag, LINEAR_MIPMAP_LINEAR min, REPEAT both axes. */
        val DEFAULT = GlbSampler()
    }
}

data class GlbTextureRef(
    /** Index into the texture array (not the image array). */
    val textureIndex: Int,
    val imageIndex: Int,
    val sampler: GlbSampler = GlbSampler.DEFAULT,
    val texCoord: Int = 0,
    /** KHR_texture_transform (offset/scale/rotation) applied to UVs at build time. */
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val scaleU: Float = 1f,
    val scaleV: Float = 1f,
    val rotation: Float = 0f,
)

data class GlbImage(
    val index: Int,
    val name: String,
    val mimeType: String,
    /** Embedded bytes (bufferView) or decoded data URI. `null` when the image is external. */
    val bytes: ByteArray?,
    /** Original URI when the image lives outside the GLB (`.gltf` + external files). */
    val uri: String?,
) {
    val isEmbedded: Boolean get() = bytes != null
    val extension: String
        get() = when {
            mimeType.contains("jpeg") -> "jpg"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("ktx") -> "ktx"
            else -> "png"
        }
}

enum class GlbAlphaMode { OPAQUE, MASK, BLEND }

data class GlbMaterial(
    val index: Int,
    val name: String,
    val baseColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
    val baseColorTexture: GlbTextureRef? = null,
    val metallicFactor: Float = 1f,
    val roughnessFactor: Float = 1f,
    val metallicRoughnessTexture: GlbTextureRef? = null,
    val normalTexture: GlbTextureRef? = null,
    val normalScale: Float = 1f,
    val occlusionTexture: GlbTextureRef? = null,
    val occlusionStrength: Float = 1f,
    val emissiveTexture: GlbTextureRef? = null,
    val emissiveFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
    val emissiveStrength: Float = 1f,
    val alphaMode: GlbAlphaMode = GlbAlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val doubleSided: Boolean = false,
    val unlit: Boolean = false,
) {
    val displayName: String get() = name.ifBlank { "Material_$index" }
    val hasTransparency: Boolean get() = alphaMode != GlbAlphaMode.OPAQUE || baseColorFactor[3] < 0.999f
}

// ---------------------------------------------------------------------------------------------
// Geometry
// ---------------------------------------------------------------------------------------------

data class GlbMorphTarget(
    val positionDeltas: FloatArray? = null,
    val normalDeltas: FloatArray? = null,
    val tangentDeltas: FloatArray? = null,
)

data class GlbPrimitive(
    val positions: FloatArray,
    val normals: FloatArray? = null,
    val tangents: FloatArray? = null,
    val uvs: FloatArray? = null,
    val uvs2: FloatArray? = null,
    val colors: FloatArray? = null,
    val joints: IntArray? = null,
    val weights: FloatArray? = null,
    val indices: IntArray,
    val materialIndex: Int = -1,
    val mode: Int = 4,
    val morphTargets: List<GlbMorphTarget> = emptyList(),
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = if (indices.isEmpty()) vertexCount / 3 else indices.size / 3
}

data class GlbMesh(
    val index: Int,
    val name: String,
    val primitives: List<GlbPrimitive>,
) {
    val displayName: String get() = name.ifBlank { "Mesh_$index" }
}

// ---------------------------------------------------------------------------------------------
// Scene graph, skinning & animation
// ---------------------------------------------------------------------------------------------

data class GlbNode(
    val index: Int,
    val name: String,
    val translation: FloatArray = floatArrayOf(0f, 0f, 0f),
    /** Quaternion, xyzw — glTF's own order. */
    val rotation: FloatArray = floatArrayOf(0f, 0f, 0f, 1f),
    val scale: FloatArray = floatArrayOf(1f, 1f, 1f),
    val meshIndex: Int = -1,
    val skinIndex: Int = -1,
    val children: IntArray = IntArray(0),
    /** Initial morph target weights. */
    val weights: FloatArray = FloatArray(0),
) {
    val displayName: String get() = name.ifBlank { "Node_$index" }
}

data class GlbSkin(
    val index: Int,
    val name: String,
    val joints: IntArray,
    /** Column-major 16 floats per joint. Empty when the file omitted inverse bind matrices. */
    val inverseBindMatrices: FloatArray,
    val skeletonRoot: Int = -1,
) {
    val jointCount: Int get() = joints.size
}

data class GlbAnimationChannel(
    val nodeIndex: Int,
    /** "translation" | "rotation" | "scale" | "weights" */
    val path: String,
    val times: FloatArray,
    /** Flat output values: 3 or 4 components per key for TRS, morphCount per key for weights. */
    val values: FloatArray,
    val componentCount: Int,
    val interpolation: String = "LINEAR",
) {
    val keyCount: Int get() = times.size
}

data class GlbAnimation(
    val index: Int,
    val name: String,
    val channels: List<GlbAnimationChannel>,
) {
    val displayName: String get() = name.ifBlank { "Animation_$index" }
    val durationSeconds: Float get() = channels.maxOfOrNull { it.times.lastOrNull() ?: 0f } ?: 0f
    val keyCount: Int get() = channels.sumOf { it.keyCount }
}

data class GlbSceneInfo(val index: Int, val name: String, val rootNodes: IntArray)

// ---------------------------------------------------------------------------------------------
// Asset
// ---------------------------------------------------------------------------------------------

data class GlbAsset(
    val name: String,
    val generator: String,
    val gltfVersion: String,
    val nodes: List<GlbNode>,
    val meshes: List<GlbMesh>,
    val materials: List<GlbMaterial>,
    val images: List<GlbImage>,
    val skins: List<GlbSkin>,
    val animations: List<GlbAnimation>,
    val scenes: List<GlbSceneInfo>,
    val defaultScene: Int,
    val extensionsUsed: List<String>,
    val extensionsRequired: List<String>,
    val diagnostics: List<GlbDiagnostic>,
    val sourceBytes: Int,
) {
    val meshCount: Int get() = meshes.size
    val primitiveCount: Int get() = meshes.sumOf { it.primitives.size }
    val materialCount: Int get() = materials.size
    val textureCount: Int get() = images.size
    val vertexCount: Int get() = meshes.sumOf { m -> m.primitives.sumOf { it.vertexCount } }
    val triangleCount: Int get() = meshes.sumOf { m -> m.primitives.sumOf { it.triangleCount } }
    val boneCount: Int get() = skins.sumOf { it.jointCount }
    val animationCount: Int get() = animations.size
    val morphTargetCount: Int get() = meshes.sumOf { m -> m.primitives.sumOf { it.morphTargets.size } }
    val hasSkinning: Boolean get() = skins.isNotEmpty() && meshes.any { m -> m.primitives.any { it.joints != null } }
    val hasAnimations: Boolean get() = animations.isNotEmpty()
    val errorCount: Int get() = diagnostics.count { it.severity == GlbSeverity.ERROR }
    val warningCount: Int get() = diagnostics.count { it.severity == GlbSeverity.WARNING }

    val rootNodes: IntArray
        get() = scenes.getOrNull(defaultScene.coerceIn(0, (scenes.size - 1).coerceAtLeast(0)))?.rootNodes
            ?: nodes.filter { n -> nodes.none { it.children.contains(n.index) } }.map { it.index }.toIntArray()

    /** Stable content hash — used for caches and to detect re-imports of the same binary. */
    fun contentHash(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(sourceBytes.toString().toByteArray(StandardCharsets.UTF_8))
        digest.update(triangleCount.toString().toByteArray(StandardCharsets.UTF_8))
        digest.update(materialCount.toString().toByteArray(StandardCharsets.UTF_8))
        digest.update(animationCount.toString().toByteArray(StandardCharsets.UTF_8))
        digest.update(boneCount.toString().toByteArray(StandardCharsets.UTF_8))
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    /** Compact multi-line summary used by the import dialog and the console. */
    fun summary(): String = buildString {
        append("$meshCount meshes · $primitiveCount primitives · $materialCount materials\n")
        append("$textureCount textures · $vertexCount verts · $triangleCount tris\n")
        if (boneCount > 0) append("$boneCount bones · ${skins.size} skins\n")
        if (animationCount > 0) {
            append("$animationCount clips (")
            append(animations.joinToString(", ") { it.name.ifBlank { "clip_${it.index}" } })
            append(")\n")
        }
        if (morphTargetCount > 0) append("$morphTargetCount morph targets (data imported, GPU morphs planned)\n")
        append("${(sourceBytes / 1024.0).let { "%.1f".format(it) }} KB source")
    }
}
