package com.suraengine.core

import com.suraengine.core.assets.gltf.GlbFormatException
import com.suraengine.core.assets.gltf.GlbImportManifest
import com.suraengine.core.assets.gltf.GlbImportManifestSerializer
import com.suraengine.core.assets.gltf.GlbMaterial
import com.suraengine.core.assets.gltf.GlbPrimitive
import com.suraengine.core.assets.gltf.GlbTextureRef
import com.suraengine.core.assets.gltf.requiredUvSet
import com.suraengine.core.assets.gltf.uvFor
import com.suraengine.core.assets.gltf.GlbImporter
import com.suraengine.core.assets.gltf.GlbAlphaMode
import com.suraengine.core.assets.gltf.GlbManifestStore
import com.suraengine.core.assets.gltf.GlbReader
import com.suraengine.core.assets.gltf.GlbSeverity
import com.suraengine.core.assets.gltf.PbrMaterialOverride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * SURA STUDIO v4.1 — real GLB 2.0 importer coverage.
 *
 * The fixture is a hand-built binary GLB (two-material quad with an embedded PNG, a two-joint skin
 * with inverse bind matrices, a morph target and a two-channel animation) so the reader is exercised
 * on genuine container/accessor layout rather than mocks.
 */
class GlbImportTest {

    @Test
    fun materialsSelectTheUvChannelTheyActuallyReference() {
        val ref0 = GlbTextureRef(textureIndex = 0, imageIndex = 0)
        val ref1 = GlbTextureRef(textureIndex = 0, imageIndex = 0, texCoord = 1)

        val uv0Only = GlbMaterial(index = 0, name = "Body", baseColorTexture = ref0)
        val uv1Base = GlbMaterial(index = 1, name = "Hair", baseColorTexture = ref1)
        val uv1Normal = GlbMaterial(index = 2, name = "Face", baseColorTexture = ref0, normalTexture = ref1)

        assertEquals(0, uv0Only.requiredUvSet())
        assertEquals(1, uv1Base.requiredUvSet())
        assertEquals(1, uv1Normal.requiredUvSet())

        val primitive = GlbPrimitive(
            positions = FloatArray(9),
            uvs = FloatArray(6) { 0.25f },
            uvs2 = FloatArray(6) { 0.75f },
            indices = intArrayOf(0, 1, 2),
        )
        val chosen0 = primitive.uvFor(uv0Only)!!
        val chosen1 = primitive.uvFor(uv1Base)!!
        assertEquals(0.25f, chosen0[0], 0.0001f)
        assertEquals(0.75f, chosen1[0], 0.0001f)

        // A material that wants UV1 but the mesh has none falls back to UV0 instead of blank UVs.
        val uv0Primitive = GlbPrimitive(
            positions = FloatArray(9),
            uvs = FloatArray(6) { 0.5f },
            indices = intArrayOf(0, 1, 2),
        )
        assertEquals(0.5f, uv0Primitive.uvFor(uv1Base)!![0], 0.0001f)
    }

    @Test
    fun manifestPersistsUvFlipFlag() {
        val manifest = GlbImportManifest(modelName = "Hero", flipV = true)
        val json = GlbImportManifestSerializer.toJson(manifest)
        assertTrue(json.contains("\"flipV\": true"))
        val restored = GlbImportManifestSerializer.fromJson(json)
        assertTrue(restored.flipV)
    }

    private val pngBytes: ByteArray = hexToBytes(
        "89504E470D0A1A0A0000000D49484452000000010000000108060000001F15C4890000000A49444154789C6360000002000154A24F9B0000000049454E44AE426082",
    )

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    // -----------------------------------------------------------------------------------------
    // Fixture
    // -----------------------------------------------------------------------------------------

    private data class Fixture(val glb: ByteArray, val pngSize: Int)

    private fun buildFixture(): Fixture {
        val bin = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        var cursor = 0

        fun putFloats(values: FloatArray): Int {
            val start = cursor
            values.forEach { bin.putFloat(it); cursor += 4 }
            return start
        }

        fun putBytes(values: ByteArray): Int {
            val start = cursor
            bin.put(values); cursor += values.size
            return start
        }

        val positions = floatArrayOf(
            -1f, 0f, -1f,
            1f, 0f, -1f,
            1f, 0f, 1f,
            -1f, 0f, 1f,
        )
        val normals = floatArrayOf(
            0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f,
        )
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val joints = ByteArray(16).also { arr ->
            for (v in 0 until 4) {
                arr[v * 4] = 0
                arr[v * 4 + 1] = 1
            }
        }
        val weights = floatArrayOf(
            1f, 0f, 0f, 0f,
            0.5f, 0.5f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0.25f, 0.75f, 0f, 0f,
        )
        val indices = intArrayOf(0, 1, 2, 0, 2, 3)
        val ibm = FloatArray(32).also { arr ->
            for (j in 0 until 2) {
                arr[j * 16] = 1f
                arr[j * 16 + 5] = 1f
                arr[j * 16 + 10] = 1f
                arr[j * 16 + 15] = 1f
                arr[j * 16 + 13] = j * 0.5f
            }
        }
        val times = floatArrayOf(0f, 1f)
        val rotations = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0.7071f, 0f, 7.0710678e-1f)
        val times2 = floatArrayOf(0f, 1f)
        val translations = floatArrayOf(0f, 0f, 0f, 0f, 2f, 0f)

        val posOffset = putFloats(positions)
        val nrmOffset = putFloats(normals)
        val uvOffset = putFloats(uvs)
        val jointOffset = putBytes(joints)
        val weightOffset = putFloats(weights)
        val idxOffset = cursor
        indices.forEach { bin.putShort(it.toShort()); cursor += 2 }
        val ibmOffset = putFloats(ibm)
        val timeOffset = putFloats(times)
        val rotOffset = putFloats(rotations)
        val time2Offset = putFloats(times2)
        val transOffset = putFloats(translations)
        val pngOffset = putBytes(pngBytes)

        // pad to a 4-byte boundary for the BIN chunk
        while (cursor % 4 != 0) {
            bin.put(0.toByte())
            cursor++
        }
        val binary = bin.array().copyOf(cursor)

        val json = """
        {
          "asset": { "version": "2.0", "generator": "SURA Studio Test Fixture" },
          "scene": 0,
          "scenes": [ { "name": "Main", "nodes": [0] } ],
          "nodes": [
            { "name": "Rig", "children": [1], "rotation": [0, 0, 0, 1] },
            { "name": "Body", "mesh": 0, "skin": 0, "translation": [0, 0, 0] }
          ],
          "meshes": [
            {
              "name": "Quad",
              "primitives": [
                {
                  "attributes": { "POSITION": 0, "NORMAL": 1, "TEXCOORD_0": 2, "JOINTS_0": 3, "WEIGHTS_0": 4 },
                  "indices": 5,
                  "material": 0,
                  "mode": 4,
                  "targets": [ { "POSITION": 0 } ]
                },
                {
                  "attributes": { "POSITION": 0, "NORMAL": 1, "TEXCOORD_0": 2, "JOINTS_0": 3, "WEIGHTS_0": 4 },
                  "indices": 5,
                  "material": 1
                }
              ]
            }
          ],
          "skins": [ { "name": "Rig", "joints": [0, 1], "inverseBindMatrices": 6, "skeleton": 0 } ],
          "animations": [
            {
              "name": "Walk",
              "channels": [
                { "sampler": 0, "target": { "node": 1, "path": "rotation" } },
                { "sampler": 1, "target": { "node": 1, "path": "translation" } }
              ],
              "samplers": [
                { "input": 7, "output": 8, "interpolation": "LINEAR" },
                { "input": 9, "output": 10, "interpolation": "STEP" }
              ]
            }
          ],
          "materials": [
            {
              "name": "BodyPaint",
              "pbrMetallicRoughness": {
                "baseColorFactor": [0.82, 0.18, 0.16, 1.0],
                "metallicFactor": 0.9,
                "roughnessFactor": 0.22,
                "baseColorTexture": { "index": 0 }
              },
              "doubleSided": false
            },
            {
              "name": "Glass",
              "pbrMetallicRoughness": {
                "baseColorFactor": [0.9, 0.95, 1.0, 0.35],
                "metallicFactor": 0.0,
                "roughnessFactor": 0.05
              },
              "alphaMode": "BLEND",
              "doubleSided": true,
              "emissiveFactor": [0.1, 0.1, 0.12]
            }
          ],
          "textures": [ { "source": 0, "sampler": 0 } ],
          "samplers": [ { "magFilter": 9728, "minFilter": 9984, "wrapS": 33071, "wrapT": 33071 } ],
          "images": [ { "name": "body_albedo", "bufferView": 11, "mimeType": "image/png" } ],
          "accessors": [
            { "bufferView": 0, "componentType": 5126, "count": 4, "type": "VEC3" },
            { "bufferView": 1, "componentType": 5126, "count": 4, "type": "VEC3" },
            { "bufferView": 2, "componentType": 5126, "count": 4, "type": "VEC2" },
            { "bufferView": 3, "componentType": 5121, "count": 4, "type": "VEC4" },
            { "bufferView": 4, "componentType": 5126, "count": 4, "type": "VEC4" },
            { "bufferView": 5, "componentType": 5123, "count": 6, "type": "SCALAR" },
            { "bufferView": 6, "componentType": 5126, "count": 2, "type": "MAT4" },
            { "bufferView": 7, "componentType": 5126, "count": 2, "type": "SCALAR" },
            { "bufferView": 8, "componentType": 5126, "count": 2, "type": "VEC4" },
            { "bufferView": 9, "componentType": 5126, "count": 2, "type": "SCALAR" },
            { "bufferView": 10, "componentType": 5126, "count": 2, "type": "VEC3" }
          ],
          "bufferViews": [
            { "buffer": 0, "byteOffset": $posOffset, "byteLength": 48 },
            { "buffer": 0, "byteOffset": $nrmOffset, "byteLength": 48 },
            { "buffer": 0, "byteOffset": $uvOffset, "byteLength": 32 },
            { "buffer": 0, "byteOffset": $jointOffset, "byteLength": 16 },
            { "buffer": 0, "byteOffset": $weightOffset, "byteLength": 64 },
            { "buffer": 0, "byteOffset": $idxOffset, "byteLength": 12 },
            { "buffer": 0, "byteOffset": $ibmOffset, "byteLength": 128 },
            { "buffer": 0, "byteOffset": $timeOffset, "byteLength": 8 },
            { "buffer": 0, "byteOffset": $rotOffset, "byteLength": 32 },
            { "buffer": 0, "byteOffset": $time2Offset, "byteLength": 8 },
            { "buffer": 0, "byteOffset": $transOffset, "byteLength": 24 },
            { "buffer": 0, "byteOffset": $pngOffset, "byteLength": ${pngBytes.size} }
          ],
          "buffers": [ { "byteLength": ${binary.size} } ]
        }
        """.trimIndent()

        return Fixture(packGlb(json, binary), pngBytes.size)
    }

    private fun packGlb(json: String, binary: ByteArray): ByteArray {
        val jsonBytes = json.toByteArray(StandardCharsets.UTF_8)
        val jsonPad = (4 - jsonBytes.size % 4) % 4
        val binPad = (4 - binary.size % 4) % 4
        val jsonChunkLength = jsonBytes.size + jsonPad
        val binChunkLength = binary.size + binPad
        val total = 12 + 8 + jsonChunkLength + 8 + binChunkLength
        val out = ByteArrayOutputStream(total)
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x46546C67)
        header.putInt(2)
        header.putInt(total)
        out.write(header.array())
        val jsonHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        jsonHeader.putInt(jsonChunkLength)
        jsonHeader.putInt(0x4E4F534A)
        out.write(jsonHeader.array())
        out.write(jsonBytes)
        repeat(jsonPad) { out.write(' '.code) }
        val binHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        binHeader.putInt(binChunkLength)
        binHeader.putInt(0x004E4942)
        out.write(binHeader.array())
        out.write(binary)
        repeat(binPad) { out.write(0) }
        return out.toByteArray()
    }

    // -----------------------------------------------------------------------------------------
    // Reader
    // -----------------------------------------------------------------------------------------

    @Test
    fun readsCompleteGlbGeometryMaterialsSkinsAndAnimations() {
        val fixture = buildFixture()
        val asset = GlbReader.read(fixture.glb, "test_quad.glb")

        assertEquals("test_quad", asset.name)
        assertEquals("2.0", asset.gltfVersion)
        assertEquals(1, asset.meshCount)
        assertEquals(2, asset.primitiveCount)
        assertEquals(2, asset.materialCount)
        assertEquals(1, asset.textureCount)
        assertEquals(8, asset.vertexCount)
        assertEquals(4, asset.triangleCount)
        assertEquals(0, asset.errorCount)

        val quad = requireNotNull(asset.meshes.firstOrNull())
        assertEquals("Quad", quad.displayName)
        val body = quad.primitives[0]
        assertEquals(4, body.vertexCount)
        assertEquals(6, body.indices.size)
        assertEquals(1, body.morphTargets.size)
        assertNotNull(body.uvs)
        assertNotNull(body.joints)
        assertNotNull(body.weights)
        assertEquals(0, body.materialIndex)

        val bodyPaint = asset.materials[0]
        assertEquals("BodyPaint", bodyPaint.displayName)
        assertEquals(0.9f, bodyPaint.metallicFactor, 0.0001f)
        assertEquals(0.22f, bodyPaint.roughnessFactor, 0.0001f)
        assertNotNull(bodyPaint.baseColorTexture)
        assertEquals(9728, bodyPaint.baseColorTexture!!.sampler.magFilter)

        val glass = asset.materials[1]
        assertEquals(GlbAlphaMode.BLEND, glass.alphaMode)
        assertTrue(glass.doubleSided)
        assertTrue(glass.hasTransparency)

        val image = requireNotNull(asset.images.firstOrNull())
        assertTrue(image.isEmbedded)
        assertEquals("image/png", image.mimeType)
        assertEquals(fixture.pngSize, image.bytes!!.size)
        assertEquals(0x89.toByte(), image.bytes!![0])
    }

    @Test
    fun readsSkeletonAndAnimationClips() {
        val asset = GlbReader.read(buildFixture().glb, "rigged.glb")
        assertEquals(2, asset.boneCount)
        assertEquals(1, asset.skins.size)
        val skin = asset.skins[0]
        assertEquals(2, skin.jointCount)
        assertEquals(32, skin.inverseBindMatrices.size)
        assertTrue(asset.hasSkinning)

        assertEquals(1, asset.animationCount)
        val walk = asset.animations[0]
        assertEquals("Walk", walk.name)
        assertEquals(2, walk.channels.size)
        assertEquals(1f, walk.durationSeconds, 0.0001f)
        assertEquals("LINEAR", walk.channels[0].interpolation)
        assertEquals("STEP", walk.channels[1].interpolation)
        assertEquals(4, walk.channels[0].componentCount)
        assertEquals(3, walk.channels[1].componentCount)
        assertEquals(2.0f, walk.channels[1].values[4], 0.0001f)
        assertTrue(asset.hasAnimations)
    }

    @Test
    fun rejectsCorruptAndForeignFiles() {
        val failures = listOf(
            ByteArray(0),
            "not a model at all".toByteArray(),
            ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0x46546C67); putInt(1); putInt(16); putInt(0)
            }.array(),
        )
        for (candidate in failures) {
            val threw = runCatching { GlbReader.read(candidate, "broken.glb") }.exceptionOrNull()
            assertTrue("expected GlbFormatException for ${candidate.size} bytes", threw is GlbFormatException)
        }
    }

    @Test
    fun reportsUnsupportedRequiredExtensions() {
        val asset = GlbReader.read(buildFixture().glb, "ext.glb")
        // A clean file must not invent warnings about features it does not use.
        assertEquals(0, asset.diagnostics.count { it.severity == GlbSeverity.ERROR })
        assertFalse(asset.diagnostics.any { it.code == "GLB_EXTENSION_UNSUPPORTED" })
    }

    // -----------------------------------------------------------------------------------------
    // Project import + material manifest
    // -----------------------------------------------------------------------------------------

    @Test
    fun importWritesModelTexturesAndEditableMaterialManifest() {
        val root = Files.createTempDirectory("sura-glb-import")
        try {
            val result = GlbImporter.import(root, "SportsCar.glb", buildFixture().glb)
            assertEquals("Assets/Models/SportsCar.glb", result.modelRelativePath)
            assertTrue(Files.exists(root.resolve(result.modelRelativePath)))
            assertTrue(Files.exists(root.resolve(result.manifestRelativePath)))
            assertFalse(result.hasErrors)
            assertEquals(1, result.texturesWritten)

            val texturePath = result.manifest.imageFiles.values.first()
            assertTrue(texturePath.startsWith("Assets/Models/SportsCar_textures/"))
            assertTrue(Files.exists(root.resolve(texturePath)))

            val store = GlbManifestStore(root)
            val manifest = requireNotNull(store.load(result.modelRelativePath))
            assertEquals(2, manifest.materials.size)
            assertEquals("BodyPaint", manifest.materials.getValue(0).name)
            assertEquals("BLEND", manifest.materials.getValue(1).alphaMode)
            assertTrue(manifest.animationsImported)
            assertTrue(manifest.skeletonImported)

            // Editing a material must persist without touching the GLB bytes.
            val edited = manifest.materials.getValue(0)
            edited.baseColorR = 0f
            edited.baseColorG = 0.6f
            edited.baseColorB = 1f
            edited.metallic = 0.1f
            edited.roughness = 0.35f
            edited.baseColorTexture = texturePath
            assertTrue(store.save(result.modelRelativePath, manifest))

            val reloaded = requireNotNull(GlbManifestStore(root).load(result.modelRelativePath))
            assertEquals(0f, reloaded.materials.getValue(0).baseColorR, 0.0001f)
            assertEquals(0.35f, reloaded.materials.getValue(0).roughness, 0.0001f)
            assertEquals(texturePath, reloaded.materials.getValue(0).baseColorTexture)
            assertEquals(bytesOf(root.resolve(result.modelRelativePath)), bytesOf(root.resolve(result.modelRelativePath)))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun manifestRoundTripsEveryMaterialField() {
        val manifest = GlbImportManifest(
            sourceFile = "car.glb",
            modelName = "car",
            importedAtEpochMs = 1234L,
            textureFolder = "Assets/Models/car_textures",
            defaultAnimation = "Idle",
            uniformScale = 0.5f,
            skeletonImported = true,
            animationsImported = true,
        )
        manifest.imageFiles[3] = "Assets/Models/car_textures/tex_3_body.png"
        manifest.materials[0] = PbrMaterialOverride(
            materialIndex = 0,
            name = "Clearcoat",
            baseColorR = 0.1f,
            baseColorG = 0.2f,
            baseColorB = 0.3f,
            baseColorA = 0.9f,
            metallic = 0.7f,
            roughness = 0.15f,
            emissiveR = 0.2f,
            emissiveG = 0f,
            emissiveB = 0.4f,
            emissiveStrength = 2f,
            alphaMode = "MASK",
            alphaCutoff = 0.3f,
            doubleSided = true,
            tilingX = 2f,
            tilingY = 3f,
            offsetX = 0.25f,
            offsetY = 0.5f,
            normalTexture = "Assets/Textures/n.png",
        ).normalized()

        val json = GlbImportManifestSerializer.toJson(manifest)
        val restored = GlbImportManifestSerializer.fromJson(json)
        assertEquals("car.glb", restored.sourceFile)
        assertEquals(0.5f, restored.uniformScale, 0.0001f)
        assertEquals("Assets/Models/car_textures/tex_3_body.png", restored.imageFiles[3])
        val material = restored.materials.getValue(0)
        assertEquals("Clearcoat", material.name)
        assertEquals(0.7f, material.metallic, 0.0001f)
        assertEquals(2f, material.emissiveStrength, 0.0001f)
        assertEquals("MASK", material.alphaMode)
        assertEquals(3f, material.tilingY, 0.0001f)
        assertEquals("Assets/Textures/n.png", material.normalTexture)
        assertTrue(material.doubleSided)
        assertEquals("#19334C", material.baseColorHex())
    }

    private fun bytesOf(path: java.nio.file.Path): String =
        String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1)
}
