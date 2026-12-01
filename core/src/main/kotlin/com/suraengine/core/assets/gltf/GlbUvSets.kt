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
        wanted >= 2 -> if (uvs.isUsable()) uvs else uvs2
        wanted == 1 -> if (uvs2.isUsable()) uvs2 else uvs
        else -> if (uvs.isUsable()) uvs else uvs2
    }
}

/**
 * A UV array that is missing (or was declared without a backing bufferView and therefore decoded as
 * all zeros) must not win over a real channel — sampling it would smear the texture.
 */
private fun FloatArray?.isUsable(): Boolean {
    if (this == null || isEmpty()) return false
    for (value in this) {
        if (value != 0f) return true
    }
    return false
}
