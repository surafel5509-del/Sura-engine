package com.suraengine.core.scene

import com.suraengine.core.components.SkyPreset
import com.suraengine.core.components.SuraComponent
import com.suraengine.core.components.TransformComponent
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.MathUtil
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

enum class SceneTransitionType {
    NONE,
    FADE_BLACK,
    CROSS_DISSOLVE,
    SLIDE_LEFT,
}

data class WorldTransform(
    val position: Vec3,
    val rotationEuler: Vec3,
    val scale: Vec3,
)

class Scene(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "MainScene",
    var schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    var dimensionMode: DimensionMode = DimensionMode.MODE_2D,
    var gravity2D: Vec2 = Vec2(0f, -9.81f),
    var gravity3D: Vec3 = Vec3(0f, -18.0f, 0f),
    var ambientLight: ColorRgba = ColorRgba(0.38f, 0.42f, 0.48f, 1f),
    var clearColor: ColorRgba = ColorRgba.CHARCOAL_BG,
    var skyPreset: SkyPreset = SkyPreset.SUNNY_DAY,
    var skyTopColor: ColorRgba = ColorRgba.fromHex("#1F5FD1"),
    var skyHorizonColor: ColorRgba = ColorRgba.fromHex("#9BD0FF"),
    var skyGroundColor: ColorRgba = ColorRgba.fromHex("#2C3440"),
    var sunAzimuthDeg: Float = 38f,
    var sunElevationDeg: Float = 42f,
    var shadowsEnabled: Boolean = true,
    var fogEnabled: Boolean = false,
    var fogColor: ColorRgba = ColorRgba.fromHex("#9BD0FF"),
    var fogDensity: Float = 0.014f,
    var fogStart: Float = 28f,
    var fogEnd: Float = 165f,
    var transitionType: SceneTransitionType = SceneTransitionType.FADE_BLACK,
    var transitionDuration: Float = 0.35f,
) {
    fun applySkyPreset(preset: SkyPreset) {
        skyPreset = preset
        when (preset) {
            SkyPreset.SUNNY_DAY -> {
                skyTopColor = ColorRgba.fromHex("#1B5CD4")
                skyHorizonColor = ColorRgba.fromHex("#A5D8FF")
                skyGroundColor = ColorRgba.fromHex("#3A493D")
                ambientLight = ColorRgba(0.45f, 0.48f, 0.54f, 1f)
                clearColor = ColorRgba.fromHex("#6DB3F8")
                fogColor = ColorRgba.fromHex("#A8D5FA")
                sunAzimuthDeg = 42f
                sunElevationDeg = 48f
            }
            SkyPreset.GOLDEN_SUNSET -> {
                skyTopColor = ColorRgba.fromHex("#1C2E63")
                skyHorizonColor = ColorRgba.fromHex("#FF8F4C")
                skyGroundColor = ColorRgba.fromHex("#2E2630")
                ambientLight = ColorRgba(0.48f, 0.36f, 0.34f, 1f)
                clearColor = ColorRgba.fromHex("#E07C4A")
                fogColor = ColorRgba.fromHex("#E89260")
                sunAzimuthDeg = 28f
                sunElevationDeg = 16f
            }
            SkyPreset.NIGHT_STARFIELD -> {
                skyTopColor = ColorRgba.fromHex("#070B18")
                skyHorizonColor = ColorRgba.fromHex("#15223B")
                skyGroundColor = ColorRgba.fromHex("#0A0D14")
                ambientLight = ColorRgba(0.16f, 0.20f, 0.30f, 1f)
                clearColor = ColorRgba.fromHex("#0A101E")
                fogColor = ColorRgba.fromHex("#111B30")
                sunAzimuthDeg = 140f
                sunElevationDeg = 32f
            }
            SkyPreset.OVERCAST_STUDIO -> {
                skyTopColor = ColorRgba.fromHex("#465060")
                skyHorizonColor = ColorRgba.fromHex("#8894A4")
                skyGroundColor = ColorRgba.fromHex("#282D36")
                ambientLight = ColorRgba(0.50f, 0.52f, 0.56f, 1f)
                clearColor = ColorRgba.fromHex("#636E7E")
                fogColor = ColorRgba.fromHex("#8590A0")
                sunAzimuthDeg = 55f
                sunElevationDeg = 60f
            }
            SkyPreset.CYBERPUNK_NEON -> {
                skyTopColor = ColorRgba.fromHex("#12062B")
                skyHorizonColor = ColorRgba.fromHex("#7A1D7E")
                skyGroundColor = ColorRgba.fromHex("#090A18")
                ambientLight = ColorRgba(0.26f, 0.20f, 0.38f, 1f)
                clearColor = ColorRgba.fromHex("#1B0B36")
                fogColor = ColorRgba.fromHex("#421459")
                sunAzimuthDeg = 15f
                sunElevationDeg = 22f
            }
        }
    }
    val rootIds: MutableList<String> = mutableListOf()
    val objects: LinkedHashMap<String, GameObject> = LinkedHashMap()

    fun createObject(
        name: String = "GameObject",
        parentId: String? = null,
        components: List<SuraComponent> = emptyList(),
        position: Vec3 = Vec3.ZERO,
    ): GameObject {
        val obj = GameObject(name = name)
        obj.transform.position = position.copyOf()
        for (c in components) {
            if (c is TransformComponent) {
                obj.transform.position = c.position.copyOf()
                obj.transform.rotationEuler = c.rotationEuler.copyOf()
                obj.transform.scale = c.scale.copyOf()
            } else {
                obj.addComponent(c)
            }
        }
        return addObject(obj, parentId)
    }

    fun addObject(obj: GameObject, parentId: String? = obj.parentId): GameObject {
        objects[obj.id] = obj
        val validParent = if (parentId != null && objects.containsKey(parentId) && parentId != obj.id) {
            parentId
        } else {
            null
        }
        obj.parentId = validParent
        if (validParent == null) {
            if (!rootIds.contains(obj.id)) rootIds.add(obj.id)
        } else {
            val parent = objects[validParent]!!
            if (!parent.childIds.contains(obj.id)) parent.childIds.add(obj.id)
        }
        return obj
    }

    fun getObject(id: String): GameObject? = objects[id]

    fun findByName(name: String): GameObject? = objects.values.firstOrNull { it.name == name }

    fun findByTag(tag: String): List<GameObject> = objects.values.filter { it.tag == tag }

    fun search(query: String): List<GameObject> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return allInHierarchyOrder()
        return allInHierarchyOrder().filter {
            it.name.lowercase().contains(q) ||
                it.tag.lowercase().contains(q) ||
                it.components.any { c -> c.typeId.lowercase().contains(q) }
        }
    }

    fun isActiveInHierarchy(id: String): Boolean {
        var current = objects[id] ?: return false
        val visited = HashSet<String>()
        while (true) {
            if (!current.active) return false
            val pid = current.parentId ?: return true
            if (!visited.add(pid)) return false
            current = objects[pid] ?: return true
        }
    }

    fun deleteObject(id: String): List<GameObject> {
        val target = objects[id] ?: return emptyList()
        val removed = mutableListOf<GameObject>()
        collectSubtree(id, removed)

        val pid = target.parentId
        if (pid == null) {
            rootIds.remove(id)
        } else {
            objects[pid]?.childIds?.remove(id)
        }
        for (obj in removed) {
            objects.remove(obj.id)
        }
        return removed
    }

    private fun collectSubtree(id: String, out: MutableList<GameObject>) {
        val obj = objects[id] ?: return
        out.add(obj)
        for (childId in obj.childIds.toList()) {
            collectSubtree(childId, out)
        }
    }

    fun duplicateObject(id: String): GameObject? {
        val source = objects[id] ?: return null
        val idMap = LinkedHashMap<String, String>()
        val subtree = mutableListOf<GameObject>()
        collectSubtree(id, subtree)
        for (orig in subtree) {
            idMap[orig.id] = UUID.randomUUID().toString()
        }
        for (orig in subtree) {
            val newId = idMap[orig.id]!!
            val copy = orig.deepCopy(newId = newId)
            if (orig.id == source.id) {
                copy.name = "${orig.name} (Copy)"
                copy.parentId = orig.parentId
                copy.transform.position = copy.transform.position + Vec3(0.5f, 0f, 0f)
            } else {
                copy.parentId = idMap[orig.parentId]
            }
            copy.childIds.clear()
            for (cid in orig.childIds) {
                idMap[cid]?.let { copy.childIds.add(it) }
            }
            objects[copy.id] = copy
        }
        val rootCopy = objects[idMap[source.id]!!]!!
        if (rootCopy.parentId == null) {
            val idx = rootIds.indexOf(source.id)
            if (idx >= 0) rootIds.add(idx + 1, rootCopy.id) else rootIds.add(rootCopy.id)
        } else {
            val parent = objects[rootCopy.parentId]
            if (parent != null) {
                val idx = parent.childIds.indexOf(source.id)
                if (idx >= 0) parent.childIds.add(idx + 1, rootCopy.id) else parent.childIds.add(rootCopy.id)
            }
        }
        return rootCopy
    }

    fun renameObject(id: String, newName: String): Boolean {
        val obj = objects[id] ?: return false
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        obj.name = trimmed
        return true
    }

    fun reparentObject(id: String, newParentId: String?): Boolean {
        val obj = objects[id] ?: return false
        if (newParentId == id) return false
        if (newParentId != null) {
            if (!objects.containsKey(newParentId)) return false
            if (isDescendant(potentialDescendantId = newParentId, ancestorId = id)) return false
        }
        val oldParentId = obj.parentId
        if (oldParentId == newParentId) return true

        if (oldParentId == null) {
            rootIds.remove(id)
        } else {
            objects[oldParentId]?.childIds?.remove(id)
        }

        obj.parentId = newParentId
        if (newParentId == null) {
            if (!rootIds.contains(id)) rootIds.add(id)
        } else {
            val newParent = objects[newParentId]!!
            if (!newParent.childIds.contains(id)) newParent.childIds.add(id)
        }
        return true
    }

    fun reorderObject(id: String, targetIndex: Int): Boolean {
        val obj = objects[id] ?: return false
        val list = if (obj.parentId == null) rootIds else objects[obj.parentId]?.childIds ?: return false
        val currentIdx = list.indexOf(id)
        if (currentIdx < 0) return false
        list.removeAt(currentIdx)
        val clamped = targetIndex.coerceIn(0, list.size)
        list.add(clamped, id)
        return true
    }

    fun isDescendant(potentialDescendantId: String, ancestorId: String): Boolean {
        var current = objects[potentialDescendantId]
        val visited = HashSet<String>()
        while (current != null) {
            val pid = current.parentId ?: return false
            if (pid == ancestorId) return true
            if (!visited.add(pid)) return false
            current = objects[pid]
        }
        return false
    }

    fun getDepth(id: String): Int {
        var depth = 0
        var current = objects[id]
        val visited = HashSet<String>()
        while (current?.parentId != null) {
            val pid = current.parentId!!
            if (!visited.add(pid)) break
            depth++
            current = objects[pid]
        }
        return depth
    }

    fun allInHierarchyOrder(): List<GameObject> {
        val result = mutableListOf<GameObject>()
        val visited = HashSet<String>()
        fun walk(id: String) {
            if (!visited.add(id)) return
            val obj = objects[id] ?: return
            result.add(obj)
            for (cid in obj.childIds) {
                walk(cid)
            }
        }
        for (rid in rootIds) walk(rid)
        // Include any orphans defensively
        for (id in objects.keys) {
            if (!visited.contains(id)) walk(id)
        }
        return result
    }

    fun getWorldTransform(id: String): WorldTransform {
        val chain = mutableListOf<GameObject>()
        var current = objects[id]
        val visited = HashSet<String>()
        while (current != null && visited.add(current.id)) {
            chain.add(current)
            current = current.parentId?.let { objects[it] }
        }
        chain.reverse()

        var pos = Vec3.ZERO
        var rot = Vec3.ZERO
        var scale = Vec3.ONE

        for (node in chain) {
            val t = node.transform
            // Apply parent's Z-rotation (2D/3D yaw-roll base) and scale to local offset
            val scaledLocal = Vec3(t.position.x * scale.x, t.position.y * scale.y, t.position.z * scale.z)
            val radZ = rot.z * MathUtil.DEG_TO_RAD
            val cosZ = cos(radZ.toDouble()).toFloat()
            val sinZ = sin(radZ.toDouble()).toFloat()
            val rotatedX = scaledLocal.x * cosZ - scaledLocal.y * sinZ
            val rotatedY = scaledLocal.x * sinZ + scaledLocal.y * cosZ
            pos = Vec3(pos.x + rotatedX, pos.y + rotatedY, pos.z + scaledLocal.z)
            rot = rot + t.rotationEuler
            scale = Vec3(scale.x * t.scale.x, scale.y * t.scale.y, scale.z * t.scale.z)
        }
        return WorldTransform(pos, rot, scale)
    }

    fun deepCopy(): Scene {
        val copy = Scene(
            id = id,
            name = name,
            schemaVersion = schemaVersion,
            dimensionMode = dimensionMode,
            gravity2D = gravity2D.copyOf(),
            gravity3D = gravity3D.copyOf(),
            ambientLight = ambientLight.copyOf(),
            clearColor = clearColor.copyOf(),
            skyPreset = skyPreset,
            skyTopColor = skyTopColor.copyOf(),
            skyHorizonColor = skyHorizonColor.copyOf(),
            skyGroundColor = skyGroundColor.copyOf(),
            sunAzimuthDeg = sunAzimuthDeg,
            sunElevationDeg = sunElevationDeg,
            shadowsEnabled = shadowsEnabled,
            fogEnabled = fogEnabled,
            fogColor = fogColor.copyOf(),
            fogDensity = fogDensity,
            fogStart = fogStart,
            fogEnd = fogEnd,
            transitionType = transitionType,
            transitionDuration = transitionDuration,
        )
        copy.rootIds.addAll(rootIds)
        for ((k, v) in objects) {
            copy.objects[k] = v.deepCopy()
        }
        return copy
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class PrefabAsset(
    val name: String,
    val rootObjectId: String,
    val objects: List<GameObject>,
) {
    fun instantiateInto(scene: Scene, parentId: String? = null, position: Vec3? = null): GameObject? {
        if (objects.isEmpty()) return null
        val idMap = LinkedHashMap<String, String>()
        for (o in objects) idMap[o.id] = UUID.randomUUID().toString()
        val copies = LinkedHashMap<String, GameObject>()
        for (orig in objects) {
            val nid = idMap[orig.id]!!
            val c = orig.deepCopy(newId = nid)
            c.parentId = if (orig.id == rootObjectId) parentId else idMap[orig.parentId]
            c.childIds.clear()
            for (cid in orig.childIds) idMap[cid]?.let { c.childIds.add(it) }
            if (orig.id == rootObjectId && position != null) {
                c.transform.position = position.copyOf()
            }
            copies[nid] = c
        }
        for (c in copies.values) {
            scene.objects[c.id] = c
        }
        val rootCopy = copies[idMap[rootObjectId]] ?: return null
        if (parentId == null) {
            scene.rootIds.add(rootCopy.id)
        } else {
            scene.objects[parentId]?.childIds?.add(rootCopy.id)
        }
        return rootCopy
    }

    companion object {
        fun fromSceneSubtree(scene: Scene, rootId: String, name: String): PrefabAsset? {
            val root = scene.getObject(rootId) ?: return null
            val list = mutableListOf<GameObject>()
            fun collect(id: String) {
                val obj = scene.getObject(id) ?: return
                val copy = obj.deepCopy()
                if (id == rootId) copy.parentId = null
                list.add(copy)
                for (c in obj.childIds) collect(c)
            }
            collect(root.id)
            return PrefabAsset(name = name, rootObjectId = rootId, objects = list)
        }
    }
}
