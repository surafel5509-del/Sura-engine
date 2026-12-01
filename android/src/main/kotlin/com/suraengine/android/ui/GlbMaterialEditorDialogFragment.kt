package com.suraengine.android.ui

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.core.assets.gltf.GlbImportManifest
import com.suraengine.core.assets.gltf.GlbManifestStore
import com.suraengine.core.assets.gltf.PbrMaterialOverride
import java.nio.file.Path

/**
 * SURA STUDIO v4.1 — per-material PBR editor for imported GLB models.
 *
 * Every material slot of the model is listed separately (car body / glass / headlights / wheels /
 * interior …). Sliders and swatches edit the chosen slot only, are persisted to the model's
 * `.suraimport.json` manifest and pushed to the live viewport, so the model updates without
 * restarting Play mode. The imported GLB itself is never modified.
 */
class GlbMaterialEditorDialogFragment : DialogFragment() {

    var modelRelativePath: String = ""
    var projectRoot: Path? = null
    /** Called after a change is persisted so the runtime can hot-reload the model. */
    var onLiveChanged: ((String) -> Unit)? = null
    var onClosed: (() -> Unit)? = null

    private lateinit var manifest: GlbImportManifest
    private lateinit var store: GlbManifestStore
    private var selectedIndex: Int = 0

    private lateinit var wrapper: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var editor: LinearLayout
    private lateinit var liveLabel: TextView

    private val swatches = intArrayOf(
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#C9CED6"),
        Color.parseColor("#8A9099"),
        Color.parseColor("#2D2F33"),
        Color.parseColor("#D8392B"),
        Color.parseColor("#F0A21B"),
        Color.parseColor("#36B562"),
        Color.parseColor("#2E7DF0"),
        Color.parseColor("#7C4DFF"),
        Color.parseColor("#1B1F26"),
    )

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = Dialog(requireContext(), R.style.SuraDialog)
        val root = projectRoot
        if (root == null || modelRelativePath.isBlank()) return dialog
        store = GlbManifestStore(root)
        val loaded = store.load(modelRelativePath)
        if (loaded == null) {
            val panel = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_panel)
                setPadding(dp(18), dp(16), dp(18), dp(14))
            }
            panel.addView(label("NO MATERIAL MANIFEST", Color.parseColor("#E0A63C"), 12f, bold = true))
            panel.addView(label("Re-import this model with the GLB importer to create editable material slots.", Color.parseColor("#B5BDC8"), 10f))
            panel.addView(actionButton("CLOSE") { dismiss() })
            dialog.setContentView(panel)
            return dialog
        }
        manifest = loaded
        selectedIndex = manifest.materials.keys.minOrNull() ?: 0

        wrapper = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(label("MODEL MATERIALS", Color.parseColor("#D6D6D6"), 12f, bold = true).apply { letterSpacing = 0.14f })
        header.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        liveLabel = label("LIVE", Color.parseColor("#4CAF50"), 9f, bold = true)
        header.addView(liveLabel)
        wrapper.addView(header)
        wrapper.addView(label(modelRelativePath.substringAfterLast('/'), Color.parseColor("#9E9E9E"), 9.5f))

        chipRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        wrapper.addView(chipRow)

        val scroll = ScrollView(requireContext())
        scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(238))
        editor = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(editor)
        wrapper.addView(scroll)

        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(6), 0, 0)
        }
        actions.addView(actionButton("RESET SLOT") {
            val original = manifest.materials[selectedIndex] ?: return@actionButton
            val pristine = PbrMaterialOverride(materialIndex = original.materialIndex, name = original.name)
            manifest.materials[selectedIndex] = pristine
            persist()
            rebuild()
        })
        actions.addView(actionButton("CLOSE") { dismiss() })
        actions.addView(actionButton("SAVE", primary = true) {
            persist()
            dismiss()
        })
        wrapper.addView(actions)

        rebuild()

        dialog.setContentView(wrapper)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.7f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        return dialog
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        onClosed?.invoke()
        super.onDismiss(dialog)
    }

    // -----------------------------------------------------------------------------------------

    private fun current(): PbrMaterialOverride? = manifest.materials[selectedIndex]

    private fun rebuild() {
        chipRow.removeAllViews()
        manifest.materials.values.sortedBy { it.materialIndex }.forEach { material ->
            val selected = material.materialIndex == selectedIndex
            chipRow.addView(
                label(material.name.ifBlank { "Material ${material.materialIndex}" }, if (selected) Color.WHITE else Color.parseColor("#B5BDC8"), 9f)
                    .apply {
                        setBackgroundColor(if (selected) Color.parseColor("#2E7DF0") else Color.parseColor("#424242"))
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        isClickable = true
                        setOnClickListener {
                            selectedIndex = material.materialIndex
                            rebuild()
                        }
                    },
            )
            chipRow.addView(View(requireContext()), LinearLayout.LayoutParams(dp(5), 1))
        }

        editor.removeAllViews()
        val material = current() ?: return
        editor.addView(label("${material.name} · ${material.summary()}", Color.parseColor("#7C8798"), 9f))

        // Base colour swatches
        editor.addView(sectionLabel("BASE COLOUR"))
        val swatchRow = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        swatches.forEach { color ->
            val view = View(requireContext()).apply {
                background = GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = dp(3).toFloat()
                    setStroke(dp(1), Color.parseColor("#1B1B1B"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(22)).apply { marginEnd = dp(5) }
                isClickable = true
                setOnClickListener {
                    material.baseColorR = Color.red(color) / 255f
                    material.baseColorG = Color.green(color) / 255f
                    material.baseColorB = Color.blue(color) / 255f
                    persist()
                    rebuild()
                }
            }
            swatchRow.addView(view)
        }
        editor.addView(swatchRow)

        slider("Metallic", material.metallic) {
            material.metallic = it
            persist()
        }
        slider("Roughness", material.roughness) {
            material.roughness = it
            persist()
        }
        slider("Opacity", material.baseColorA) {
            material.baseColorA = it
            if (it < 0.999f && material.alphaMode == "OPAQUE") material.alphaMode = "BLEND"
            persist()
        }
        slider("Emissive", material.emissiveStrength / 8f) {
            material.emissiveStrength = it * 8f
            persist()
        }
        slider("Normal Scale", material.normalScale / 4f) {
            material.normalScale = it * 4f
            persist()
        }

        option("Alpha Mode", material.alphaMode) {
            material.alphaMode = when (material.alphaMode) {
                "OPAQUE" -> "MASK"
                "MASK" -> "BLEND"
                else -> "OPAQUE"
            }
            persist()
            rebuild()
        }
        option("Double Sided", if (material.doubleSided) "ON" else "OFF") {
            material.doubleSided = !material.doubleSided
            persist()
            rebuild()
        }
        option("UV V-Flip (whole model)", if (manifest.flipV) "ON" else "OFF") {
            manifest.flipV = !manifest.flipV
            persist()
            rebuild()
        }
        option("Tiling X", format(material.tilingX)) {
            material.tilingX = nextTiling(material.tilingX)
            persist()
            rebuild()
        }
        option("Tiling Y", format(material.tilingY)) {
            material.tilingY = nextTiling(material.tilingY)
            persist()
            rebuild()
        }

        textureRow("Base Colour Map", material.baseColorTexture) { picked ->
            material.baseColorTexture = picked
            persist()
            rebuild()
        }
        textureRow("Normal Map", material.normalTexture) { picked ->
            material.normalTexture = picked
            persist()
            rebuild()
        }
        textureRow("Emissive Map", material.emissiveTexture) { picked ->
            material.emissiveTexture = picked
            persist()
            rebuild()
        }
    }

    private fun sectionLabel(text: String) = label(text, Color.parseColor("#7C8798"), 8.5f, bold = true).apply {
        setPadding(0, dp(8), 0, dp(2))
    }

    private fun slider(name: String, value: Float, onChange: (Float) -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, dp(1))
        }
        val header = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(label(name, Color.parseColor("#B5BDC8"), 9f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueLabel = label("${(value * 1f).toString().take(4)}", Color.parseColor("#D6D6D6"), 9f)
        header.addView(valueLabel)
        row.addView(header)
        val seek = SeekBar(requireContext()).apply {
            max = 1000
            progress = (value.coerceIn(0f, 1f) * 1000).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) valueLabel.text = (progress / 1000f).toString().take(4)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) = Unit

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    onChange((progress / 1000f).coerceIn(0f, 1f))
                }
            })
        }
        row.addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)))
        editor.addView(row)
    }

    private fun option(name: String, value: String, onCycle: () -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(label(name, Color.parseColor("#B5BDC8"), 9f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            label(value, Color.parseColor("#D6D6D6"), 9f).apply {
                setBackgroundResource(R.drawable.bg_input)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                setOnClickListener { onCycle() }
            },
        )
        editor.addView(row)
    }

    private fun textureRow(name: String, path: String, onPicked: (String) -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(label(name, Color.parseColor("#B5BDC8"), 9f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            label(if (path.isBlank()) "Imported" else path.substringAfterLast('/'), Color.parseColor("#7C8798"), 8.5f).apply {
                setPadding(dp(4), 0, dp(6), 0)
            },
        )
        row.addView(
            label("PICK", Color.WHITE, 8.5f).apply {
                setBackgroundColor(Color.parseColor("#424242"))
                setPadding(dp(8), dp(4), dp(8), dp(4))
                isClickable = true
                setOnClickListener {
                    TexturePickerDialogFragment.newInstance(if (path.isBlank()) "" else path).apply {
                        onTextureSelected = { picked ->
                            onPicked(picked)
                        }
                    }.show(parentFragmentManager, "material_texture")
                }
            },
        )
        editor.addView(row)
    }

    private fun nextTiling(value: Float): Float {
        val steps = listOf(0.25f, 0.5f, 1f, 2f, 3f, 4f, 8f, 16f)
        val index = steps.indexOfFirst { it > value + 0.001f }
        return if (index < 0) steps.first() else steps[index]
    }

    private fun format(value: Float): String = if (value == value.toInt().toFloat()) "${value.toInt()}x" else "${value}x"

    private fun persist() {
        current()?.normalized()
        store.save(modelRelativePath, manifest)
        onLiveChanged?.invoke(modelRelativePath)
        liveLabel.text = "SAVED"
        liveLabel.postDelayed({ runCatching { liveLabel.text = "LIVE" } }, 900)
    }

    private fun label(value: String, color: Int, size: Float, bold: Boolean = false) = TextView(requireContext()).apply {
        text = value
        setTextColor(color)
        textSize = size
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun actionButton(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(requireContext()).apply {
        text = label
        textSize = 9f
        setTextColor(if (primary) Color.WHITE else Color.parseColor("#D6D6D6"))
        gravity = Gravity.CENTER
        setBackgroundColor(if (primary) Color.parseColor("#2E7DF0") else Color.parseColor("#424242"))
        setPadding(dp(12), dp(7), dp(12), dp(7))
        isClickable = true
        setOnClickListener { onClick() }
    }
}
