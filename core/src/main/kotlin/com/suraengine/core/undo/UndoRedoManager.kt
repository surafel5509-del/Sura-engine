package com.suraengine.core.undo

import com.suraengine.core.components.SuraComponent
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene

interface EditorCommand {
    val label: String
    fun execute()
    fun undo()
}

class UndoRedoManager(
    private val maxHistory: Int = 100,
) {
    private val undoStack = ArrayDeque<EditorCommand>()
    private val redoStack = ArrayDeque<EditorCommand>()
    private val listeners = mutableListOf<() -> Unit>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val nextUndoLabel: String? get() = undoStack.lastOrNull()?.label
    val nextRedoLabel: String? get() = redoStack.lastOrNull()?.label

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun execute(command: EditorCommand) {
        command.execute()
        undoStack.addLast(command)
        while (undoStack.size > maxHistory) undoStack.removeFirst()
        redoStack.clear()
        notifyListeners()
    }

    fun undo(): Boolean {
        val cmd = undoStack.removeLastOrNull() ?: return false
        cmd.undo()
        redoStack.addLast(cmd)
        notifyListeners()
        return true
    }

    fun redo(): Boolean {
        val cmd = redoStack.removeLastOrNull() ?: return false
        cmd.execute()
        undoStack.addLast(cmd)
        notifyListeners()
        return true
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        notifyListeners()
    }

    private fun notifyListeners() {
        for (l in listeners) l()
    }
}

class CreateObjectCommand(
    private val scene: Scene,
    private val obj: GameObject,
    private val parentId: String? = null,
) : EditorCommand {
    override val label: String = "Create ${obj.name}"
    override fun execute() {
        scene.addObject(obj.deepCopy(), parentId)
    }
    override fun undo() {
        scene.deleteObject(obj.id)
    }
}

class DeleteObjectCommand(
    private val scene: Scene,
    private val objectId: String,
) : EditorCommand {
    private var snapshot: List<GameObject> = emptyList()
    private var rootIndex: Int = -1
    private var childIndex: Int = -1
    private var parentId: String? = null
    override val label: String = "Delete ${scene.getObject(objectId)?.name ?: "Object"}"

    override fun execute() {
        val target = scene.getObject(objectId) ?: return
        parentId = target.parentId
        rootIndex = scene.rootIds.indexOf(objectId)
        childIndex = parentId?.let { scene.getObject(it)?.childIds?.indexOf(objectId) } ?: -1
        snapshot = scene.deleteObject(objectId).map { it.deepCopy() }
    }

    override fun undo() {
        if (snapshot.isEmpty()) return
        for (obj in snapshot) {
            scene.objects[obj.id] = obj.deepCopy()
        }
        val pid = parentId
        if (pid == null) {
            val idx = if (rootIndex in 0..scene.rootIds.size) rootIndex else scene.rootIds.size
            scene.rootIds.add(idx, objectId)
        } else {
            val p = scene.getObject(pid)
            if (p != null) {
                val idx = if (childIndex in 0..p.childIds.size) childIndex else p.childIds.size
                p.childIds.add(idx, objectId)
            }
        }
    }
}

class RenameObjectCommand(
    private val scene: Scene,
    private val objectId: String,
    private val newName: String,
) : EditorCommand {
    private var oldName: String = scene.getObject(objectId)?.name ?: ""
    override val label: String = "Rename $oldName"

    override fun execute() {
        oldName = scene.getObject(objectId)?.name ?: oldName
        scene.renameObject(objectId, newName)
    }

    override fun undo() {
        scene.renameObject(objectId, oldName)
    }
}

class TransformObjectCommand(
    private val scene: Scene,
    private val objectId: String,
    private val oldPos: Vec3,
    private val oldRot: Vec3,
    private val oldScale: Vec3,
    private val newPos: Vec3,
    private val newRot: Vec3,
    private val newScale: Vec3,
) : EditorCommand {
    override val label: String = "Transform ${scene.getObject(objectId)?.name ?: "Object"}"

    override fun execute() {
        scene.getObject(objectId)?.transform?.let {
            it.position = newPos.copyOf()
            it.rotationEuler = newRot.copyOf()
            it.scale = newScale.copyOf()
        }
    }

    override fun undo() {
        scene.getObject(objectId)?.transform?.let {
            it.position = oldPos.copyOf()
            it.rotationEuler = oldRot.copyOf()
            it.scale = oldScale.copyOf()
        }
    }
}

class ReparentObjectCommand(
    private val scene: Scene,
    private val objectId: String,
    private val newParentId: String?,
) : EditorCommand {
    private val oldParentId: String? = scene.getObject(objectId)?.parentId
    override val label: String = "Reparent ${scene.getObject(objectId)?.name ?: "Object"}"

    override fun execute() {
        scene.reparentObject(objectId, newParentId)
    }

    override fun undo() {
        scene.reparentObject(objectId, oldParentId)
    }
}

class AddComponentCommand(
    private val scene: Scene,
    private val objectId: String,
    private val component: SuraComponent,
) : EditorCommand {
    override val label: String = "Add ${component.typeId}"

    override fun execute() {
        scene.getObject(objectId)?.addComponent(component)
    }

    override fun undo() {
        scene.getObject(objectId)?.removeComponent(component)
    }
}
