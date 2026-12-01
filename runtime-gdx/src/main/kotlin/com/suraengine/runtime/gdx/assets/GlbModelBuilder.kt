package com.suraengine.runtime.gdx.assets

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.suraengine.core.assets.gltf.GlbAlphaMode
import com.suraengine.core.assets.gltf.GlbAsset
import com.suraengine.core.assets.gltf.GlbImportManifest
import com.suraengine.core.assets.gltf.GlbMaterial
import com.suraengine.core.assets.gltf.GlbPrimitive
import com.suraengine.core.assets.gltf.GlbTextureRef
import com.suraengine.core.assets.gltf.PbrMaterialOverride
import com.suraengine.core.assets.gltf.uvFor

/**
 * Turns a parsed [GlbAsset] into a real libGDX [Model] the existing G3D renderer can draw.
 *
 * - one mesh part per glTF primitive, each with its own material slot (multi-material models keep
 *   the original assignment);
 * - node hierarchy, TRS and names preserved so animation channels can target real nodes;
 * - sampler wrap/filter and embedded textures honoured;
 * - alpha modes, double-sided flags, emissive/occlusion/normal maps and material overrides applied;
 * - skinned primitives keep joint/weight data for the CPU skinner.
 */
object GlbModelBuilder {

    /** Resolves textures for a material — implemented by `GdxAssetCache`. */
    interface TextureResolver {
        fun forRef(ref: GlbTextureRef?): Texture?
        fun forPath(projectRelativePath: String?): Texture?
    }

    data class VertexLayout(
        val floatsPerVertex: Int,
        val positionOffset: Int,
        val normalOffset: Int,
        val uvOffset: Int,
        val hasColors: Boolean,
    )

    data class SkinnedPrimitive(
        val mesh: Mesh,
        val layout: VertexLayout,
        val baseVertices: FloatArray,
        val joints: IntArray,
        val weights: FloatArray,
        val jointNodeIds: IntArray,
        val inverseBindMatrices: FloatArray,
        val skinIndex: Int,
    )

    data class BuiltGlbModel(
        val model: Model,
        val asset: GlbAsset,
        val meshes: List<Mesh>,
        val nodeIds: List<String>,
        val nodeNameById: Map<Int, String>,
        val skinned: List<SkinnedPrimitive>,
    )

    private class PendingPrimitive(
        val partId: String,
        val vertices: FloatArray,
        val layout: VertexLayout,
        val primitive: GlbPrimitive,
        val skinIndex: Int,
        val nodeIndex: Int,
    )

    fun build(
        asset: GlbAsset,
        manifest: GlbImportManifest?,
        textures: TextureResolver,
    ): BuiltGlbModel {
        val builder = ModelBuilder()
        builder.begin()
        val flipV = manifest?.flipV == true

        val materials = asset.materials.map { material -> buildMaterial(material, manifest?.materials?.get(material.index), textures) }
        val fallbackMaterial = Material(ColorAttribute.createDiffuse(Color.WHITE))

        val names = HashMap<Int, String>()
        val used = HashSet<String>()
        asset.nodes.forEach { node ->
            val base = "${node.displayName}_${node.index}"
            var candidate = base
            var counter = 1
            while (!used.add(candidate)) candidate = "${base}_${counter++}"
            names[node.index] = candidate
        }

        val pending = mutableListOf<PendingPrimitive>()
        val ordered = asset.nodes.sortedBy { it.index }
        val created = arrayOfNulls<Node>(asset.nodes.size.coerceAtLeast(1))
        for (node in ordered) {
            val name = names[node.index] ?: continue
            val nodeRef: Node = builder.node()
            nodeRef.id = name
            created[node.index] = nodeRef
            nodeRef.translation.set(node.translation[0], node.translation[1], node.translation[2])
            nodeRef.rotation.set(node.rotation[0], node.rotation[1], node.rotation[2], node.rotation[3])
            nodeRef.scale.set(node.scale[0], node.scale[1], node.scale[2])

            if (node.meshIndex < 0) continue
            val mesh = asset.meshes.getOrNull(node.meshIndex) ?: continue
            mesh.primitives.forEachIndexed { primIndex, primitive ->
                if (primitive.positions.size < 9) return@forEachIndexed
                val material = materials.getOrNull(primitive.materialIndex) ?: fallbackMaterial
                val partId = "${name}_p$primIndex"
                val uvSource = uvSourceFor(primitive, asset.materials.getOrNull(primitive.materialIndex))
                val layout = uploadPrimitive(builder, partId, primitive, material, uvSource, flipV) ?: return@forEachIndexed
                pending.add(
                    PendingPrimitive(
                        partId = partId,
                        vertices = layout.first,
                        layout = layout.second,
                        primitive = primitive,
                        skinIndex = node.skinIndex,
                        nodeIndex = node.index,
                    ),
                )
            }
        }

        val model = builder.end()
        // Rebuild the glTF node hierarchy on the finished model (ModelBuilder only exposes flat nodes).
        val byId = HashMap<String, Node>()
        for (i in 0 until model.nodes.size) {
            val n = model.nodes.get(i)
            byId[n.id] = n
        }
        for (node in ordered) {
            val parent = asset.nodes.firstOrNull { it.children.contains(node.index) } ?: continue
            val parentName = names[parent.index] ?: continue
            val childName = names[node.index] ?: continue
            val parentNode = byId[parentName] ?: continue
            val childNode = byId[childName] ?: continue
            if (childNode.parent == null) parentNode.addChild(childNode)
        }
        val parts = collectMeshParts(model)
        val meshes = parts.map { it.second }

        val glbSkinned = pending.mapNotNull { entry ->
            val skin = asset.skins.getOrNull(entry.skinIndex) ?: return@mapNotNull null
            val joints = entry.primitive.joints ?: return@mapNotNull null
            val weights = entry.primitive.weights ?: return@mapNotNull null
            val mesh = parts.firstOrNull { it.first == entry.partId }?.second ?: return@mapNotNull null
            SkinnedPrimitive(
                mesh = mesh,
                layout = entry.layout,
                baseVertices = entry.vertices.copyOf(),
                joints = joints,
                weights = weights,
                jointNodeIds = skin.joints,
                inverseBindMatrices = skin.inverseBindMatrices,
                skinIndex = skin.index,
            )
        }

        return BuiltGlbModel(
            model = model,
            asset = asset,
            meshes = meshes,
            nodeIds = asset.nodes.mapNotNull { names[it.index] },
            nodeNameById = names.toMap(),
            skinned = glbSkinned,
        )
    }

    /** Walks the finished model's node parts to expose the real Mesh instances (for skinning). */
    private fun collectMeshParts(model: Model): List<Pair<String, Mesh>> {
        val out = mutableListOf<Pair<String, Mesh>>()
        for (i in 0 until model.nodes.size) {
            val node = model.nodes.get(i)
            for (p in 0 until node.parts.size) {
                val part = node.parts.get(p)
                out.add(part.meshPart.id to part.meshPart.mesh)
            }
        }
        return out
    }

    // -----------------------------------------------------------------------------------------
    // Geometry
    // -----------------------------------------------------------------------------------------

    /**
     * Picks the UV channel the material actually references.
     *
     * glTF texture infos carry a `texCoord` index; characters exported from Blender/DCC tools often
     * put the base colour atlas on TEXCOORD_1 (UV1) and a lightmap/bake on TEXCOORD_0. Sampling the
     * wrong channel makes the texture look scrambled and mirrored, which is exactly the "hair is
     * scattered / face is on the back" symptom.
     */
    private fun uvSourceFor(primitive: GlbPrimitive, material: GlbMaterial?): FloatArray? =
        primitive.uvFor(material)

    private fun uploadPrimitive(
        builder: ModelBuilder,
        id: String,
        primitive: GlbPrimitive,
        material: Material,
        uvSource: FloatArray?,
        flipV: Boolean,
    ): Pair<FloatArray, VertexLayout>? {
        val vertexCount = primitive.vertexCount
        if (vertexCount <= 0) return null

        val colors = primitive.colors
        val hasColors = colors != null && colors.size >= vertexCount * 3
        val colorsAreRgb = colors != null && colors.size == vertexCount * 3

        val floatsPerVertex = 3 + (if (hasColors) 4 else 0) + 3 + 2
        val vertices = FloatArray(vertexCount * floatsPerVertex)
        var o = 0
        for (v in 0 until vertexCount) {
            vertices[o++] = primitive.positions[v * 3]
            vertices[o++] = primitive.positions[v * 3 + 1]
            vertices[o++] = primitive.positions[v * 3 + 2]
            if (hasColors) {
                val c = colors!!
                if (colorsAreRgb) {
                    vertices[o++] = c[v * 3]
                    vertices[o++] = c[v * 3 + 1]
                    vertices[o++] = c[v * 3 + 2]
                    vertices[o++] = 1f
                } else {
                    vertices[o++] = c[v * 4]
                    vertices[o++] = c[v * 4 + 1]
                    vertices[o++] = c[v * 4 + 2]
                    vertices[o++] = c[v * 4 + 3]
                }
            }
            val n = primitive.normals
            if (n != null && n.size >= (v + 1) * 3) {
                vertices[o++] = n[v * 3]
                vertices[o++] = n[v * 3 + 1]
                vertices[o++] = n[v * 3 + 2]
            } else {
                vertices[o++] = 0f
                vertices[o++] = 1f
                vertices[o++] = 0f
            }
            val uv = uvSource
            if (uv != null && uv.size >= (v + 1) * 2) {
                vertices[o++] = uv[v * 2]
                // libGDX uploads pixmap row 0 at v = 0 (same top-left origin as glTF), so UVs are
                // used as authored unless the import explicitly asked for a flip.
                vertices[o++] = if (flipV) 1f - uv[v * 2 + 1] else uv[v * 2 + 1]
            }
        }

        val attributeMask = VertexAttributes.Usage.Position or
            (if (hasColors) VertexAttributes.Usage.ColorUnpacked else 0) or
            VertexAttributes.Usage.Normal or
            VertexAttributes.Usage.TextureCoordinates

        val part = builder.part(id, GL20.GL_TRIANGLES, attributeMask.toLong(), material)
        var read = 0
        for (v in 0 until vertexCount) {
            val x = vertices[read]
            val y = vertices[read + 1]
            val z = vertices[read + 2]
            read += 3
            var r = 1f
            var g = 1f
            var b = 1f
            var a = 1f
            if (hasColors) {
                r = vertices[read]
                g = vertices[read + 1]
                b = vertices[read + 2]
                a = vertices[read + 3]
                read += 4
            }
            val nx = vertices[read]
            val ny = vertices[read + 1]
            val nz = vertices[read + 2]
            read += 3
            val u = vertices[read]
            val vv = vertices[read + 1]
            read += 2
            if (hasColors) {
                part.vertex(x, y, z, nx, ny, nz, u, vv, r, g, b, a)
            } else {
                part.vertex(x, y, z, nx, ny, nz, u, vv)
            }
        }

        val indices = primitive.indices
        for (index in indices) {
            part.index(index.coerceIn(0, vertexCount - 1).toShort())
        }

        val colorFloats = if (hasColors) 4 else 0
        val layout = VertexLayout(
            floatsPerVertex = floatsPerVertex,
            positionOffset = 0,
            normalOffset = 3 + colorFloats,
            uvOffset = 3 + colorFloats + 3,
            hasColors = hasColors,
        )
        return vertices to layout
    }

    // -----------------------------------------------------------------------------------------
    // Materials
    // -----------------------------------------------------------------------------------------

    private fun buildMaterial(
        glb: GlbMaterial,
        override: PbrMaterialOverride?,
        textures: TextureResolver,
    ): Material {
        val material = Material()
        material.id = glb.displayName

        val baseR = override?.baseColorR ?: glb.baseColorFactor.getOrElse(0) { 1f }
        val baseG = override?.baseColorG ?: glb.baseColorFactor.getOrElse(1) { 1f }
        val baseB = override?.baseColorB ?: glb.baseColorFactor.getOrElse(2) { 1f }
        val alpha = (override?.baseColorA ?: glb.baseColorFactor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
        val metallic = (override?.metallic ?: glb.metallicFactor).coerceIn(0f, 1f)
        val roughness = (override?.roughness ?: glb.roughnessFactor).coerceIn(0f, 1f)
        val alphaMode = override?.alphaMode?.let { runCatching { GlbAlphaMode.valueOf(it) }.getOrNull() } ?: glb.alphaMode

        material.set(ColorAttribute.createDiffuse(baseR, baseG, baseB, alpha))
        val spec = (0.04f + metallic * 0.9f).coerceIn(0f, 1f)
        material.set(ColorAttribute.createSpecular(spec, spec, spec, 1f))
        material.set(FloatAttribute.createShininess((4f + (1f - roughness) * 124f).coerceIn(2f, 128f)))

        val emissive = override?.let { floatArrayOf(it.emissiveR, it.emissiveG, it.emissiveB) } ?: glb.emissiveFactor
        val emissiveStrength = (override?.emissiveStrength ?: glb.emissiveStrength).coerceIn(0f, 16f)
        if (emissive.any { it > 0.001f } || override != null) {
            material.set(
                ColorAttribute.createEmissive(
                    (emissive.getOrElse(0) { 0f } * emissiveStrength).coerceIn(0f, 8f),
                    (emissive.getOrElse(1) { 0f } * emissiveStrength).coerceIn(0f, 8f),
                    (emissive.getOrElse(2) { 0f } * emissiveStrength).coerceIn(0f, 8f),
                    1f,
                ),
            )
        }

        val tilingX = (override?.tilingX ?: 1f).coerceIn(0.01f, 64f)
        val tilingY = (override?.tilingY ?: 1f).coerceIn(0.01f, 64f)
        val offsetX = override?.offsetX ?: 0f
        val offsetY = override?.offsetY ?: 0f

        val baseRef = glb.baseColorTexture
        val baseTex = textures.forPath(override?.baseColorTexture) ?: textures.forRef(baseRef)
        baseTex?.let {
            val attribute = TextureAttribute.createDiffuse(it)
            // KHR_texture_transform (offset/scale) composes with the user's tiling from the manifest.
            attribute.offsetU = offsetX + (baseRef?.offsetU ?: 0f)
            attribute.offsetV = offsetY + (baseRef?.offsetV ?: 0f)
            attribute.scaleU = tilingX * (baseRef?.scaleU ?: 1f)
            attribute.scaleV = tilingY * (baseRef?.scaleV ?: 1f)
            material.set(attribute)
        }
        val normalRef = glb.normalTexture
        (textures.forPath(override?.normalTexture) ?: textures.forRef(normalRef))?.let {
            val attribute = TextureAttribute.createNormal(it)
            attribute.offsetU = offsetX + (normalRef?.offsetU ?: 0f)
            attribute.offsetV = offsetY + (normalRef?.offsetV ?: 0f)
            attribute.scaleU = tilingX * (normalRef?.scaleU ?: 1f)
            attribute.scaleV = tilingY * (normalRef?.scaleV ?: 1f)
            material.set(attribute)
        }
        (textures.forPath(override?.emissiveTexture) ?: textures.forRef(glb.emissiveTexture))?.let {
            material.set(TextureAttribute.createEmissive(it))
        }

        val doubleSided = override?.doubleSided ?: glb.doubleSided
        if (doubleSided) material.set(IntAttribute.createCullFace(GL20.GL_NONE))

        when (alphaMode) {
            GlbAlphaMode.BLEND -> material.set(BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, alpha))
            GlbAlphaMode.MASK -> material.set(FloatAttribute.createAlphaTest(override?.alphaCutoff ?: glb.alphaCutoff))
            GlbAlphaMode.OPAQUE -> Unit
        }
        if (override?.unlit == true || glb.unlit) {
            material.set(ColorAttribute.createSpecular(0f, 0f, 0f, 1f))
            material.set(FloatAttribute.createShininess(1f))
        }
        return material
    }
}
