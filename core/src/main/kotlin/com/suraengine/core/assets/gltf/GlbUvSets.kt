package com.suraengine.core.assets.gltf

/**
 * The UV channel a primitive must upload for its material to sample correctly.
 *
 * glTF texture infos carry a `texCoord` index that selects TEXCOORD_0 / TEXCOORD_1. Exporters often
 * keep the base colour atlas on UV1 and a lightmap/bake on UV0, so blindly sampling channel 0 makes
 * textures appear scattered or mirrored across the mesh (a very common "hair texture is broken"
 * report). Surfaces that only provide channel 0 still work: the builder falls back to what exists.
 */
fun GlbMaterial.requiredUvSet(): Int {
    val refs = listOfNotNull(
        baseColorTexture,
        normalTexture,
        emissiveTexture,
        metallicRoughnessTexture,
        occlusionTexture,
    )
    return refs.maxOfOrNull { it.texCoord.coerceAtLeast(0) } ?: 0
}

/** Picks the UV array to upload for [this] primitive given its material. */
fun GlbPrimitive.uvFor(material: GlbMaterial?): FloatArray? {
    val wanted = material?.requiredUvSet() ?: 0
    return when {
        wanted >= 2 -> uvs ?: uvs2
        wanted == 1 -> uvs2 ?: uvs
        else -> uvs ?: uvs2
    }
}
