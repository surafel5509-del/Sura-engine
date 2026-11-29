package com.suraengine.android.ui

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.PrimitiveMeshType
import com.suraengine.core.models.ModelTemplate3D
import com.suraengine.core.models.ProceduralMesh3D
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * SURA ENGINE v3.0 3D Model Editor.
 *
 * Create or sculpt a mesh from the 14 procedural templates, run modeling operations
 * (subdivide / extrude / twist / bend / noise / mirror / taper), preview it in a software
 * 3D viewport, and save it straight into the project as an editable Wavefront `.obj`.
 */
class ModelEditorDialogFragment : DialogFragment() {

    /** Invoked after a mesh is written to disk so the GL viewport can hot-reload it. */
    var onModelSaved: ((String) -> Unit)? = null

    private lateinit var preview: MeshPreview3DView
    private lateinit var summary: TextView
    private lateinit var mesh: ProceduralMesh3D

    private val density: Float by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val app = ctx.applicationContext as? SuraApplication
        val workspace = app?.workspace
        val project = workspace?.activeProject

        mesh = ProceduralMesh3D.createTemplate(ModelTemplate3D.CUBE)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B1F27"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        // ---- 3D Preview ----
        preview = MeshPreview3DView(ctx).apply {
            this.mesh = mesh
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(230)).apply {
                topMargin = dp(6)
            }
            setBackgroundResource(R.drawable.bg_input)
        }
        // ---- Template row ----
        val templateRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(
                ctx,
                android.R.layout.simple_spinner_dropdown_item,
                ModelTemplate3D.entries.map { "${it.displayName}  ·  ${it.category}" },
            )
            setSelection(ModelTemplate3D.entries.indexOf(ModelTemplate3D.CUBE).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    mesh = ProceduralMesh3D.createTemplate(ModelTemplate3D.entries[position])
                    preview.mesh = mesh
                    refreshSummary()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        }
        templateRow.addView(spinner)
        templateRow.addView(actionChip(ctx, "Reset") {
            preview.resetView()
        })
        root.addView(templateRow)
        root.addView(preview)

        summary = TextView(ctx).apply {
            setTextColor(Color.parseColor("#8FD4FF"))
            textSize = 10f
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(summary)
        refreshSummary()

        // ---- Modeling operations ----
        fun opRow(title: String, ops: List<Pair<String, () -> Unit>>) {
            val label = TextView(ctx).apply {
                text = title
                setTextColor(Color.parseColor("#99A6BA"))
                textSize = 9.5f
                setPadding(0, dp(4), 0, dp(2))
            }
            root.addView(label)
            var current = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            root.addView(current)
            var count = 0
            for ((text, action) in ops) {
                if (count == 3) {
                    current = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    root.addView(current)
                    count = 0
                }
                current.addView(actionChip(ctx, text) {
                    action()
                    preview.mesh = mesh
                    refreshSummary()
                })
                count++
            }
        }

        opRow(
            "GEOMETRY",
            listOf<Pair<String, () -> Unit>>(
                "Subdivide" to { mesh.subdivide() },
                "Extrude" to { mesh.extrudeTopFaces(0.4f, 0.82f) },
                "Taper" to { mesh.taperY(0.55f) },
            ),
        )
        opRow(
            "DEFORM",
            listOf<Pair<String, () -> Unit>>(
                "Twist 60°" to { mesh.twistY(60f) },
                "Bend Z" to { mesh.bendZ(28f) },
                "Noise" to { mesh.sculptNoise(0.045f) },
            ),
        )
        opRow(
            "SURFACE",
            listOf<Pair<String, () -> Unit>>(
                "Mirror X" to { mesh.mirrorX() },
                "Flip Normals" to { mesh.flipNormals() },
                "Box UVs" to { mesh.generateBoxUVs() },
            ),
        )

        // ---- Uniform scale slider ----
        val scaleLabel = TextView(ctx).apply {
            text = "Uniform Scale  1.00×"
            setTextColor(Color.parseColor("#C7D2E0"))
            textSize = 10f
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(scaleLabel)
        root.addView(SeekBar(ctx).apply {
            max = 40
            progress = 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var lastApplied = 1f
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val factor = 0.5f + progress * 0.05f
                    scaleLabel.text = "Uniform Scale  ${String.format("%.2f", factor)}×"
                    if (fromUser) {
                        val delta = factor / lastApplied
                        if (delta.isFinite() && delta > 0f) {
                            mesh.scale(delta, delta, delta)
                            lastApplied = factor
                            preview.mesh = mesh
                            refreshSummary()
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        // ---- Save row ----
        val saveRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val nameEdit = EditText(ctx).apply {
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 11f
            setText(selectedModelName(workspace?.primarySelectedObject?.id) ?: "custom_model")
            hint = "model_name"
            setPadding(dp(8), dp(5), dp(8), dp(5))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) }
        }
        saveRow.addView(nameEdit)
        saveRow.addView(actionChip(ctx, "Save .OBJ") {
            saveModel(nameEdit.text?.toString().orEmpty(), workspace, project?.rootDir?.toString())
        })
        saveRow.addView(actionChip(ctx, "Apply to Object") {
            applyToSelection(nameEdit.text?.toString().orEmpty(), workspace, project?.rootDir?.toString())
        })
        root.addView(saveRow)

        val scroll = android.widget.ScrollView(ctx).apply { addView(root) }

        return AlertDialog.Builder(ctx)
            .setTitle("3D Model Editor")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
    }

    private fun refreshSummary() {
        if (!::summary.isInitialized) return
        summary.text = "${mesh.name}  ·  ${preview.geometrySummary()}"
    }

    private fun actionChip(ctx: android.content.Context, caption: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = caption
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 9.5f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(4) }
            setOnClickListener { onClick() }
        }

    private fun selectedModelName(objectId: String?): String? {
        val app = activity?.application as? SuraApplication ?: return null
        val obj = objectId?.let { app.workspace.activeScene.getObject(it) } ?: return null
        val meshComp = obj.getComponent<MeshRendererComponent>() ?: return null
        val path = meshComp.modelAssetPath
        if (path.isBlank()) return obj.name.lowercase().replace(' ', '_')
        return path.substringAfterLast('/').substringBeforeLast('.')
    }

    private fun saveModel(rawName: String, workspace: com.suraengine.editor.workspace.EditorWorkspace?, projectRoot: String?) {
        if (workspace == null || projectRoot == null) {
            toast("Open a project first")
            return
        }
        val safe = rawName.trim().ifBlank { "custom_model" }.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        val rel = "Assets/Models/$safe.obj"
        runCatching {
            val target = workspace.activeProject!!.resolve(rel)
            Files.createDirectories(target.parent)
            mesh.name = safe
            Files.write(target, mesh.toObj().toByteArray(StandardCharsets.UTF_8))
            onModelSaved?.invoke(rel)
            workspace.console.success(com.suraengine.editor.console.LogCategory.ASSETS, "Saved 3D model $rel (${mesh.faces.size} faces)")
            toast("Saved $rel")
        }.onFailure { toast("Save failed: ${it.message}") }
    }

    private fun applyToSelection(rawName: String, workspace: com.suraengine.editor.workspace.EditorWorkspace?, projectRoot: String?) {
        if (workspace == null) {
            toast("Open a project first")
            return
        }
        val selected = workspace.primarySelectedObject
        if (selected == null) {
            toast("Select an object first")
            return
        }
        saveModel(rawName, workspace, projectRoot)
        val safe = rawName.trim().ifBlank { "custom_model" }.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        var comp = selected.getComponent<MeshRendererComponent>()
        if (comp == null) {
            comp = MeshRendererComponent()
            selected.addComponent(comp)
        }
        comp.primitiveType = PrimitiveMeshType.CUSTOM_MODEL
        comp.modelAssetPath = "Assets/Models/$safe.obj"
        comp.wireframe = false
        workspace.markDirty("Applied model ${comp.modelAssetPath}")
        workspace.notifyStateChanged()
        toast("Applied to ${selected.name}")
    }

    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun newInstance(objectId: String?): ModelEditorDialogFragment = ModelEditorDialogFragment().apply {
            arguments = Bundle().apply { putString("objectId", objectId) }
        }
    }
}
