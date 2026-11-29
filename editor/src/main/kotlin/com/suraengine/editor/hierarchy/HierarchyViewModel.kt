package com.suraengine.editor.hierarchy

import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene

data class HierarchyRow(
    val id: String,
    val name: String,
    val depth: Int,
    val active: Boolean,
    val activeInHierarchy: Boolean,
    val hasChildren: Boolean,
    val expanded: Boolean,
    val selected: Boolean,
    val primaryBadge: String,
)

class HierarchyTreeModel {
    private val collapsedIds = HashSet<String>()
    var searchQuery: String = ""

    fun toggleExpanded(objectId: String) {
        if (!collapsedIds.add(objectId)) {
            collapsedIds.remove(objectId)
        }
    }

    fun isExpanded(objectId: String): Boolean = !collapsedIds.contains(objectId)

    fun buildVisibleRows(scene: Scene, selectedIds: Set<String>): List<HierarchyRow> {
        val q = searchQuery.trim().lowercase()
        if (q.isNotEmpty()) {
            return scene.search(q).map { obj ->
                toRow(scene, obj, depth = 0, selectedIds = selectedIds)
            }
        }
        val rows = mutableListOf<HierarchyRow>()
        val visited = HashSet<String>()
        fun walk(id: String, depth: Int) {
            if (!visited.add(id)) return
            val obj = scene.getObject(id) ?: return
            rows.add(toRow(scene, obj, depth, selectedIds))
            if (isExpanded(id)) {
                for (cid in obj.childIds) walk(cid, depth + 1)
            }
        }
        for (rid in scene.rootIds) walk(rid, 0)
        return rows
    }

    private fun toRow(scene: Scene, obj: GameObject, depth: Int, selectedIds: Set<String>): HierarchyRow {
        val primaryBadge = obj.components.firstOrNull { it.typeId != "Transform" }?.typeId ?: "Empty"
        return HierarchyRow(
            id = obj.id,
            name = obj.name,
            depth = depth,
            active = obj.active,
            activeInHierarchy = scene.isActiveInHierarchy(obj.id),
            hasChildren = obj.childIds.isNotEmpty(),
            expanded = isExpanded(obj.id),
            selected = selectedIds.contains(obj.id),
            primaryBadge = primaryBadge,
        )
    }
}
