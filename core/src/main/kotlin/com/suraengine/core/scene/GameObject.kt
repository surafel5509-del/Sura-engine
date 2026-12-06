package com.suraengine.core.scene

import com.suraengine.core.components.ComponentRegistry
import com.suraengine.core.components.SuraComponent
import com.suraengine.core.components.TransformComponent
import java.util.UUID

class GameObject(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "GameObject",
    var active: Boolean = true,
    var tag: String = "Untagged",
    var layer: Int = 0,
    var parentId: String? = null,
    val childIds: MutableList<String> = mutableListOf(),
    val components: MutableList<SuraComponent> = mutableListOf(TransformComponent()),
    var prefabSourcePath: String? = null,
) {
    init {
        if (components.none { it is TransformComponent }) {
            components.add(0, TransformComponent())
        }
    }

    val transform: TransformComponent
        get() = components.first { it is TransformComponent } as TransformComponent

    inline fun <reified T : SuraComponent> getComponent(): T? =
        components.firstOrNull { it is T } as? T

    inline fun <reified T : SuraComponent> getComponentsOfType(): List<T> =
        components.filterIsInstance<T>()

    fun getComponentByTypeId(typeId: String): SuraComponent? =
        components.firstOrNull { it.typeId == typeId }

    fun addComponent(component: SuraComponent, registry: ComponentRegistry = ComponentRegistry.DEFAULT): Boolean {
        val descriptor = registry.get(component.typeId)
        val allowMultiple = descriptor?.allowMultiple ?: true
        if (!allowMultiple && components.any { it.typeId == component.typeId }) {
            return false
        }
        components.add(component)
        return true
    }

    fun removeComponent(component: SuraComponent): Boolean {
        if (component is TransformComponent) return false
        return components.remove(component)
    }

    fun removeComponentAt(index: Int): Boolean {
        if (index !in components.indices) return false
        if (components[index] is TransformComponent) return false
        components.removeAt(index)
        return true
    }

    fun deepCopy(newId: String = id): GameObject = GameObject(
        id = newId,
        name = name,
        active = active,
        tag = tag,
        layer = layer,
        parentId = parentId,
        childIds = childIds.toMutableList(),
        components = components.map { it.deepCopy() }.toMutableList(),
        prefabSourcePath = prefabSourcePath,
    )
}
