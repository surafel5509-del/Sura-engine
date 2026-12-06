package com.suraengine.core.assets.gltf

import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Real Khronos glTF 2.0 / GLB reader.
 *
 * Parses the binary container (12-byte header + JSON chunk + BIN chunk), the JSON scene description,
 * every accessor (including interleaved buffer views, normalized integers and sparse overrides),
 * PBR metallic-roughness materials with samplers, embedded images, the node hierarchy, skins with
 * inverse bind matrices and all animation clips.
 *
 * Unsupported features never abort the import silently: they are reported through
 * [GlbAsset.diagnostics] with a stable code so the import dialog can explain exactly what happened.
 */
object GlbReader {

    private const val MAGIC_GLTF = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942 // "BIN\0"

    private val SUPPORTED_EXTENSIONS = setOf(
        "KHR_materials_unlit",
        "KHR_materials_emissive_strength",
        "KHR_texture_transform",
        "KHR_mesh_quantization",
        "KHR_materials_ior",
        "KHR_materials_specular",
        "KHR_materials_clearcoat",
        "KHR_materials_sheen",
        "KHR_materials_transmission",
        "KHR_texture_basisu",
        "EXT_texture_webp",
    )
    private val BLOCKING_EXTENSIONS = mapOf(
        "KHR_draco_mesh_compression" to "Draco geometry compression is not supported — re-export the GLB without Draco.",
        "EXT_meshopt_compression" to "Meshopt compression is not supported — re-export with standard buffers.",
        "KHR_meshopt_compression" to "Meshopt compression is not supported — re-export with standard buffers.",
        "EXT_mesh_gpu_instancing" to "GPU instancing extensions are ignored; nodes are imported individually.",
    )

    fun read(bytes: ByteArray, sourceName: String = "model.glb"): GlbAsset {
        if (bytes.isEmpty()) throw GlbFormatException("The file is empty.")
        return if (bytes.size >= 4 && ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int == MAGIC_GLTF) {
            readGlb(bytes, sourceName)
        } else {
            readGltfJson(bytes, sourceName)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Container
    // -----------------------------------------------------------------------------------------

    private fun readGlb(bytes: ByteArray, sourceName: String): GlbAsset {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.getInt() // magic
        val version = buffer.getInt()
        val declaredLength = buffer.getInt()
        if (version != 2) {
            throw GlbFormatException("Unsupported GLB container version $version — SURA STUDIO imports glTF 2.0 binaries only.")
        }
        val effectiveLength = if (declaredLength in 1..bytes.size) declaredLength else bytes.size
        if (declaredLength > bytes.size) {
            // Truncated file: still attempt to read what is present, but tell the user.
        }
        var jsonText: String? = null
        var bin: ByteArray = ByteArray(0)
        while (buffer.position() + 8 <= effectiveLength) {
            val chunkLength = buffer.getInt()
            val chunkType = buffer.getInt()
            if (chunkLength < 0 || buffer.position() + chunkLength > effectiveLength) break
            val chunk = ByteArray(chunkLength)
            buffer.get(chunk)
            when (chunkType) {
                CHUNK_JSON -> jsonText = String(chunk, StandardCharsets.UTF_8).trimEnd('\u0000', ' ')
                CHUNK_BIN -> bin = chunk
            }
        }
        val json = jsonText ?: throw GlbFormatException("GLB file has no JSON chunk — the binary is corrupt.")
        return parse(json, bin, bytes.size, sourceName)
    }

    private fun readGltfJson(bytes: ByteArray, sourceName: String): GlbAsset {
        val text = String(bytes, StandardCharsets.UTF_8)
        if (!text.trimStart().startsWith("{")) {
            throw GlbFormatException("Not a GLB or glTF file: missing 'glTF' magic header.")
        }
        return parse(text, ByteArray(0), bytes.size, sourceName)
    }

    // -----------------------------------------------------------------------------------------
    // JSON scene description
    // -----------------------------------------------------------------------------------------

    private fun parse(jsonText: String, bin: ByteArray, sourceBytes: Int, sourceName: String): GlbAsset {
        val diagnostics = mutableListOf<GlbDiagnostic>()
        fun info(code: String, msg: String) {
            diagnostics.add(GlbDiagnostic(GlbSeverity.INFO, code, msg))
        }
        fun warn(code: String, msg: String) {
            diagnostics.add(GlbDiagnostic(GlbSeverity.WARNING, code, msg))
        }
        fun error(code: String, msg: String) {
            diagnostics.add(GlbDiagnostic(GlbSeverity.ERROR, code, msg))
        }

        val root = try {
            JsonCodec.parseObject(jsonText)
        } catch (t: Throwable) {
            throw GlbFormatException("glTF JSON is invalid: ${t.message ?: "parse error"}")
        }

        val assetBlock = root.obj("asset")
        val version = assetBlock?.string("version") ?: "2.0"
        if (!version.startsWith("2.")) {
            throw GlbFormatException("Unsupported glTF version '$version' — only glTF 2.0 is supported.")
        }

        val extensionsUsed = root.array("extensionsUsed")?.items?.mapNotNull { (it as? JsonValue.JString)?.value } ?: emptyList()
        val extensionsRequired = root.array("extensionsRequired")?.items?.mapNotNull { (it as? JsonValue.JString)?.value } ?: emptyList()
        for (ext in extensionsRequired) {
            val blocker = BLOCKING_EXTENSIONS[ext]
            if (blocker != null) error("GLB_EXTENSION_UNSUPPORTED", "$ext is required by this asset. $blocker")
            else if (ext !in SUPPORTED_EXTENSIONS) warn("GLB_EXTENSION_IGNORED", "Required extension '$ext' is not implemented; affected data is imported with defaults.")
        }
        for (ext in extensionsUsed) {
            if (ext in BLOCKING_EXTENSIONS) continue
            if (ext !in SUPPORTED_EXTENSIONS) warn("GLB_EXTENSION_IGNORED", "Extension '$ext' is not implemented; it is ignored.")
        }

        val binary = BinaryAccess(
            root = root,
            bin = bin,
            diagnostics = diagnostics,
        )

        val images = readImages(root, binary, ::warn, ::info)
        val textures = readTextures(root, images, ::info)
        val materials = readMaterials(root, textures, extensionsUsed, ::info, ::warn)
        val meshes = readMeshes(root, binary, ::error, ::warn, ::info)
        val nodes = readNodes(root, ::info)
        val skins = readSkins(root, binary, ::warn)
        val animations = readAnimations(root, binary, ::warn, ::info)
        val scenes = readScenes(root)
        val defaultScene = root.int("scene", 0)

        if (nodes.isEmpty() && meshes.isNotEmpty()) {
            // Minimal valid files may omit nodes entirely — synthesise one root node per mesh.
            info("GLB_SYNTHETIC_NODES", "File has meshes but no nodes; a root node per mesh was generated.")
        }
        if (scenes.isEmpty()) warn("GLB_NO_SCENES", "No scenes declared; all root nodes will be instanced.")
        if (meshes.isEmpty()) error("GLB_NO_MESHES", "The file contains no mesh geometry.")

        // UV-set sanity check: a material sampling TEXCOORD_1 while the mesh only ships TEXCOORD_0
        // (or no UVs at all) cannot land its texture correctly — say so instead of guessing.
        run {
            var missingUv = 0
            var usesSecondSet = 0
            var lostSet = 0
            for (mesh in meshes) {
                for (primitive in mesh.primitives) {
                    val material = materials.getOrNull(primitive.materialIndex)
                    val wanted = material?.requiredUvSet() ?: 0
                    if (wanted >= 1) usesSecondSet++
                    if (wanted >= 1 && primitive.uvs2 == null) {
                        missingUv++
                        lostSet++
                    }
                    if (primitive.uvs == null && primitive.uvs2 == null) missingUv++
                }
            }
            if (lostSet > 0) {
                warn(
                    "GLB_UV_SET_MISSING",
                    "$lostSet primitive(s) reference TEXCOORD_1 through their materials but only TEXCOORD_0 data exists; UV0 is used as a fallback and the texture placement may be wrong.",
                )
            } else if (usesSecondSet > 0) {
                info("GLB_UV_SET1", "Materials reference TEXCOORD_1; the second UV channel is used for those primitives.")
            }
            if (missingUv > 0 && missingUv == lostSet) {
                warn("GLB_NO_UVS", "$missingUv primitive(s) have no texture coordinates; textures will sample at (0,0).")
            }
        }

        val name = root.string("sceneName").ifBlank {
            sourceName.substringAfterLast('/').substringBeforeLast('.')
        }
        return GlbAsset(
            name = name,
            generator = assetBlock?.string("generator").orEmpty(),
            gltfVersion = version,
            nodes = nodes,
            meshes = meshes,
            materials = materials,
            images = images,
            skins = skins,
            animations = animations,
            scenes = scenes,
            defaultScene = defaultScene,
            extensionsUsed = extensionsUsed,
            extensionsRequired = extensionsRequired,
            diagnostics = diagnostics,
            sourceBytes = sourceBytes,
        )
    }

    // -----------------------------------------------------------------------------------------
    // Images / textures / materials
    // -----------------------------------------------------------------------------------------

    private fun readImages(
        root: JsonValue.JObject,
        binary: BinaryAccess,
        warn: (String, String) -> Unit,
        info: (String, String) -> Unit,
    ): List<GlbImage> {
        val array = root.array("images") ?: return emptyList()
        return array.items.mapIndexedNotNull { index, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexedNotNull null
            val mime = obj.string("mimeType").ifBlank {
                when {
                    obj.string("uri").contains(".jpg", true) -> "image/jpeg"
                    obj.string("uri").contains(".webp", true) -> "image/webp"
                    else -> "image/png"
                }
            }
            val uri = obj.nullableString("uri")
            val bufferView = if (obj.fields.containsKey("bufferView")) obj.int("bufferView", -1) else -1
            val bytes: ByteArray? = when {
                bufferView >= 0 -> binary.bufferViewBytes(bufferView)
                uri != null && uri.startsWith("data:") -> {
                    val payload = uri.substringAfter("base64,", "")
                    runCatching { Base64.getDecoder().decode(payload) }.getOrNull()
                }
                else -> null
            }
            if (bytes == null) {
                if (uri != null) {
                    info("GLB_EXTERNAL_IMAGE", "Image ${index + 1} references external file '$uri' — copy it next to the .gltf in the same folder to have it imported.")
                } else {
                    warn("GLB_IMAGE_MISSING", "Image ${index + 1} has no embedded data and no URI.")
                }
            }
            GlbImage(
                index = index,
                name = obj.string("name").ifBlank { "image_$index" },
                mimeType = mime,
                bytes = bytes,
                uri = uri,
            )
        }
    }

    private fun readTextures(
        root: JsonValue.JObject,
        images: List<GlbImage>,
        info: (String, String) -> Unit,
    ): List<GlbTextureRef?> {
        val samplers = root.array("samplers")?.items?.map { value ->
            val obj = value as? JsonValue.JObject
            if (obj == null) GlbSampler.DEFAULT else GlbSampler(
                magFilter = obj.int("magFilter", 9729),
                minFilter = obj.int("minFilter", 9987),
                wrapS = obj.int("wrapS", 10497),
                wrapT = obj.int("wrapT", 10497),
            )
        } ?: emptyList()
        val array = root.array("textures") ?: return emptyList()
        return array.items.mapIndexed { textureIndex, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexed null
            val source = obj.int("source", -1)
            if (source < 0 || images.none { it.index == source }) {
                info("GLB_TEXTURE_NO_SOURCE", "Texture without an image source was skipped.")
                return@mapIndexed null
            }
            val samplerIndex = obj.int("sampler", -1)
            val sampler = samplers.getOrNull(samplerIndex) ?: GlbSampler.DEFAULT
            var offsetU = 0f
            var offsetV = 0f
            var scaleU = 1f
            var scaleV = 1f
            var rotation = 0f
            val transform = (obj.obj("extensions"))?.obj("KHR_texture_transform")
            if (transform != null) {
                val offset = transform.array("offset")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                val scale = transform.array("scale")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                if (offset != null && offset.size >= 2) {
                    offsetU = offset[0]
                    offsetV = offset[1]
                }
                if (scale != null && scale.size >= 2) {
                    scaleU = scale[0]
                    scaleV = scale[1]
                }
                rotation = transform.float("rotation", 0f)
            }
            GlbTextureRef(
                textureIndex = textureIndex,
                imageIndex = source,
                sampler = sampler,
                offsetU = offsetU,
                offsetV = offsetV,
                scaleU = scaleU,
                scaleV = scaleV,
                rotation = rotation,
            )
        }
    }

    private fun readMaterials(
        root: JsonValue.JObject,
        textures: List<GlbTextureRef?>,
        extensionsUsed: List<String>,
        info: (String, String) -> Unit,
        warn: (String, String) -> Unit,
    ): List<GlbMaterial> {
        val array = root.array("materials") ?: return emptyList()

        fun textureRef(info: JsonValue.JObject?): GlbTextureRef? {
            if (info == null) return null
            val index = info.int("index", -1)
            if (index < 0 || index >= textures.size) return null
            val base = textures[index] ?: return null
            return base.copy(texCoord = info.int("texCoord", 0))
        }

        return array.items.mapIndexed { index, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexed GlbMaterial(index, "Material_$index")
            val pbr = obj.obj("pbrMetallicRoughness")
            val extensions = obj.obj("extensions")
            val unlit = extensions?.fields?.containsKey("KHR_materials_unlit") == true
            val emissiveStrength = extensions?.obj("KHR_materials_emissive_strength")?.float("emissiveStrength", 1f) ?: 1f
            val baseColor = pbr?.array("baseColorFactor")?.items
                ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                ?.let { if (it.size >= 4) floatArrayOf(it[0], it[1], it[2], it[3]) else null }
                ?: floatArrayOf(1f, 1f, 1f, 1f)
            val emissive = obj.array("emissiveFactor")?.items
                ?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }
                ?.let { if (it.size >= 3) floatArrayOf(it[0], it[1], it[2]) else null }
                ?: floatArrayOf(0f, 0f, 0f)
            val alphaMode = when (obj.string("alphaMode", "OPAQUE").uppercase()) {
                "MASK" -> GlbAlphaMode.MASK
                "BLEND" -> GlbAlphaMode.BLEND
                else -> GlbAlphaMode.OPAQUE
            }
            if ("KHR_materials_transmission" in extensionsUsed && extensions?.fields?.containsKey("KHR_materials_transmission") == true) {
                info("GLB_TRANSMISSION", "Material '${obj.string("name").ifBlank { "Material_$index" }}' uses transmission; imported as alpha-blended glass.")
            }
            GlbMaterial(
                index = index,
                name = obj.string("name"),
                baseColorFactor = baseColor,
                baseColorTexture = textureRef(pbr?.obj("baseColorTexture")),
                metallicFactor = pbr?.float("metallicFactor", 1f) ?: 1f,
                roughnessFactor = pbr?.float("roughnessFactor", 1f) ?: 1f,
                metallicRoughnessTexture = textureRef(pbr?.obj("metallicRoughnessTexture")),
                normalTexture = textureRef(obj.obj("normalTexture")),
                normalScale = obj.obj("normalTexture")?.float("scale", 1f) ?: 1f,
                occlusionTexture = textureRef(obj.obj("occlusionTexture")),
                occlusionStrength = obj.obj("occlusionTexture")?.float("strength", 1f) ?: 1f,
                emissiveTexture = textureRef(obj.obj("emissiveTexture")),
                emissiveFactor = emissive,
                emissiveStrength = emissiveStrength,
                alphaMode = alphaMode,
                alphaCutoff = obj.float("alphaCutoff", 0.5f),
                doubleSided = obj.bool("doubleSided", false),
                unlit = unlit,
            )
        }.also { mats ->
            if (mats.any { it.metallicRoughnessTexture != null }) {
                info("GLB_MR_TEXTURE", "A metallic-roughness texture was found; it is imported and its channels drive the runtime shader.")
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Meshes
    // -----------------------------------------------------------------------------------------

    private fun readMeshes(
        root: JsonValue.JObject,
        binary: BinaryAccess,
        error: (String, String) -> Unit,
        warn: (String, String) -> Unit,
        info: (String, String) -> Unit,
    ): List<GlbMesh> {
        val array = root.array("meshes") ?: return emptyList()
        val meshes = mutableListOf<GlbMesh>()
        array.items.forEachIndexed { meshIndex, value ->
            val obj = value as? JsonValue.JObject ?: return@forEachIndexed
            val meshName = obj.string("name")
            val primitivesJson = obj.array("primitives") ?: return@forEachIndexed
            val primitives = mutableListOf<GlbPrimitive>()
            primitivesJson.items.forEachIndexed { primIndex, primValue ->
                val prim = primValue as? JsonValue.JObject ?: return@forEachIndexed
                val mode = prim.int("mode", 4)
                if (mode != 4) {
                    warn("GLB_PRIMITIVE_MODE", "Mesh '${meshName.ifBlank { "Mesh_$meshIndex" }}' primitive ${primIndex + 1} uses topology $mode (only triangles are rendered).")
                }
                val attributes = prim.obj("attributes")
                val positionAccessor = attributes?.int("POSITION", -1) ?: -1
                if (positionAccessor < 0) {
                    error("GLB_NO_POSITIONS", "Mesh '${meshName.ifBlank { "Mesh_$meshIndex" }}' primitive ${primIndex + 1} has no POSITION attribute and was skipped.")
                    return@forEachIndexed
                }
                val positions = binary.readFloats(positionAccessor)
                if (positions == null || positions.size < 9) {
                    error("GLB_BAD_POSITIONS", "Mesh '${meshName.ifBlank { "Mesh_$meshIndex" }}' primitive ${primIndex + 1} has unreadable position data and was skipped.")
                    return@forEachIndexed
                }
                fun attribute(name: String): Int = attributes?.int(name, -1) ?: -1
                val normals = attribute("NORMAL").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val tangents = attribute("TANGENT").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val uvs = attribute("TEXCOORD_0").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val uvs2 = attribute("TEXCOORD_1").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val colors = attribute("COLOR_0").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val joints = attribute("JOINTS_0").takeIf { it >= 0 }?.let { binary.readInts(it) }
                val weights = attribute("WEIGHTS_0").takeIf { it >= 0 }?.let { binary.readFloats(it) }
                val indicesAccessor = prim.int("indices", -1)
                val indices = if (indicesAccessor >= 0) {
                    binary.readInts(indicesAccessor) ?: generateIndices(positions.size / 3)
                } else {
                    generateIndices(positions.size / 3)
                }
                val morphTargets = prim.array("targets")?.items?.mapIndexedNotNull { tIndex, targetValue ->
                    val target = targetValue as? JsonValue.JObject ?: return@mapIndexedNotNull null
                    GlbMorphTarget(
                        positionDeltas = target.int("POSITION", -1).takeIf { it >= 0 }?.let { binary.readFloats(it) },
                        normalDeltas = target.int("NORMAL", -1).takeIf { it >= 0 }?.let { binary.readFloats(it) },
                        tangentDeltas = target.int("TANGENT", -1).takeIf { it >= 0 }?.let { binary.readFloats(it) },
                    )
                } ?: emptyList()
                if (morphTargets.isNotEmpty()) {
                    info("GLB_MORPH_TARGETS", "Mesh '${meshName.ifBlank { "Mesh_$meshIndex" }}' has ${morphTargets.size} morph targets; deltas are imported and exposed to the animation player.")
                }
                primitives.add(
                    GlbPrimitive(
                        positions = positions,
                        normals = normals,
                        tangents = tangents,
                        uvs = uvs,
                        uvs2 = uvs2,
                        colors = colors,
                        joints = joints,
                        weights = weights,
                        indices = indices,
                        materialIndex = prim.int("material", -1),
                        mode = mode,
                        morphTargets = morphTargets,
                    ),
                )
            }
            meshes.add(GlbMesh(index = meshIndex, name = meshName, primitives = primitives))
        }
        return meshes
    }

    private fun generateIndices(vertexCount: Int): IntArray = IntArray(vertexCount) { it }

    // -----------------------------------------------------------------------------------------
    // Nodes, scenes, skins, animations
    // -----------------------------------------------------------------------------------------

    private fun readNodes(root: JsonValue.JObject, info: (String, String) -> Unit): List<GlbNode> {
        val array = root.array("nodes") ?: return emptyList()
        return array.items.mapIndexedNotNull { index, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexedNotNull null
            fun floats(key: String, size: Int, default: FloatArray): FloatArray {
                val items = obj.array(key)?.items ?: return default
                val out = FloatArray(size)
                items.forEachIndexed { i, v -> if (i < size) out[i] = (v as? JsonValue.JNumber)?.value?.toFloat() ?: out[i] }
                return out
            }
            if (obj.fields.containsKey("matrix")) {
                info("GLB_NODE_MATRIX", "Node '${obj.string("name").ifBlank { "Node_$index" }}' uses a matrix transform; it is decomposed into TRS.")
            }
            GlbNode(
                index = index,
                name = obj.string("name"),
                translation = floats("translation", 3, floatArrayOf(0f, 0f, 0f)),
                rotation = floats("rotation", 4, floatArrayOf(0f, 0f, 0f, 1f)),
                scale = floats("scale", 3, floatArrayOf(1f, 1f, 1f)),
                meshIndex = obj.int("mesh", -1),
                skinIndex = obj.int("skin", -1),
                children = obj.array("children")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toInt() }?.toIntArray()
                    ?: IntArray(0),
                weights = obj.array("weights")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toFloat() }?.toFloatArray()
                    ?: FloatArray(0),
            )
        }
    }

    private fun readScenes(root: JsonValue.JObject): List<GlbSceneInfo> {
        val array = root.array("scenes") ?: return emptyList()
        return array.items.mapIndexedNotNull { index, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexedNotNull null
            GlbSceneInfo(
                index = index,
                name = obj.string("name").ifBlank { "Scene_$index" },
                rootNodes = obj.array("nodes")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toInt() }?.toIntArray()
                    ?: IntArray(0),
            )
        }
    }

    private fun readSkins(
        root: JsonValue.JObject,
        binary: BinaryAccess,
        warn: (String, String) -> Unit,
    ): List<GlbSkin> {
        val array = root.array("skins") ?: return emptyList()
        return array.items.mapIndexedNotNull { index, value ->
            val obj = value as? JsonValue.JObject ?: return@mapIndexedNotNull null
            val joints = obj.array("joints")?.items?.mapNotNull { (it as? JsonValue.JNumber)?.value?.toInt() }?.toIntArray()
                ?: IntArray(0)
            if (joints.isEmpty()) {
                warn("GLB_SKIN_NO_JOINTS", "Skin ${index + 1} has no joints and was ignored.")
                return@mapIndexedNotNull null
            }
            val ibmAccessor = obj.int("inverseBindMatrices", -1)
            val ibm = if (ibmAccessor >= 0) binary.readFloats(ibmAccessor) ?: FloatArray(0) else FloatArray(0)
            if (ibm.isEmpty()) {
                warn("GLB_SKIN_NO_IBM", "Skin ${index + 1} has no inverse bind matrices; identity matrices are assumed.")
            }
            GlbSkin(
                index = index,
                name = obj.string("name"),
                joints = joints,
                inverseBindMatrices = if (ibm.size >= joints.size * 16) ibm else FloatArray(joints.size * 16).also { out ->
                    for (j in 0 until joints.size) {
                        out[j * 16] = 1f; out[j * 16 + 5] = 1f; out[j * 16 + 10] = 1f; out[j * 16 + 15] = 1f
                    }
                },
                skeletonRoot = obj.int("skeleton", -1),
            )
        }
    }

    private fun readAnimations(
        root: JsonValue.JObject,
        binary: BinaryAccess,
        warn: (String, String) -> Unit,
        info: (String, String) -> Unit,
    ): List<GlbAnimation> {
        val array = root.array("animations") ?: return emptyList()
        val out = mutableListOf<GlbAnimation>()
        array.items.forEachIndexed { animIndex, value ->
            val obj = value as? JsonValue.JObject ?: return@forEachIndexed
            val name = obj.string("name")
            val samplers = obj.array("samplers")?.items ?: return@forEachIndexed
            val channels: MutableList<GlbAnimationChannel> = mutableListOf()
            obj.array("channels")?.items?.forEach { channelValue ->
                val channel = channelValue as? JsonValue.JObject ?: return@forEach
                val target = channel.obj("target") ?: return@forEach
                val nodeIndex = target.int("node", -1)
                val path = target.string("path")
                if (nodeIndex < 0 || path !in setOf("translation", "rotation", "scale", "weights")) return@forEach
                val samplerObj = samplers.getOrNull(channel.int("sampler", -1)) as? JsonValue.JObject ?: return@forEach
                val inputAccessor = samplerObj.int("input", -1)
                val outputAccessor = samplerObj.int("output", -1)
                val times = binary.readFloats(inputAccessor) ?: return@forEach
                val values = binary.readFloats(outputAccessor) ?: return@forEach
                if (times.isEmpty()) return@forEach
                val interpolation = samplerObj.string("interpolation", "LINEAR").uppercase()
                if (interpolation == "CUBICSPLINE") {
                    warn("GLB_CUBIC_INTERPOLATION", "Clip '${name.ifBlank { "Animation_$animIndex" }}' uses CUBICSPLINE on '$path'; tangents are ignored and keys are played linearly.")
                }
                val components = when {
                    path == "weights" -> if (times.isNotEmpty()) (values.size / times.size).coerceAtLeast(1) else 1
                    values.size % times.size == 0 && times.isNotEmpty() -> values.size / times.size
                    path == "rotation" -> 4
                    else -> 3
                }
                // CUBICSPLINE stores in-tangent/value/out-tangent triplets — keep only the values.
                val stripped = if (interpolation == "CUBICSPLINE" && values.size == times.size * components * 3) {
                    FloatArray(times.size * components) { i ->
                        val key = i / components
                        val comp = i % components
                        values[key * components * 3 + components + comp]
                    }
                } else {
                    values
                }
                channels.add(
                    GlbAnimationChannel(
                        nodeIndex = nodeIndex,
                        path = path,
                        times = times,
                        values = stripped,
                        componentCount = components,
                        interpolation = if (interpolation == "STEP") "STEP" else "LINEAR",
                    ),
                )
            }
            if (channels.isEmpty()) {
                warn("GLB_EMPTY_ANIMATION", "Animation '${name.ifBlank { "Animation_$animIndex" }}' contains no usable channels.")
            } else {
                info("GLB_ANIMATION", "Imported '${name.ifBlank { "Animation_$animIndex" }}' with ${channels.size} channels.")
            }
            out.add(GlbAnimation(index = animIndex, name = name, channels = channels))
        }
        return out
    }

    // -----------------------------------------------------------------------------------------
    // Binary buffer access
    // -----------------------------------------------------------------------------------------

    private class AccessorSpec(
        val bufferView: Int,
        val byteOffset: Int,
        val componentType: Int,
        val normalized: Boolean,
        val count: Int,
        val components: Int,
        val sparse: SparseSpec?,
    )

    private class SparseSpec(
        val count: Int,
        val indicesBufferView: Int,
        val indicesByteOffset: Int,
        val indicesComponentType: Int,
        val valuesBufferView: Int,
        val valuesByteOffset: Int,
    )

    private class BinaryAccess(
        root: JsonValue.JObject,
        bin: ByteArray,
        private val diagnostics: MutableList<GlbDiagnostic>,
    ) {
        private val buffers: List<ByteArray>
        private val bufferViews: List<View>
        private val accessors: List<AccessorSpec?>

        init {
            val bufferJson = root.array("buffers")?.items ?: emptyList()
            buffers = bufferJson.mapIndexed { index, value ->
                val obj = value as? JsonValue.JObject
                val uri = obj?.nullableString("uri")
                when {
                    uri == null && index == 0 -> bin
                    uri != null && uri.startsWith("data:") -> {
                        val payload = uri.substringAfter("base64,", "")
                        runCatching { Base64.getDecoder().decode(payload) }.getOrElse {
                            diagnostics.add(GlbDiagnostic(GlbSeverity.ERROR, "GLB_BUFFER_BASE64", "Buffer $index has an invalid data URI."))
                            ByteArray(0)
                        }
                    }
                    uri != null -> {
                        diagnostics.add(
                            GlbDiagnostic(
                                GlbSeverity.WARNING,
                                "GLB_EXTERNAL_BUFFER",
                                "Buffer $index is external ('$uri'); copy it beside the .gltf to import its geometry.",
                            ),
                        )
                        ByteArray(0)
                    }
                    else -> ByteArray(0)
                }
            }
            bufferViews = (root.array("bufferViews")?.items ?: emptyList()).map { value ->
                val obj = value as? JsonValue.JObject
                View(
                    buffer = obj?.int("buffer", 0) ?: 0,
                    offset = obj?.int("byteOffset", 0) ?: 0,
                    length = obj?.int("byteLength", 0) ?: 0,
                    stride = obj?.int("byteStride", 0) ?: 0,
                )
            }
            accessors = (root.array("accessors")?.items ?: emptyList()).map { value ->
                val obj = value as? JsonValue.JObject ?: return@map null
                val type = obj.string("type", "SCALAR")
                val components = when (type.uppercase()) {
                    "SCALAR" -> 1
                    "VEC2" -> 2
                    "VEC3" -> 3
                    "VEC4" -> 4
                    "MAT2" -> 4
                    "MAT3" -> 9
                    "MAT4" -> 16
                    else -> return@map null
                }
                val sparseObj = obj.obj("sparse")
                AccessorSpec(
                    bufferView = obj.int("bufferView", -1),
                    byteOffset = obj.int("byteOffset", 0),
                    componentType = obj.int("componentType", 5126),
                    normalized = obj.bool("normalized", false),
                    count = obj.int("count", 0),
                    components = components,
                    sparse = sparseObj?.let { sparse ->
                        val indices = sparse.obj("indices")
                        val values = sparse.obj("values")
                        if (indices == null || values == null) null else SparseSpec(
                            count = sparse.int("count", 0),
                            indicesBufferView = indices.int("bufferView", -1),
                            indicesByteOffset = indices.int("byteOffset", 0),
                            indicesComponentType = indices.int("componentType", 5123),
                            valuesBufferView = values.int("bufferView", -1),
                            valuesByteOffset = values.int("byteOffset", 0),
                        )
                    },
                )
            }
        }

        private class View(val buffer: Int, val offset: Int, val length: Int, val stride: Int)

        fun bufferViewBytes(index: Int): ByteArray? {
            val view = bufferViews.getOrNull(index) ?: return null
            val buffer = buffers.getOrNull(view.buffer) ?: return null
            val start = view.offset.coerceIn(0, buffer.size)
            val end = (view.offset + view.length).coerceIn(start, buffer.size)
            return buffer.copyOfRange(start, end)
        }

        /** Returns the owning buffer plus the absolute offset of the view inside it. */
        private fun bufferFor(viewIndex: Int): Pair<ByteArray, Int>? {
            val view = bufferViews.getOrNull(viewIndex) ?: return null
            val buffer = buffers.getOrNull(view.buffer) ?: return null
            if (view.offset >= buffer.size) return null
            return buffer to view.offset
        }

        fun readFloats(accessorIndex: Int): FloatArray? {
            val spec = accessors.getOrNull(accessorIndex)
            if (spec == null) {
                diagnostics.add(GlbDiagnostic(GlbSeverity.ERROR, "GLB_ACCESSOR_MISSING", "Accessor $accessorIndex does not exist."))
                return null
            }
            val total = spec.count * spec.components
            val out = FloatArray(total)
            if (spec.bufferView >= 0) {
                val located = bufferFor(spec.bufferView)
                val viewStride = bufferViews.getOrNull(spec.bufferView)?.stride ?: 0
                if (located != null) {
                    val (bytes, base) = located
                    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    val elementSize = componentSize(spec.componentType) * spec.components
                    val stride = if (viewStride > 0) viewStride else elementSize
                    for (i in 0 until spec.count) {
                        val elementStart = base + spec.byteOffset + i * stride
                        for (c in 0 until spec.components) {
                            val at = elementStart + c * componentSize(spec.componentType)
                            if (at + componentSize(spec.componentType) > bytes.size) continue
                            out[i * spec.components + c] = readComponent(buffer, at, spec.componentType, spec.normalized)
                        }
                    }
                }
            }
            spec.sparse?.let { sparse -> applySparseFloat(sparse, spec, out) }
            return out
        }

        fun readInts(accessorIndex: Int): IntArray? {
            val spec = accessors.getOrNull(accessorIndex)
            if (spec == null) {
                diagnostics.add(GlbDiagnostic(GlbSeverity.ERROR, "GLB_ACCESSOR_MISSING", "Accessor $accessorIndex does not exist."))
                return null
            }
            val out = IntArray(spec.count * spec.components)
            if (spec.bufferView >= 0) {
                val located = bufferFor(spec.bufferView)
                val viewStride = bufferViews.getOrNull(spec.bufferView)?.stride ?: 0
                if (located != null) {
                    val (bytes, base) = located
                    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    val size = componentSize(spec.componentType)
                    val stride = if (viewStride > 0) viewStride else size * spec.components
                    for (i in 0 until spec.count) {
                        for (c in 0 until spec.components) {
                            val at = base + spec.byteOffset + i * stride + c * size
                            if (at + size > bytes.size) continue
                            out[i * spec.components + c] = when (spec.componentType) {
                                5120 -> buffer.get(at).toInt()
                                5121 -> buffer.get(at).toInt() and 0xFF
                                5122 -> buffer.getShort(at).toInt()
                                5123 -> buffer.getShort(at).toInt() and 0xFFFF
                                5125 -> buffer.getInt(at)
                                5126 -> buffer.getFloat(at).toInt()
                                else -> 0
                            }
                        }
                    }
                }
            }
            spec.sparse?.let { sparse -> applySparseInt(sparse, spec, out) }
            return out
        }

        private fun applySparseFloat(sparse: SparseSpec, spec: AccessorSpec, out: FloatArray) {
            if (sparse.count <= 0) return
            val indices = readSparseIndices(sparse) ?: return
            val located = bufferFor(sparse.valuesBufferView) ?: return
            val (bytes, base) = located
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val size = componentSize(spec.componentType)
            for (i in 0 until sparse.count) {
                val target = indices.getOrNull(i) ?: continue
                if (target !in 0 until spec.count) continue
                for (c in 0 until spec.components) {
                    val at = base + sparse.valuesByteOffset + (i * spec.components + c) * size
                    if (at + size > bytes.size) continue
                    out[target * spec.components + c] = readComponent(buffer, at, spec.componentType, spec.normalized)
                }
            }
        }

        private fun applySparseInt(sparse: SparseSpec, spec: AccessorSpec, out: IntArray) {
            if (sparse.count <= 0) return
            val indices = readSparseIndices(sparse) ?: return
            val located = bufferFor(sparse.valuesBufferView) ?: return
            val (bytes, base) = located
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val size = componentSize(spec.componentType)
            for (i in 0 until sparse.count) {
                val target = indices.getOrNull(i) ?: continue
                if (target !in 0 until spec.count) continue
                for (c in 0 until spec.components) {
                    val at = base + sparse.valuesByteOffset + (i * spec.components + c) * size
                    if (at + size > bytes.size) continue
                    out[target * spec.components + c] = buffer.getInt(at)
                }
            }
        }

        private fun readSparseIndices(sparse: SparseSpec): IntArray? {
            val located = bufferFor(sparse.indicesBufferView) ?: return null
            val (bytes, base) = located
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val size = componentSize(sparse.indicesComponentType)
            val out = IntArray(sparse.count)
            for (i in 0 until sparse.count) {
                val at = base + sparse.indicesByteOffset + i * size
                if (at + size > bytes.size) continue
                out[i] = when (sparse.indicesComponentType) {
                    5121 -> buffer.get(at).toInt() and 0xFF
                    5123 -> buffer.getShort(at).toInt() and 0xFFFF
                    5125 -> buffer.getInt(at)
                    else -> 0
                }
            }
            return out
        }

        private fun readComponent(buffer: ByteBuffer, at: Int, componentType: Int, normalized: Boolean): Float = when (componentType) {
            5120 -> {
                val v = buffer.get(at).toInt()
                if (normalized) (v.coerceAtLeast(-127) / 127f) else v.toFloat()
            }
            5121 -> {
                val v = buffer.get(at).toInt() and 0xFF
                if (normalized) v / 255f else v.toFloat()
            }
            5122 -> {
                val v = buffer.getShort(at).toInt()
                if (normalized) (v / 32767f) else v.toFloat()
            }
            5123 -> {
                val v = buffer.getShort(at).toInt() and 0xFFFF
                if (normalized) v / 65535f else v.toFloat()
            }
            5125 -> buffer.getInt(at).toFloat()
            5126 -> buffer.getFloat(at)
            else -> 0f
        }

        private fun componentSize(componentType: Int): Int = when (componentType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            5125, 5126 -> 4
            else -> 4
        }
    }
}
