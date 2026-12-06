package com.suraengine.android.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.suraengine.android.R
import com.suraengine.core.components.AnimatorComponent
import com.suraengine.core.components.SkeletalAnimatorComponent
import com.suraengine.core.components.AudioBus
import com.suraengine.core.components.AudioListenerComponent
import com.suraengine.core.components.AudioSourceComponent
import com.suraengine.core.components.CameraComponent
import com.suraengine.core.components.Collider2DComponent
import com.suraengine.core.components.Collider3DComponent
import com.suraengine.core.components.ColliderShape2D
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.LightType
import com.suraengine.core.components.MaterialShadingMode
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.ParallaxComponent
import com.suraengine.core.components.ParticleEmitterComponent
import com.suraengine.core.components.PhysicsBodyType
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.components.Rigidbody2DComponent
import com.suraengine.core.components.Rigidbody3DComponent
import com.suraengine.core.components.ScriptComponent
import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.components.SuraComponent
import com.suraengine.core.components.TextureFilterMode
import com.suraengine.core.components.TextureWrapMode
import com.suraengine.core.components.TileMapComponent
import com.suraengine.core.components.TransformComponent
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.undo.TransformObjectCommand
import com.suraengine.editor.workspace.EditorWorkspace

/**
 * Dynamically constructs Godot/Unity-grade Inspector cards with colored X/Y/Z axis chips,
 * clickable PNG Texture Pickers, Color Swatches, Filter/Wrap/Tiling controls, and Project Settings.
 */
object InspectorPanelBuilder {

    fun populate(
        context: Context,
        container: LinearLayout,
        workspace: EditorWorkspace,
        selected: GameObject?,
        onOpenScript: (String) -> Unit,
        onRequestAddComponent: () -> Unit,
        onRequestTexturePick: (currentPath: String, onPicked: (String) -> Unit) -> Unit,
        onRequestColorPick: (current: ColorRgba, onPicked: (ColorRgba) -> Unit) -> Unit,
        onMutated: () -> Unit,
    ) {
        Builder(
            context = context,
            workspace = workspace,
            onOpenScript = onOpenScript,
            onRequestAddComponent = onRequestAddComponent,
            onRequestTexturePick = onRequestTexturePick,
            onRequestColorPick = onRequestColorPick,
            onMutated = onMutated,
        ).buildInspector(container, selected)
    }

    fun populateProjectSettings(
        context: Context,
        container: LinearLayout,
        workspace: EditorWorkspace,
        onSaveSettings: () -> Unit,
        onRequestColorPick: (current: ColorRgba, onPicked: (ColorRgba) -> Unit) -> Unit,
        onMutated: () -> Unit,
    ) {
        Builder(
            context = context,
            workspace = workspace,
            onOpenScript = {},
            onRequestAddComponent = {},
            onRequestTexturePick = { _, _ -> },
            onRequestColorPick = onRequestColorPick,
            onMutated = onMutated,
        ).buildProjectSettings(container, onSaveSettings)
    }

    private class Builder(
        private val context: Context,
        private val workspace: EditorWorkspace,
        private val onOpenScript: (String) -> Unit,
        private val onRequestAddComponent: () -> Unit,
        private val onRequestTexturePick: (currentPath: String, onPicked: (String) -> Unit) -> Unit,
        private val onRequestColorPick: (current: ColorRgba, onPicked: (ColorRgba) -> Unit) -> Unit,
        private val onMutated: () -> Unit,
    ) {
        private val dp = context.resources.displayMetrics.density
        private fun Int.dpPx(): Int = (this * dp).toInt()

        fun buildInspector(container: LinearLayout, selected: GameObject?) {
            container.removeAllViews()
            if (selected == null) {
                container.addView(label("No GameObject selected.\nTap an object in the Viewport or Hierarchy.", muted = true))
                return
            }

            // ---- Object Header Card (Active + Name + Tag + Layer) ----
            val headerCard = cardContainer()
            val nameRow = hRow()
            val chkActive = CheckBox(context).apply {
                isChecked = selected.active
                buttonTintList = ContextCompat.getColorStateList(context, R.color.sura_accent)
                scaleX = 0.85f
                scaleY = 0.85f
                setOnCheckedChangeListener { _, checked ->
                    if (checked != selected.active) {
                        workspace.toggleObjectActive(selected.id)
                        onMutated()
                    }
                }
            }
            val edtName = inputField(selected.name, InputType.TYPE_CLASS_TEXT) { text ->
                val trimmed = text.trim()
                if (trimmed.isNotEmpty() && trimmed != selected.name) {
                    workspace.renameObject(selected.id, trimmed)
                    onMutated()
                }
            }
            nameRow.addView(chkActive)
            nameRow.addView(edtName, LinearLayout.LayoutParams(0, 28.dpPx(), 1f))
            headerCard.addView(nameRow)

            val tagChoices = listOf("Untagged", "Player", "Ground", "Collectible", "Enemy", "Prop", "MainCamera", "VFX", "UI")
            val layerNames = listOf("0: Default", "1: Player", "2: Ground", "3: Background", "4: Effects", "5: UI")
            val currentLayerLabel = layerNames.getOrElse(selected.layer.coerceIn(0, layerNames.lastIndex)) { "0: Default" }

            val metaRow = hRow().apply { setPadding(0, 4.dpPx(), 0, 0) }
            metaRow.addView(smallTag("Tag"))
            metaRow.addView(
                dropdownField(tagChoices, selected.tag) { chosen ->
                    if (chosen != selected.tag) {
                        selected.tag = chosen
                        workspace.markDirty("Changed tag to $chosen")
                        onMutated()
                    }
                },
                LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 6.dpPx() },
            )
            metaRow.addView(smallTag("Layer"))
            metaRow.addView(
                dropdownField(layerNames, currentLayerLabel) { chosen ->
                    val idx = chosen.substringBefore(':').trim().toIntOrNull() ?: 0
                    if (idx != selected.layer) {
                        selected.layer = idx
                        workspace.markDirty("Changed layer to $idx")
                        onMutated()
                    }
                },
                LinearLayout.LayoutParams(0, 26.dpPx(), 1f),
            )
            headerCard.addView(metaRow)
            container.addView(headerCard)

            // ---- Transform Card with Red X / Green Y / Blue Z chips ----
            val tCard = cardContainer()
            tCard.addView(
                sectionHeaderWithAction("Transform", "Reset") {
                    val t = selected.transform
                    workspace.undoRedo.execute(
                        TransformObjectCommand(
                            scene = workspace.activeScene,
                            objectId = selected.id,
                            oldPos = t.position.copyOf(),
                            oldRot = t.rotationEuler.copyOf(),
                            oldScale = t.scale.copyOf(),
                            newPos = Vec3.ZERO,
                            newRot = Vec3.ZERO,
                            newScale = Vec3.ONE,
                        ),
                    )
                    workspace.markDirty("Reset Transform on ${selected.name}")
                    workspace.notifyStateChanged()
                    onMutated()
                },
            )
            tCard.addView(
                vec3Row("Position", selected.transform.position) { newPos ->
                    val t = selected.transform
                    workspace.undoRedo.execute(
                        TransformObjectCommand(
                            scene = workspace.activeScene,
                            objectId = selected.id,
                            oldPos = t.position.copyOf(),
                            oldRot = t.rotationEuler.copyOf(),
                            oldScale = t.scale.copyOf(),
                            newPos = newPos,
                            newRot = t.rotationEuler.copyOf(),
                            newScale = t.scale.copyOf(),
                        ),
                    )
                    workspace.markDirty("Move ${selected.name}")
                    onMutated()
                },
            )
            tCard.addView(
                vec3Row("Rotation", selected.transform.rotationEuler) { newRot ->
                    val t = selected.transform
                    workspace.undoRedo.execute(
                        TransformObjectCommand(
                            scene = workspace.activeScene,
                            objectId = selected.id,
                            oldPos = t.position.copyOf(),
                            oldRot = t.rotationEuler.copyOf(),
                            oldScale = t.scale.copyOf(),
                            newPos = t.position.copyOf(),
                            newRot = newRot,
                            newScale = t.scale.copyOf(),
                        ),
                    )
                    workspace.markDirty("Rotate ${selected.name}")
                    onMutated()
                },
            )
            tCard.addView(
                vec3Row("Scale", selected.transform.scale) { newScale ->
                    val t = selected.transform
                    workspace.undoRedo.execute(
                        TransformObjectCommand(
                            scene = workspace.activeScene,
                            objectId = selected.id,
                            oldPos = t.position.copyOf(),
                            oldRot = t.rotationEuler.copyOf(),
                            oldScale = t.scale.copyOf(),
                            newPos = t.position.copyOf(),
                            newRot = t.rotationEuler.copyOf(),
                            newScale = newScale,
                        ),
                    )
                    workspace.markDirty("Scale ${selected.name}")
                    onMutated()
                },
            )
            container.addView(tCard)

            // ---- Components (skip Transform since rendered above) ----
            selected.components.filter { it !is TransformComponent }.forEach { comp ->
                container.addView(buildComponentCard(selected, comp))
            }

            // ---- Wide Studio "Add Component +" Button (matching reference screenshot!) ----
            val btnAdd = TextView(context).apply {
                text = "Add Component  +"
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_add_component_btn)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    32.dpPx(),
                ).apply {
                    topMargin = 8.dpPx()
                    bottomMargin = 14.dpPx()
                }
                setOnClickListener { onRequestAddComponent() }
            }
            container.addView(btnAdd)
        }

        fun buildProjectSettings(container: LinearLayout, onSaveSettings: () -> Unit) {
            container.removeAllViews()
            val scene = workspace.activeScene
            val settings = workspace.settings
            val config = workspace.activeProject?.config

            val projCard = cardContainer()
            projCard.addView(sectionHeaderPlain("Project Overview"))
            projCard.addView(label("Project: ${config?.name ?: "Untitled"}", muted = false))
            projCard.addView(label("Package: ${config?.packageName ?: "com.suraengine.game"}", muted = true))
            projCard.addView(label("Scene: ${scene.name} (${scene.dimensionMode.name})", muted = true))
            projCard.addView(label("Engine: SURA STUDIO v${com.suraengine.core.settings.EngineSettings.ENGINE_VERSION}", muted = true))
            container.addView(projCard)

            val envCard = cardContainer()
            envCard.addView(sectionHeaderPlain("Scene & Physics"))
            envCard.addView(
                floatPairRow("Gravity X", scene.gravity2D.x, "Gravity Y", scene.gravity2D.y) { gx, gy ->
                    scene.gravity2D = Vec2(gx, gy)
                    workspace.markDirty("Updated gravity")
                    onMutated()
                },
            )
            envCard.addView(
                colorSwatchRow("Sky / Clear", scene.clearColor) { col ->
                    scene.clearColor = col
                    workspace.markDirty("Updated clear color")
                    onMutated()
                },
            )
            container.addView(envCard)

            val snapCard = cardContainer()
            snapCard.addView(sectionHeaderPlain("Viewport & Gizmo Snapping"))
            snapCard.addView(
                floatPairRow("Grid Size", settings.layout.gridSpacing, "Move Snap", settings.layout.snapStep) { g, s ->
                    settings.layout.gridSpacing = g.coerceAtLeast(0.25f)
                    settings.layout.snapStep = s.coerceAtLeast(0.05f)
                    onSaveSettings()
                    onMutated()
                },
            )
            snapCard.addView(
                floatPairRow("Angle Snap°", settings.layout.angleSnapDegrees, "AutoSave s", settings.storage.autoSaveIntervalSeconds.toFloat()) { ang, sec ->
                    settings.layout.angleSnapDegrees = ang.coerceIn(1f, 90f)
                    settings.storage.autoSaveIntervalSeconds = sec.toInt().coerceIn(10, 600)
                    onSaveSettings()
                    onMutated()
                },
            )
            snapCard.addView(
                checkRow("Show Viewport Grid", settings.layout.showGrid) {
                    settings.layout.showGrid = it; onSaveSettings(); onMutated()
                },
            )
            snapCard.addView(
                checkRow("Snap Move / Rotate to Grid", settings.layout.snapToGrid) {
                    settings.layout.snapToGrid = it; onSaveSettings(); onMutated()
                },
            )
            snapCard.addView(
                checkRow("Default Pixel-Art Texture Filter", settings.graphics.defaultPixelArtFilter) {
                    settings.graphics.defaultPixelArtFilter = it; onSaveSettings(); onMutated()
                },
            )
            snapCard.addView(
                checkRow("Show Physics Colliders", settings.graphics.debugPhysicsOverlay) {
                    settings.graphics.debugPhysicsOverlay = it; onSaveSettings(); onMutated()
                },
            )
            snapCard.addView(
                checkRow("Virtual Controls in Play Mode", settings.input.showVirtualControlsInPlay) {
                    settings.input.showVirtualControlsInPlay = it; onSaveSettings(); onMutated()
                },
            )
            container.addView(snapCard)
        }

        private fun buildComponentCard(obj: GameObject, comp: SuraComponent): View {
            val card = cardContainer()
            val header = hRow().apply { setPadding(0, 0, 0, 4.dpPx()) }
            val chk = CheckBox(context).apply {
                isChecked = comp.enabled
                buttonTintList = ContextCompat.getColorStateList(context, R.color.sura_accent)
                scaleX = 0.78f
                scaleY = 0.78f
                setOnCheckedChangeListener { _, checked ->
                    comp.enabled = checked
                    workspace.markDirty("Toggled ${comp.typeId}")
                    onMutated()
                }
            }
            val title = TextView(context).apply {
                text = comp.typeId
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnRemove = TextView(context).apply {
                text = "×"
                setTextColor(ContextCompat.getColor(context, R.color.sura_error))
                textSize = 15f
                setPadding(8.dpPx(), 0, 4.dpPx(), 0)
                setOnClickListener {
                    if (obj.removeComponent(comp)) {
                        workspace.markDirty("Removed ${comp.typeId}")
                        workspace.notifyStateChanged()
                        onMutated()
                    }
                }
            }
            header.addView(chk)
            header.addView(title)
            header.addView(btnRemove)
            card.addView(header)

            when (comp) {
                is SpriteRendererComponent -> {
                    card.addView(
                        texturePickerRow("Sprite", comp.textureAssetPath) { picked ->
                            comp.textureAssetPath = picked
                            workspace.markDirty("Set sprite texture")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        colorSwatchRow("Color", comp.color) { col ->
                            comp.color = col
                            workspace.markDirty("Set sprite color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    val texOptsRow = hRow().apply { setPadding(0, 3.dpPx(), 0, 2.dpPx()) }
                    texOptsRow.addView(smallTag("Filter"))
                    texOptsRow.addView(
                        dropdownField(TextureFilterMode.entries.map { it.name }, comp.filterMode.name) { sel ->
                            val mode = runCatching { TextureFilterMode.valueOf(sel) }.getOrDefault(TextureFilterMode.NEAREST)
                            if (mode != comp.filterMode) {
                                comp.filterMode = mode
                                workspace.markDirty("Updated texture filter")
                                onMutated()
                            }
                        },
                        LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 4.dpPx() },
                    )
                    texOptsRow.addView(smallTag("Wrap"))
                    texOptsRow.addView(
                        dropdownField(TextureWrapMode.entries.map { it.name }, comp.wrapMode.name) { sel ->
                            val mode = runCatching { TextureWrapMode.valueOf(sel) }.getOrDefault(TextureWrapMode.CLAMP)
                            if (mode != comp.wrapMode) {
                                comp.wrapMode = mode
                                workspace.markDirty("Updated texture wrap")
                                onMutated()
                            }
                        },
                        LinearLayout.LayoutParams(0, 26.dpPx(), 1f),
                    )
                    card.addView(texOptsRow)

                    card.addView(
                        floatPairRow("Tile X", comp.tilingX, "Tile Y", comp.tilingY) { tx, ty ->
                            comp.tilingX = tx.coerceAtLeast(0.05f)
                            comp.tilingY = ty.coerceAtLeast(0.05f)
                            if (comp.tilingX > 1.01f || comp.tilingY > 1.01f) {
                                comp.wrapMode = TextureWrapMode.REPEAT
                            }
                            workspace.markDirty("Updated UV tiling")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Width", comp.width, "Height", comp.height) { w, h ->
                            comp.width = w.coerceAtLeast(0.05f)
                            comp.height = h.coerceAtLeast(0.05f)
                            workspace.markDirty("Updated sprite size")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Order", comp.sortingOrder.toFloat(), "Frame", comp.frameIndex.toFloat()) { o, f ->
                            comp.sortingOrder = o.toInt()
                            comp.frameIndex = f.toInt().coerceAtLeast(0)
                            workspace.markDirty("Updated sprite order/frame")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Cols", comp.spriteSheetCols.toFloat(), "Rows", comp.spriteSheetRows.toFloat()) { c, r ->
                            comp.spriteSheetCols = c.toInt().coerceAtLeast(1)
                            comp.spriteSheetRows = r.toInt().coerceAtLeast(1)
                            workspace.markDirty("Updated sprite sheet grid")
                            onMutated()
                        },
                    )
                    val flipRow = hRow()
                    flipRow.addView(checkRow("Flip X", comp.flipX) { comp.flipX = it; workspace.markDirty("Flip X"); onMutated() })
                    flipRow.addView(checkRow("Flip Y", comp.flipY) { comp.flipY = it; workspace.markDirty("Flip Y"); onMutated() })
                    card.addView(flipRow)
                }

                is MeshRendererComponent -> {
                    card.addView(
                        labeledDropdown("Mesh", PrimitiveMeshType.entries.map { it.name }, comp.primitiveType.name) { sel ->
                            comp.primitiveType = runCatching { PrimitiveMeshType.valueOf(sel) }.getOrDefault(PrimitiveMeshType.BOX)
                            workspace.markDirty("Updated mesh primitive")
                            onMutated()
                        },
                    )
                    card.addView(
                        texturePickerRow("Texture", comp.diffuseTexturePath) { picked ->
                            comp.diffuseTexturePath = picked
                            workspace.markDirty("Set 3D diffuse texture")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        colorSwatchRow("Albedo", comp.diffuseColor) { col ->
                            comp.diffuseColor = col
                            workspace.markDirty("Set 3D diffuse color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Tile X", comp.tilingX, "Tile Y", comp.tilingY) { tx, ty ->
                            comp.tilingX = tx.coerceAtLeast(0.05f)
                            comp.tilingY = ty.coerceAtLeast(0.05f)
                            workspace.markDirty("Updated 3D UV tiling")
                            onMutated()
                        },
                    )
                    card.addView(
                        textRow("OBJ Path", comp.modelAssetPath) {
                            comp.modelAssetPath = it
                            if (it.isNotBlank()) comp.primitiveType = PrimitiveMeshType.CUSTOM_MODEL
                            workspace.markDirty("Updated 3D model path")
                            onMutated()
                        },
                    )
                    card.addView(checkRow("Wireframe", comp.wireframe) { comp.wireframe = it; workspace.markDirty("Wireframe"); onMutated() })
                    card.addView(
                        labeledDropdown("Shading", MaterialShadingMode.entries.map { it.name }, comp.shadingMode.name) { sel ->
                            comp.shadingMode = runCatching { MaterialShadingMode.valueOf(sel) }.getOrDefault(MaterialShadingMode.LIT_PBR)
                            workspace.markDirty("Updated material shading")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Metallic", comp.metallic, "Roughness", comp.roughness) { m, r ->
                            comp.metallic = m.coerceIn(0f, 1f)
                            comp.roughness = r.coerceIn(0f, 1f)
                            workspace.markDirty("Updated PBR material")
                            onMutated()
                        },
                    )
                    card.addView(
                        colorSwatchRow("Emissive", comp.emissiveColor) { col ->
                            comp.emissiveColor = col
                            workspace.markDirty("Updated emissive color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Emissive", comp.emissiveIntensity, "Opacity", comp.opacity) { e, o ->
                            comp.emissiveIntensity = e.coerceIn(0f, 8f)
                            comp.opacity = o.coerceIn(0f, 1f)
                            workspace.markDirty("Updated emission/opacity")
                            onMutated()
                        },
                    )
                    card.addView(
                        texturePickerRow("Normal Map", comp.normalMapPath) { picked ->
                            comp.normalMapPath = picked
                            workspace.markDirty("Set normal map")
                            onMutated()
                        },
                    )
                }

                is Rigidbody2DComponent -> {
                    card.addView(
                        labeledDropdown("BodyType", PhysicsBodyType.entries.map { it.name }, comp.bodyType.name) { sel ->
                            comp.bodyType = runCatching { PhysicsBodyType.valueOf(sel) }.getOrDefault(PhysicsBodyType.DYNAMIC)
                            workspace.markDirty("Updated body type")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Mass", comp.mass, "Gravity", comp.gravityScale) { m, g ->
                            comp.mass = m.coerceAtLeast(0.01f)
                            comp.gravityScale = g
                            workspace.markDirty("Updated rigidbody")
                            onMutated()
                        },
                    )
                    card.addView(
                        checkRow("Fixed Rotation", comp.fixedRotation) {
                            comp.fixedRotation = it
                            workspace.markDirty("Updated fixed rotation")
                            onMutated()
                        },
                    )
                }

                is Collider2DComponent -> {
                    card.addView(
                        labeledDropdown("Shape", ColliderShape2D.entries.map { it.name }, comp.shape.name) { sel ->
                            comp.shape = runCatching { ColliderShape2D.valueOf(sel) }.getOrDefault(ColliderShape2D.BOX)
                            workspace.markDirty("Updated collider shape")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Width", comp.size.x, "Height", comp.size.y) { w, h ->
                            comp.size = Vec2(w.coerceAtLeast(0.05f), h.coerceAtLeast(0.05f))
                            workspace.markDirty("Updated collider size")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Friction", comp.friction, "Bounce", comp.restitution) { f, r ->
                            comp.friction = f.coerceIn(0f, 5f)
                            comp.restitution = r.coerceIn(0f, 1.5f)
                            workspace.markDirty("Updated collider physics")
                            onMutated()
                        },
                    )
                    card.addView(
                        checkRow("Is Trigger (Sensor)", comp.isSensor) {
                            comp.isSensor = it
                            workspace.markDirty("Updated sensor")
                            onMutated()
                        },
                    )
                }

                is Collider3DComponent -> {
                    card.addView(
                        floatPairRow("Size X", comp.size.x, "Size Y", comp.size.y) { x, y ->
                            comp.size = Vec3(x.coerceAtLeast(0.05f), y.coerceAtLeast(0.05f), comp.size.z)
                            workspace.markDirty("Updated 3D collider")
                            onMutated()
                        },
                    )
                    card.addView(
                        checkRow("Is Trigger", comp.isTrigger) { comp.isTrigger = it; workspace.markDirty("3D trigger"); onMutated() },
                    )
                }

                is CameraComponent -> {
                    card.addView(
                        floatPairRow("Ortho", comp.orthographicSize, "FOV", comp.fieldOfView) { o, f ->
                            comp.orthographicSize = o.coerceAtLeast(1f)
                            comp.fieldOfView = f.coerceIn(20f, 120f)
                            workspace.markDirty("Updated camera")
                            onMutated()
                        },
                    )
                    card.addView(
                        colorSwatchRow("Clear", comp.clearColor) { col ->
                            comp.clearColor = col
                            workspace.markDirty("Updated camera clear color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        checkRow("Main Camera", comp.isMainCamera) {
                            comp.isMainCamera = it
                            workspace.markDirty("Updated main camera")
                            onMutated()
                        },
                    )
                }

                is LightComponent -> {
                    card.addView(
                        colorSwatchRow("Light Color", comp.color) { col ->
                            comp.color = col
                            workspace.markDirty("Updated light color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        labeledDropdown("Light Type", LightType.entries.map { it.name }, comp.lightType.name) { sel ->
                            comp.lightType = runCatching { LightType.valueOf(sel) }.getOrDefault(LightType.DIRECTIONAL)
                            workspace.markDirty("Updated light type")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Intensity", comp.intensity, "Range", comp.range) { i, r ->
                            comp.intensity = i.coerceAtLeast(0f)
                            comp.range = r.coerceAtLeast(0.5f)
                            workspace.markDirty("Updated light")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Spot Angle", comp.spotAngle, "Inner", comp.innerSpotAngle) { a, b ->
                            comp.spotAngle = a.coerceIn(1f, 179f)
                            comp.innerSpotAngle = b.coerceIn(0f, comp.spotAngle)
                            workspace.markDirty("Updated spot cone")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatTripleRow("Dir X", comp.direction.x, "Y", comp.direction.y, "Z", comp.direction.z) { x, y, z ->
                            comp.direction = Vec3(x, y, z)
                            workspace.markDirty("Updated light direction")
                            onMutated()
                        },
                    )
                    card.addView(checkRow("Cast Shadows", comp.castShadows) { comp.castShadows = it; workspace.markDirty("Light shadows"); onMutated() })
                }

                is AudioListenerComponent -> {
                    card.addView(
                        floatPairRow("Master", comp.masterVolume, "SFX", comp.sfxVolume) { m, sfx ->
                            comp.masterVolume = m.coerceIn(0f, 1f)
                            comp.sfxVolume = sfx.coerceIn(0f, 1f)
                            workspace.markDirty("Updated master/SFX bus")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Music", comp.musicVolume, "Ambient", comp.ambientVolume) { mu, am ->
                            comp.musicVolume = mu.coerceIn(0f, 1f)
                            comp.ambientVolume = am.coerceIn(0f, 1f)
                            workspace.markDirty("Updated music/ambient bus")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Vehicle", comp.vehicleVolume, "Doppler", comp.dopplerScale) { v, d ->
                            comp.vehicleVolume = v.coerceIn(0f, 1f)
                            comp.dopplerScale = d.coerceIn(0f, 3f)
                            workspace.markDirty("Updated vehicle bus")
                            onMutated()
                        },
                    )
                }

                is Rigidbody3DComponent -> {
                    card.addView(
                        labeledDropdown("Body Type", PhysicsBodyType.entries.map { it.name }, comp.bodyType.name) { sel ->
                            comp.bodyType = runCatching { PhysicsBodyType.valueOf(sel) }.getOrDefault(PhysicsBodyType.DYNAMIC)
                            workspace.markDirty("Updated 3D body type")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Mass", comp.mass, "Gravity", comp.gravityScale) { m, g ->
                            comp.mass = m.coerceAtLeast(0.01f)
                            comp.gravityScale = g
                            workspace.markDirty("Updated 3D rigidbody")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Drag", comp.drag, "Ang Drag", comp.angularDrag) { d, ad ->
                            comp.drag = d.coerceIn(0f, 20f)
                            comp.angularDrag = ad.coerceIn(0f, 20f)
                            workspace.markDirty("Updated 3D damping")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Friction", comp.friction, "Bounce", comp.bounciness) { f, b ->
                            comp.friction = f.coerceIn(0f, 5f)
                            comp.bounciness = b.coerceIn(0f, 1.5f)
                            workspace.markDirty("Updated 3D contact")
                            onMutated()
                        },
                    )
                    val freezeRow = hRow()
                    freezeRow.addView(checkRow("Use Gravity", comp.useGravity) { comp.useGravity = it; workspace.markDirty("Gravity"); onMutated() })
                    freezeRow.addView(checkRow("Freeze Y", comp.freezeRotationY) { comp.freezeRotationY = it; workspace.markDirty("Freeze Y"); onMutated() })
                    card.addView(freezeRow)
                }

                is AudioSourceComponent -> {
                    card.addView(textRow("Clip", comp.audioAssetPath) { comp.audioAssetPath = it; workspace.markDirty("Audio path"); onMutated() })
                    card.addView(
                        floatPairRow("Volume", comp.volume, "Pitch", comp.pitch) { v, p ->
                            comp.volume = v.coerceIn(0f, 1f)
                            comp.pitch = p.coerceIn(0.25f, 2f)
                            workspace.markDirty("Audio params")
                            onMutated()
                        },
                    )
                    val optRow = hRow()
                    optRow.addView(checkRow("Loop", comp.loop) { comp.loop = it; workspace.markDirty("Audio loop"); onMutated() })
                    optRow.addView(checkRow("Play On Awake", comp.playOnAwake) { comp.playOnAwake = it; workspace.markDirty("Audio awake"); onMutated() })
                    card.addView(optRow)
                    val spatialRow = hRow()
                    spatialRow.addView(checkRow("3D Spatial", comp.spatial3D) { comp.spatial3D = it; workspace.markDirty("Spatial 3D"); onMutated() })
                    spatialRow.addView(checkRow("2D Pan", comp.spatial2D) { comp.spatial2D = it; workspace.markDirty("Spatial 2D"); onMutated() })
                    card.addView(spatialRow)
                    card.addView(
                        labeledDropdown("Bus", AudioBus.entries.map { it.name }, comp.bus.name) { sel ->
                            comp.bus = runCatching { AudioBus.valueOf(sel) }.getOrDefault(AudioBus.SFX)
                            workspace.markDirty("Updated audio bus")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Min Dist", comp.minDistance, "Max Dist", comp.maxDistance) { mn, mx ->
                            comp.minDistance = mn.coerceAtLeast(0.1f)
                            comp.maxDistance = mx.coerceAtLeast(comp.minDistance + 0.1f)
                            workspace.markDirty("Updated 3D falloff")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Rolloff", comp.rolloffFactor, "Doppler", comp.dopplerLevel) { r, d ->
                            comp.rolloffFactor = r.coerceIn(0f, 4f)
                            comp.dopplerLevel = d.coerceIn(0f, 2f)
                            workspace.markDirty("Updated 3D audio")
                            onMutated()
                        },
                    )
                }

                is ParticleEmitterComponent -> {
                    card.addView(
                        texturePickerRow("Particle", comp.textureAssetPath) { picked ->
                            comp.textureAssetPath = picked
                            workspace.markDirty("Set particle texture")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        colorSwatchRow("Start Color", comp.startColor) { col ->
                            comp.startColor = col
                            workspace.markDirty("Updated particle color")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Rate", comp.emissionRate, "Life", comp.lifetime) { r, l ->
                            comp.emissionRate = r.coerceAtLeast(1f)
                            comp.lifetime = l.coerceAtLeast(0.1f)
                            workspace.markDirty("Updated particle rate")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("StartSz", comp.startSize, "EndSz", comp.endSize) { s, e ->
                            comp.startSize = s.coerceAtLeast(0.02f)
                            comp.endSize = e.coerceAtLeast(0.01f)
                            workspace.markDirty("Updated particle size")
                            onMutated()
                        },
                    )
                }

                is AnimatorComponent -> {
                    card.addView(textRow("Clip", comp.defaultClipName) { comp.defaultClipName = it; workspace.markDirty("Anim clip"); onMutated() })
                    card.addView(textRow("Path", comp.animationClipPath) { comp.animationClipPath = it; workspace.markDirty("Anim path"); onMutated() })
                    card.addView(
                        floatPairRow("Speed", comp.speed, "Time", comp.currentTime) { s, t ->
                            comp.speed = s.coerceAtLeast(0.1f)
                            comp.currentTime = t.coerceAtLeast(0f)
                            workspace.markDirty("Anim speed")
                            onMutated()
                        },
                    )
                    val animRow = hRow()
                    animRow.addView(checkRow("Loop", comp.loop) { comp.loop = it; workspace.markDirty("Anim loop"); onMutated() })
                    animRow.addView(checkRow("Auto Play", comp.playOnAwake) { comp.playOnAwake = it; workspace.markDirty("Anim awake"); onMutated() })
                    card.addView(animRow)
                }

                is SkeletalAnimatorComponent -> {
                    card.addView(textRow("Default Clip", comp.defaultClip) { comp.defaultClip = it.trim(); workspace.markDirty("Skinned clip"); onMutated() })
                    card.addView(
                        textRow("Clip Assets", comp.clipPaths.joinToString("\n")) { value ->
                            comp.clipPaths = value.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }
                            workspace.markDirty("Skinned clip assets")
                            onMutated()
                        },
                    )
                    card.addView(
                        textRow("State Machine", comp.stateMachinePath) { value ->
                            comp.stateMachinePath = value.trim()
                            workspace.markDirty("State machine")
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Speed", comp.speed, "Crossfade (s)", comp.crossFadeSeconds) { speed, fade ->
                            comp.speed = speed.coerceAtLeast(0f)
                            comp.crossFadeSeconds = fade.coerceIn(0f, 2f)
                            workspace.markDirty("Skinned anim playback")
                            onMutated()
                        },
                    )
                    val skinnedRow = hRow()
                    skinnedRow.addView(checkRow("Loop", comp.loop) { comp.loop = it; workspace.markDirty("Skinned loop"); onMutated() })
                    skinnedRow.addView(checkRow("Playing", comp.isPlaying) { comp.isPlaying = it; workspace.markDirty("Skinned play"); onMutated() })
                    card.addView(skinnedRow)
                    val rootRow = hRow()
                    rootRow.addView(checkRow("Root Motion", comp.applyRootMotion) { comp.applyRootMotion = it; workspace.markDirty("Root motion"); onMutated() })
                    card.addView(rootRow)
                    card.addView(textRow("Root Bone", comp.rootMotionBone) { value ->
                        comp.rootMotionBone = value.trim().ifBlank { "Hips" }
                        workspace.markDirty("Root bone")
                        onMutated()
                    })
                }

                is ParallaxComponent -> {
                    card.addView(
                        texturePickerRow("Backdrop", comp.textureAssetPath) { picked ->
                            comp.textureAssetPath = picked
                            workspace.markDirty("Set parallax texture")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Scroll X", comp.scrollFactorX, "Scroll Y", comp.scrollFactorY) { sx, sy ->
                            comp.scrollFactorX = sx
                            comp.scrollFactorY = sy
                            workspace.markDirty("Updated parallax scroll")
                            onMutated()
                        },
                    )
                    card.addView(checkRow("Repeat X", comp.repeatX) { comp.repeatX = it; workspace.markDirty("Parallax repeat"); onMutated() })
                }

                is TileMapComponent -> {
                    card.addView(
                        texturePickerRow("Tileset", comp.tilesetAssetPath) { picked ->
                            comp.tilesetAssetPath = picked
                            workspace.markDirty("Set tileset texture")
                            workspace.notifyStateChanged()
                            onMutated()
                        },
                    )
                    card.addView(
                        floatPairRow("Tile W", comp.tileWidth, "Tile H", comp.tileHeight) { w, h ->
                            comp.tileWidth = w.coerceAtLeast(0.1f)
                            comp.tileHeight = h.coerceAtLeast(0.1f)
                            workspace.markDirty("Updated tile size")
                            onMutated()
                        },
                    )
                }

                is ScriptComponent -> {
                    card.addView(label("Class: ${comp.className}", muted = false))
                    card.addView(label("File: ${comp.scriptAssetPath}", muted = true))
                    val btnEdit = TextView(context).apply {
                        text = "Open in Code Editor"
                        setTextColor(Color.WHITE)
                        textSize = 10.5f
                        gravity = Gravity.CENTER
                        setBackgroundResource(R.drawable.bg_toolbar_btn_active)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 26.dpPx()).apply {
                            topMargin = 4.dpPx()
                        }
                        setOnClickListener {
                            if (comp.scriptAssetPath.isNotBlank()) onOpenScript(comp.scriptAssetPath)
                        }
                    }
                    card.addView(btnEdit)
                }

                is TransformComponent -> Unit
            }
            return card
        }

        private fun texturePickerRow(labelText: String, currentPath: String, onPicked: (String) -> Unit): View {
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 3.dpPx()) }
            row.addView(smallTag(labelText))

            val pickerBox = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input)
                setPadding(4.dpPx(), 3.dpPx(), 6.dpPx(), 3.dpPx())
                layoutParams = LinearLayout.LayoutParams(0, 34.dpPx(), 1f)
                setOnClickListener { onRequestTexturePick(currentPath, onPicked) }
            }
            val thumbView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundResource(R.drawable.bg_thumb_frame)
                setPadding(2.dpPx(), 2.dpPx(), 2.dpPx(), 2.dpPx())
                layoutParams = LinearLayout.LayoutParams(26.dpPx(), 26.dpPx()).apply { marginEnd = 6.dpPx() }
            }
            val bmp = TextureThumbnailCache.getProjectTexture(workspace.activeProject?.rootDir, currentPath, 64)
            if (bmp != null) thumbView.setImageBitmap(bmp) else thumbView.setImageDrawable(null)

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val fileName = currentPath.substringAfterLast('/').ifBlank { "(Solid Color)" }
            val dims = TextureThumbnailCache.getDimensionsLabel(workspace.activeProject?.rootDir, currentPath)
            infoCol.addView(
                TextView(context).apply {
                    text = fileName
                    setTextColor(Color.parseColor("#E6ECF5"))
                    textSize = 10.5f
                    isSingleLine = true
                },
            )
            infoCol.addView(
                TextView(context).apply {
                    text = if (dims.isNotBlank()) "$dims · Tap to change" else "Tap to choose texture"
                    setTextColor(Color.parseColor("#99A6BA"))
                    textSize = 8.5f
                    isSingleLine = true
                },
            )
            val chevron = TextView(context).apply {
                text = "▾"
                setTextColor(Color.parseColor("#2D7BE5"))
                textSize = 13f
                setPadding(4.dpPx(), 0, 2.dpPx(), 0)
            }
            pickerBox.addView(thumbView)
            pickerBox.addView(infoCol)
            pickerBox.addView(chevron)
            row.addView(pickerBox)
            return row
        }

        private fun colorSwatchRow(labelText: String, color: ColorRgba, onPicked: (ColorRgba) -> Unit): View {
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 2.dpPx()) }
            row.addView(smallTag(labelText))
            val pill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input)
                setPadding(4.dpPx(), 3.dpPx(), 6.dpPx(), 3.dpPx())
                layoutParams = LinearLayout.LayoutParams(0, 26.dpPx(), 1f)
                setOnClickListener { onRequestColorPick(color, onPicked) }
            }
            val swatch = View(context).apply {
                setBackgroundColor(
                    Color.argb(
                        (color.a * 255).toInt().coerceIn(0, 255),
                        (color.r * 255).toInt().coerceIn(0, 255),
                        (color.g * 255).toInt().coerceIn(0, 255),
                        (color.b * 255).toInt().coerceIn(0, 255),
                    ),
                )
                layoutParams = LinearLayout.LayoutParams(0, 16.dpPx(), 1f).apply { marginEnd = 6.dpPx() }
            }
            val hexTv = TextView(context).apply {
                text = color.toHexRgb()
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 10f
            }
            pill.addView(swatch)
            pill.addView(hexTv)
            row.addView(pill)
            return row
        }

        private fun cardContainer(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_inspector_card)
            setPadding(7.dpPx(), 6.dpPx(), 7.dpPx(), 7.dpPx())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 6.dpPx() }
        }

        private fun sectionHeaderPlain(title: String): TextView = TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 5.dpPx())
        }

        private fun sectionHeaderWithAction(title: String, actionText: String, onAction: () -> Unit): View {
            val row = hRow().apply { setPadding(0, 0, 0, 4.dpPx()) }
            row.addView(
                TextView(context).apply {
                    text = title
                    setTextColor(Color.parseColor("#E6ECF5"))
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            row.addView(
                TextView(context).apply {
                    text = actionText
                    setTextColor(Color.parseColor("#60A5FA"))
                    textSize = 10f
                    setPadding(6.dpPx(), 2.dpPx(), 4.dpPx(), 2.dpPx())
                    setOnClickListener { onAction() }
                },
            )
            return row
        }

        private fun label(text: String, muted: Boolean): TextView = TextView(context).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(context, if (muted) R.color.sura_text_secondary else R.color.sura_text_primary))
            textSize = 10.5f
            setPadding(0, 2.dpPx(), 0, 2.dpPx())
        }

        private fun smallTag(text: String): TextView = TextView(context).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(context, R.color.sura_text_secondary))
            textSize = 10f
            layoutParams = LinearLayout.LayoutParams(44.dpPx(), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        private fun hRow(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        private fun vec3Row(title: String, initial: Vec3, onCommit: (Vec3) -> Unit): View {
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 2.dpPx(), 0, 2.dpPx())
            }
            wrap.addView(
                TextView(context).apply {
                    text = title
                    setTextColor(ContextCompat.getColor(context, R.color.sura_text_secondary))
                    textSize = 10f
                },
            )
            val row = hRow()
            var current = initial.copyOf()
            val fX = axisField("X", "#EB4D4D", current.x) { current = Vec3(it, current.y, current.z); onCommit(current) }
            val fY = axisField("Y", "#42C966", current.y) { current = Vec3(current.x, it, current.z); onCommit(current) }
            val fZ = axisField("Z", "#408CFF", current.z) { current = Vec3(current.x, current.y, it); onCommit(current) }
            row.addView(fX, LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 3.dpPx() })
            row.addView(fY, LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 3.dpPx() })
            row.addView(fZ, LinearLayout.LayoutParams(0, 26.dpPx(), 1f))
            wrap.addView(row)
            return wrap
        }

        private fun axisField(axis: String, colorHex: String, value: Float, onCommit: (Float) -> Unit): View {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input)
            }
            val chip = TextView(context).apply {
                text = axis
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(colorHex))
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(16.dpPx(), LinearLayout.LayoutParams.MATCH_PARENT)
            }
            val edit = EditText(context).apply {
                setText(String.format("%.2f", value))
                background = null
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 10.5f
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_DONE
                setPadding(4.dpPx(), 1.dpPx(), 3.dpPx(), 1.dpPx())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        text.toString().toFloatOrNull()?.let(onCommit)
                        clearFocus()
                        true
                    } else {
                        false
                    }
                }
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) text.toString().toFloatOrNull()?.let(onCommit)
                }
            }
            box.addView(chip)
            box.addView(edit)
            return box
        }

        private fun floatPairRow(l1: String, v1: Float, l2: String, v2: Float, onCommit: (Float, Float) -> Unit): View {
            var cur1 = v1
            var cur2 = v2
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 2.dpPx()) }
            row.addView(
                labeledMiniFloat(l1, v1) { cur1 = it; onCommit(cur1, cur2) },
                LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 4.dpPx() },
            )
            row.addView(
                labeledMiniFloat(l2, v2) { cur2 = it; onCommit(cur1, cur2) },
                LinearLayout.LayoutParams(0, 26.dpPx(), 1f),
            )
            return row
        }

        private fun floatTripleRow(
            l1: String,
            v1: Float,
            l2: String,
            v2: Float,
            l3: String,
            v3: Float,
            onCommit: (Float, Float, Float) -> Unit,
        ): View {
            var c1 = v1
            var c2 = v2
            var c3 = v3
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 2.dpPx()) }
            row.addView(labeledMiniFloat(l1, v1) { c1 = it; onCommit(c1, c2, c3) }, LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 4.dpPx() })
            row.addView(labeledMiniFloat(l2, v2) { c2 = it; onCommit(c1, c2, c3) }, LinearLayout.LayoutParams(0, 26.dpPx(), 1f).apply { marginEnd = 4.dpPx() })
            row.addView(labeledMiniFloat(l3, v3) { c3 = it; onCommit(c1, c2, c3) }, LinearLayout.LayoutParams(0, 26.dpPx(), 1f))
            return row
        }

        private fun labeledMiniFloat(labelText: String, value: Float, onCommit: (Float) -> Unit): View {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input)
            }
            val tv = TextView(context).apply {
                text = labelText
                setTextColor(Color.parseColor("#99A6BA"))
                textSize = 9.5f
                setPadding(5.dpPx(), 0, 4.dpPx(), 0)
            }
            val edit = EditText(context).apply {
                setText(String.format("%.2f", value))
                background = null
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 10.5f
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_DONE
                setPadding(2.dpPx(), 1.dpPx(), 4.dpPx(), 1.dpPx())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        text.toString().toFloatOrNull()?.let(onCommit)
                        clearFocus()
                        true
                    } else {
                        false
                    }
                }
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) text.toString().toFloatOrNull()?.let(onCommit)
                }
            }
            box.addView(tv)
            box.addView(edit)
            return box
        }

        private fun textRow(labelText: String, value: String, onCommit: (String) -> Unit): View {
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 2.dpPx()) }
            row.addView(smallTag(labelText))
            row.addView(
                inputField(value, InputType.TYPE_CLASS_TEXT, onCommit),
                LinearLayout.LayoutParams(0, 26.dpPx(), 1f),
            )
            return row
        }

        private fun checkRow(labelText: String, checked: Boolean, onToggle: (Boolean) -> Unit): View =
            CheckBox(context).apply {
                text = labelText
                isChecked = checked
                setTextColor(ContextCompat.getColor(context, R.color.sura_text_primary))
                buttonTintList = ContextCompat.getColorStateList(context, R.color.sura_accent)
                textSize = 10.5f
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }

        private fun labeledDropdown(labelText: String, options: List<String>, current: String, onPick: (String) -> Unit): View {
            val row = hRow().apply { setPadding(0, 2.dpPx(), 0, 2.dpPx()) }
            row.addView(smallTag(labelText))
            row.addView(dropdownField(options, current, onPick), LinearLayout.LayoutParams(0, 26.dpPx(), 1f))
            return row
        }

        private fun dropdownField(options: List<String>, current: String, onPick: (String) -> Unit): Spinner {
            val list = if (options.any { it.equals(current, ignoreCase = true) }) options else listOf(current) + options
            val adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, list).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            var initialized = false
            return Spinner(context).apply {
                setBackgroundResource(R.drawable.bg_input)
                this.adapter = adapter
                val idx = list.indexOfFirst { it.equals(current, ignoreCase = true) }.coerceAtLeast(0)
                setSelection(idx, false)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        (view as? TextView)?.apply {
                            setTextColor(Color.parseColor("#E6ECF5"))
                            textSize = 10.5f
                        }
                        if (initialized) onPick(list[position]) else initialized = true
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
        }

        private fun inputField(initial: String, type: Int, onCommit: (String) -> Unit): EditText = EditText(context).apply {
            setText(initial)
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(ContextCompat.getColor(context, R.color.sura_text_primary))
            textSize = 10.5f
            inputType = type
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(6.dpPx(), 2.dpPx(), 6.dpPx(), 2.dpPx())
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    onCommit(text.toString())
                    clearFocus()
                    true
                } else {
                    false
                }
            }
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) onCommit(text.toString())
            }
        }
    }
}
