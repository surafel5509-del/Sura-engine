package com.suraengine.android.ui

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.suraengine.android.R
import com.suraengine.core.components.*
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.editor.workspace.EditorWorkspace

/**
 * Dynamically populates the right-hand Inspector panel for the selected GameObject.
 * Supports enabling/disabling/removing components and live editing all component fields.
 */
object InspectorPanelBuilder {

    fun populate(
        context: Context,
        container: LinearLayout,
        workspace: EditorWorkspace,
        selected: GameObject?,
        onOpenScript: (String) -> Unit,
        onMutated: () -> Unit,
    ) {
        container.removeAllViews()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        if (selected == null) {
            container.addView(
                TextView(context).apply {
                    text = "No GameObject selected.\nTap an object in Hierarchy or Viewport."
                    setTextColor(Color.parseColor("#AAB5C2"))
                    textSize = 11f
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                },
            )
            return
        }

        // Object Header (Active + Name + Tag)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_secondary_panel)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val nameRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val activeChk = CheckBox(context).apply {
            isChecked = selected.active
            setOnCheckedChangeListener { _, checked ->
                selected.active = checked
                workspace.markDirty("Active changed on ${selected.name}")
                onMutated()
            }
        }
        val nameEdt = compactEdit(context, selected.name) { newText ->
            if (newText.isNotBlank() && newText != selected.name) {
                workspace.renameObject(selected.id, newText)
                onMutated()
            }
        }
        nameRow.addView(activeChk)
        nameRow.addView(nameEdt, LinearLayout.LayoutParams(0, dp(26), 1f))
        header.addView(nameRow)

        val tagRow = buildTextFieldRow(context, "Tag", selected.tag) { v ->
            selected.tag = v.ifBlank { "Untagged" }
            workspace.markDirty("Tag updated")
        }
        header.addView(tagRow)
        container.addView(header)

        // Render each attached component section
        for ((index, comp) in selected.components.toList().withIndex()) {
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_secondary_panel)
                setPadding(dp(6), dp(5), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            }

            // Component Title Row
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (comp !is TransformComponent) {
                titleRow.addView(
                    CheckBox(context).apply {
                        isChecked = comp.enabled
                        scaleX = 0.8f
                        scaleY = 0.8f
                        setOnCheckedChangeListener { _, checked ->
                            comp.enabled = checked
                            workspace.markDirty("Toggled ${comp.typeId}")
                            onMutated()
                        }
                    },
                )
            }
            titleRow.addView(
                TextView(context).apply {
                    text = comp.typeId
                    setTextColor(Color.parseColor("#E0E5EC"))
                    textSize = 11f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (comp !is TransformComponent) {
                titleRow.addView(
                    TextView(context).apply {
                        text = "✕"
                        setTextColor(Color.parseColor("#B55050"))
                        textSize = 11f
                        setPadding(dp(6), dp(2), dp(4), dp(2))
                        setOnClickListener {
                            selected.removeComponentAt(index)
                            workspace.markDirty("Removed ${comp.typeId}")
                            onMutated()
                        }
                    },
                )
            }
            section.addView(titleRow)

            // Component-specific fields
            when (comp) {
                is TransformComponent -> {
                    section.addView(buildVec3Row(context, "Pos", comp.position) { workspace.markDirty("Pos") })
                    section.addView(buildVec3Row(context, "Rot", comp.rotationEuler) { workspace.markDirty("Rot") })
                    section.addView(buildVec3Row(context, "Scl", comp.scale) { workspace.markDirty("Scale") })
                }
                is SpriteRendererComponent -> {
                    section.addView(buildTextFieldRow(context, "Texture", comp.textureAssetPath) { comp.textureAssetPath = it; workspace.markDirty("Sprite tex") })
                    section.addView(buildTextFieldRow(context, "Atlas", comp.atlasAssetPath) { comp.atlasAssetPath = it; workspace.markDirty("Sprite atlas") })
                    section.addView(buildTextFieldRow(context, "Color", comp.color.toHexRgb()) { comp.color = ColorRgba.fromHex(it, comp.color.a); workspace.markDirty("Sprite color") })
                    section.addView(buildFloatPairRow(context, "W / H", comp.width, comp.height) { w, h -> comp.width = w; comp.height = h; workspace.markDirty("Sprite size") })
                    section.addView(buildFloatPairRow(context, "Order / Fr", comp.sortingOrder.toFloat(), comp.frameIndex.toFloat()) { o, f ->
                        comp.sortingOrder = o.toInt(); comp.frameIndex = f.toInt().coerceAtLeast(0); workspace.markDirty("Sprite order")
                    })
                    section.addView(buildBoolRow(context, "Flip X", comp.flipX) { comp.flipX = it; workspace.markDirty("FlipX") })
                }
                is MeshRendererComponent -> {
                    section.addView(buildEnumRow(context, "Primitive", PrimitiveMeshType.entries, comp.primitiveType) {
                        comp.primitiveType = it; workspace.markDirty("Mesh prim")
                    })
                    section.addView(buildTextFieldRow(context, "Model", comp.modelAssetPath) { comp.modelAssetPath = it; workspace.markDirty("Mesh model") })
                    section.addView(buildTextFieldRow(context, "Diffuse", comp.diffuseColor.toHexRgb()) { comp.diffuseColor = ColorRgba.fromHex(it); workspace.markDirty("Mesh diffuse") })
                    section.addView(buildFloatPairRow(context, "Shine / Alpha", comp.shininess, comp.opacity) { s, a ->
                        comp.shininess = s; comp.opacity = a.coerceIn(0f, 1f); workspace.markDirty("Mesh mat")
                    })
                }
                is CameraComponent -> {
                    section.addView(buildEnumRow(context, "Projection", CameraProjection.entries, comp.projection) {
                        comp.projection = it; workspace.markDirty("Cam proj")
                    })
                    section.addView(buildFloatPairRow(context, "Ortho / FOV", comp.orthographicSize, comp.fieldOfView) { o, f ->
                        comp.orthographicSize = o.coerceAtLeast(1f); comp.fieldOfView = f.coerceIn(20f, 120f); workspace.markDirty("Cam size")
                    })
                    section.addView(buildBoolRow(context, "Main Camera", comp.isMainCamera) { comp.isMainCamera = it; workspace.markDirty("MainCam") })
                }
                is LightComponent -> {
                    section.addView(buildEnumRow(context, "Type", LightType.entries, comp.lightType) {
                        comp.lightType = it; workspace.markDirty("Light type")
                    })
                    section.addView(buildTextFieldRow(context, "Color", comp.color.toHexRgb()) { comp.color = ColorRgba.fromHex(it); workspace.markDirty("Light color") })
                    section.addView(buildFloatPairRow(context, "Int / Range", comp.intensity, comp.range) { i, r ->
                        comp.intensity = i; comp.range = r; workspace.markDirty("Light range")
                    })
                }
                is Rigidbody2DComponent -> {
                    section.addView(buildEnumRow(context, "Body Type", PhysicsBodyType.entries, comp.bodyType) {
                        comp.bodyType = it; workspace.markDirty("RB type")
                    })
                    section.addView(buildFloatPairRow(context, "Mass / Grav", comp.mass, comp.gravityScale) { m, g ->
                        comp.mass = m.coerceAtLeast(0.05f); comp.gravityScale = g; workspace.markDirty("RB mass")
                    })
                    section.addView(buildBoolRow(context, "Fixed Rotation", comp.fixedRotation) { comp.fixedRotation = it; workspace.markDirty("FixedRot") })
                    section.addView(buildBoolRow(context, "Bullet (CCD)", comp.bullet) { comp.bullet = it; workspace.markDirty("Bullet") })
                }
                is Collider2DComponent -> {
                    section.addView(buildEnumRow(context, "Shape", ColliderShape2D.entries, comp.shape) {
                        comp.shape = it; workspace.markDirty("Col2D shape")
                    })
                    section.addView(buildFloatPairRow(context, "W / H", comp.size.x, comp.size.y) { w, h ->
                        comp.size = Vec2(w, h); workspace.markDirty("Col2D size")
                    })
                    section.addView(buildFloatPairRow(context, "Fric / Rest", comp.friction, comp.restitution) { f, r ->
                        comp.friction = f; comp.restitution = r; workspace.markDirty("Col2D mat")
                    })
                    section.addView(buildBoolRow(context, "Is Sensor", comp.isSensor) { comp.isSensor = it; workspace.markDirty("Sensor") })
                }
                is Collider3DComponent -> {
                    section.addView(buildEnumRow(context, "Shape", ColliderShape3D.entries, comp.shape) {
                        comp.shape = it; workspace.markDirty("Col3D shape")
                    })
                    section.addView(buildVec3Row(context, "Size", comp.size) { workspace.markDirty("Col3D size") })
                    section.addView(buildBoolRow(context, "Is Trigger", comp.isTrigger) { comp.isTrigger = it; workspace.markDirty("Trigger3D") })
                }
                is AudioSourceComponent -> {
                    section.addView(buildTextFieldRow(context, "Clip", comp.audioAssetPath) { comp.audioAssetPath = it; workspace.markDirty("Audio path") })
                    section.addView(buildFloatPairRow(context, "Vol / Pitch", comp.volume, comp.pitch) { v, p ->
                        comp.volume = v.coerceIn(0f, 1f); comp.pitch = p.coerceIn(0.5f, 2f); workspace.markDirty("Audio vol")
                    })
                    section.addView(buildBoolRow(context, "Loop", comp.loop) { comp.loop = it; workspace.markDirty("Audio loop") })
                    section.addView(buildBoolRow(context, "Play On Awake", comp.playOnAwake) { comp.playOnAwake = it; workspace.markDirty("Audio awake") })
                }
                is AnimatorComponent -> {
                    section.addView(buildTextFieldRow(context, "Clip", comp.animationClipPath) { comp.animationClipPath = it; workspace.markDirty("Anim clip") })
                    section.addView(buildFloatPairRow(context, "Speed / Time", comp.speed, comp.currentTime) { s, _ ->
                        comp.speed = s; workspace.markDirty("Anim speed")
                    })
                    section.addView(buildBoolRow(context, "Loop", comp.loop) { comp.loop = it; workspace.markDirty("Anim loop") })
                }
                is ParticleEmitterComponent -> {
                    section.addView(buildFloatPairRow(context, "Rate / Life", comp.emissionRate, comp.lifetime) { r, l ->
                        comp.emissionRate = r.coerceAtLeast(0f); comp.lifetime = l.coerceAtLeast(0.1f); workspace.markDirty("Particles")
                    })
                    section.addView(buildFloatPairRow(context, "Start / End", comp.startSize, comp.endSize) { s, e ->
                        comp.startSize = s; comp.endSize = e; workspace.markDirty("Particle size")
                    })
                    section.addView(buildBoolRow(context, "Playing", comp.playing) { comp.playing = it; workspace.markDirty("Particle play") })
                }
                is ScriptComponent -> {
                    section.addView(buildTextFieldRow(context, "Script", comp.scriptAssetPath) { comp.scriptAssetPath = it; workspace.markDirty("Script path") })
                    section.addView(
                        TextView(context).apply {
                            text = "Open in Script Editor"
                            setBackgroundResource(R.drawable.bg_toolbar_btn)
                            setTextColor(Color.parseColor("#E0E5EC"))
                            textSize = 11f
                            gravity = Gravity.CENTER
                            setPadding(dp(8), dp(4), dp(8), dp(4))
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(26)).apply {
                                topMargin = dp(4)
                            }
                            setOnClickListener {
                                if (comp.scriptAssetPath.isNotBlank()) onOpenScript(comp.scriptAssetPath)
                            }
                        },
                    )
                }
                is TileMapComponent -> {
                    section.addView(buildFloatPairRow(context, "Tile W / H", comp.tileWidth, comp.tileHeight) { w, h ->
                        comp.tileWidth = w.coerceAtLeast(0.25f); comp.tileHeight = h.coerceAtLeast(0.25f); workspace.markDirty("Tile size")
                    })
                    section.addView(buildTextFieldRow(context, "Tileset", comp.tilesetAssetPath) { comp.tilesetAssetPath = it; workspace.markDirty("Tileset") })
                }
                is ParallaxComponent -> {
                    section.addView(buildTextFieldRow(context, "Texture", comp.textureAssetPath) { comp.textureAssetPath = it; workspace.markDirty("Parallax tex") })
                    section.addView(buildFloatPairRow(context, "Scroll X / Y", comp.scrollFactorX, comp.scrollFactorY) { sx, sy ->
                        comp.scrollFactorX = sx; comp.scrollFactorY = sy; workspace.markDirty("Parallax scroll")
                    })
                }
            }

            container.addView(section)
        }
    }

    private fun compactEdit(context: Context, initial: String, numeric: Boolean = false, onCommit: (String) -> Unit): EditText {
        val density = context.resources.displayMetrics.density
        return EditText(context).apply {
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(Color.parseColor("#E0E5EC"))
            textSize = 11f
            setSingleLine(true)
            setPadding((5 * density).toInt(), (2 * density).toInt(), (5 * density).toInt(), (2 * density).toInt())
            if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            }
            setText(initial)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) onCommit(text.toString())
            }
            setOnEditorActionListener { _, _, _ ->
                onCommit(text.toString())
                clearFocus()
                true
            }
        }
    }

    private fun buildTextFieldRow(context: Context, label: String, value: String, onCommit: (String) -> Unit): View {
        val d = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (3 * d).toInt(), 0, 0)
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#AAB5C2"))
                    textSize = 10f
                },
                LinearLayout.LayoutParams((54 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            addView(compactEdit(context, value, numeric = false, onCommit = onCommit), LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f))
        }
    }

    private fun buildVec3Row(context: Context, label: String, vec: Vec3, onChanged: () -> Unit): View {
        val d = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (3 * d).toInt(), 0, 0)
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#AAB5C2"))
                    textSize = 10f
                },
                LinearLayout.LayoutParams((32 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            val edtX = compactEdit(context, fmt(vec.x), numeric = true) { it.toFloatOrNull()?.let { v -> vec.x = v; onChanged() } }
            val edtY = compactEdit(context, fmt(vec.y), numeric = true) { it.toFloatOrNull()?.let { v -> vec.y = v; onChanged() } }
            val edtZ = compactEdit(context, fmt(vec.z), numeric = true) { it.toFloatOrNull()?.let { v -> vec.z = v; onChanged() } }
            val lp = LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f).apply { marginStart = (2 * d).toInt() }
            addView(edtX, lp)
            addView(edtY, LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f).apply { marginStart = (2 * d).toInt() })
            addView(edtZ, LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f).apply { marginStart = (2 * d).toInt() })
        }
    }

    private fun buildFloatPairRow(context: Context, label: String, a: Float, b: Float, onCommit: (Float, Float) -> Unit): View {
        val d = context.resources.displayMetrics.density
        var curA = a
        var curB = b
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (3 * d).toInt(), 0, 0)
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#AAB5C2"))
                    textSize = 10f
                },
                LinearLayout.LayoutParams((62 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            addView(
                compactEdit(context, fmt(a), numeric = true) {
                    it.toFloatOrNull()?.let { v -> curA = v; onCommit(curA, curB) }
                },
                LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f),
            )
            addView(
                compactEdit(context, fmt(b), numeric = true) {
                    it.toFloatOrNull()?.let { v -> curB = v; onCommit(curA, curB) }
                },
                LinearLayout.LayoutParams(0, (24 * d).toInt(), 1f).apply { marginStart = (3 * d).toInt() },
            )
        }
    }

    private fun buildBoolRow(context: Context, label: String, value: Boolean, onChanged: (Boolean) -> Unit): View {
        return CheckBox(context).apply {
            text = label
            isChecked = value
            setTextColor(Color.parseColor("#AAB5C2"))
            textSize = 10f
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
    }

    private fun <E : Enum<E>> buildEnumRow(context: Context, label: String, values: List<E>, current: E, onSelected: (E) -> Unit): View {
        val d = context.resources.displayMetrics.density
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (3 * d).toInt(), 0, 0)
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(Color.parseColor("#AAB5C2"))
                    textSize = 10f
                },
                LinearLayout.LayoutParams((62 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT),
            )
            val spinner = Spinner(context).apply {
                setBackgroundResource(R.drawable.bg_input)
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, values.map { it.name })
                setSelection(values.indexOf(current).coerceAtLeast(0))
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                        onSelected(values[pos])
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                }
            }
            addView(spinner, LinearLayout.LayoutParams(0, (26 * d).toInt(), 1f))
        }
    }

    private fun fmt(v: Float): String = String.format("%.2f", v)
}
