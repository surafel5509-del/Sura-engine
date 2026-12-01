package com.suraengine.android.ui

import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.core.assets.gltf.GlbAsset
import com.suraengine.core.assets.gltf.GlbImportOptions
import com.suraengine.core.assets.gltf.GlbImportResult
import com.suraengine.core.assets.gltf.GlbImporter
import com.suraengine.core.assets.gltf.GlbSeverity
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.models.MeshFace
import com.suraengine.core.models.ProceduralMesh3D
import java.nio.file.Path

/**
 * SURA STUDIO v4.1 — native GLB import dialog.
 *
 * Shows a real validation pass (mesh/material/texture/bone/clip counts, warnings and errors with
 * codes) and a live software 3D preview of the first primitive before anything is written to disk.
 * The destination folder, texture extraction, skeleton and animation import plus a uniform scale can
 * be chosen per import; the asset only lands in the project when **IMPORT** is pressed.
 */
class GlbImportDialogFragment : DialogFragment() {

    var fileName: String = "model.glb"
    var bytes: ByteArray = ByteArray(0)
    var projectRoot: Path? = null
    var onImported: ((GlbImportResult) -> Unit)? = null

    private lateinit var asset: GlbAsset
    private lateinit var options: GlbImportOptions
    private lateinit var details: LinearLayout
    private lateinit var optionsBox: LinearLayout
    private lateinit var warningsView: TextView
    private lateinit var importButton: TextView

    private val folders = listOf(
        "Assets/Models",
        "Assets/Models/Characters",
        "Assets/Models/Vehicles",
        "Assets/Models/Environment",
        "Assets/Models/Props",
    )
    private val scales = listOf(0.01f, 0.1f, 1f, 10f, 100f)

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = Dialog(requireContext(), R.style.SuraDialog)
        val root = projectRoot
        if (root == null || bytes.isEmpty()) return dialog

        val parsed = runCatching { GlbImporter.preflight(fileName, bytes) }.getOrElse { error ->
            val panel = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_panel)
                setPadding(dp(18), dp(16), dp(18), dp(14))
            }
            panel.addView(text("IMPORT FAILED", Color.parseColor("#E5533D"), 13f, bold = true))
            panel.addView(text(fileName, Color.parseColor("#D6D6D6"), 10f))
            panel.addView(
                text(
                    error.message ?: "The file could not be parsed as GLB 2.0.",
                    Color.parseColor("#B5BDC8"),
                    10f,
                ).apply { setPadding(0, dp(8), 0, dp(10)) },
            )
            panel.addView(button("CLOSE", primary = false) { dismiss() })
            dialog.setContentView(panel)
            return dialog
        }
        asset = parsed
        options = GlbImportOptions()

        val panel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val header = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(text("IMPORT GLB MODEL", Color.parseColor("#D6D6D6"), 12f, bold = true).apply { letterSpacing = 0.14f })
        header.addView(View(requireContext()), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(text(if (asset.errorCount > 0) "${asset.errorCount} ERRORS" else "VALIDATED", statusColor(), 9.5f, bold = true))
        panel.addView(header)
        panel.addView(text(fileName, Color.parseColor("#9E9E9E"), 10f).apply { setPadding(0, dp(2), 0, dp(6)) })

        val body = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(
            createPreview(),
            LinearLayout.LayoutParams(0, dp(150), 1.1f).apply { marginEnd = dp(10) },
        )

        val infoColumn = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        infoColumn.addView(text(asset.summary(), Color.parseColor("#B5BDC8"), 9.5f))
        if (asset.generator.isNotBlank()) {
            infoColumn.addView(text("Generator: ${asset.generator}", Color.parseColor("#7C8798"), 8.5f))
        }
        if (asset.extensionsUsed.isNotEmpty()) {
            infoColumn.addView(
                text("Extensions: ${asset.extensionsUsed.joinToString(", ")}", Color.parseColor("#7C8798"), 8.5f),
            )
        }
        body.addView(infoColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(body)

        warningsView = text("", Color.parseColor("#E0A63C"), 8.8f).apply { setPadding(0, dp(6), 0, 0) }
        panel.addView(warningsView)

        val scroll = ScrollView(requireContext())
        scroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120))
        details = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(details)
        panel.addView(scroll)

        optionsBox = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }
        panel.addView(optionsBox)

        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        actions.addView(button("CANCEL") { dismiss() })
        importButton = button("IMPORT ${if (asset.errorCount > 0) "ANYWAY" else ""}".trim(), primary = true) { runImport(root) }
        if (asset.errorCount > 0) importButton.setTextColor(Color.parseColor("#FFB4A8"))
        actions.addView(importButton)
        panel.addView(actions)

        rebuildDetails()
        rebuildOptions()

        dialog.setContentView(panel)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.86f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        return dialog
    }

    private fun statusColor(): Int = when {
        asset.errorCount > 0 -> Color.parseColor("#E5533D")
        asset.warningCount > 0 -> Color.parseColor("#E0A63C")
        else -> Color.parseColor("#4CAF50")
    }

    private fun createPreview(): View {
        val preview = MeshPreview3DView(requireContext()).apply {
            setBackgroundColor(Color.parseColor("#1B1F26"))
            showSolid = true
            showWireframe = true
            mesh = firstPrimitiveMesh()
        }
        return preview
    }

    /** Converts the first primitive into the editor's procedural mesh so the dialog shows real geometry. */
    private fun firstPrimitiveMesh(): ProceduralMesh3D? {
        val primitive = asset.meshes.firstOrNull()?.primitives?.firstOrNull() ?: return null
        val vertexCount = primitive.vertexCount
        if (vertexCount == 0) return null
        val cap = 6000
        val mesh = ProceduralMesh3D(name = asset.meshes.first().displayName)
        val count = minOf(vertexCount, cap)
        for (i in 0 until count) {
            mesh.vertices.add(
                Vec3(
                    primitive.positions[i * 3],
                    primitive.positions[i * 3 + 1],
                    primitive.positions[i * 3 + 2],
                ),
            )
            mesh.uvs.add(Vec2(0f, 0f))
        }
        val indices = primitive.indices
        var t = 0
        while (t + 2 < indices.size && mesh.faces.size < cap) {
            val a = indices[t]
            val b = indices[t + 1]
            val c = indices[t + 2]
            if (a < count && b < count && c < count) {
                mesh.faces.add(MeshFace(intArrayOf(a, b, c), intArrayOf(0, 0, 0)))
            }
            t += 3
        }
        return mesh.takeIf { it.faces.isNotEmpty() }
    }

    private fun rebuildDetails() {
        details.removeAllViews()
        if (asset.diagnostics.isEmpty()) {
            details.addView(text("No warnings — every feature in this file is supported.", Color.parseColor("#4CAF50"), 9f))
            warningsView.visibility = View.GONE
            return
        }
        warningsView.text = "${asset.diagnostics.size} import diagnostic(s) — nothing is dropped silently:"
        asset.diagnostics.take(14).forEach { diagnostic ->
            val color = when (diagnostic.severity) {
                GlbSeverity.ERROR -> Color.parseColor("#E5533D")
                GlbSeverity.WARNING -> Color.parseColor("#E0A63C")
                GlbSeverity.INFO -> Color.parseColor("#7C8798")
            }
            details.addView(
                text("• ${diagnostic.code}: ${diagnostic.message}", color, 8.6f).apply {
                    setPadding(0, dp(2), 0, 0)
                },
            )
        }
        if (asset.diagnostics.size > 14) {
            details.addView(text("… ${asset.diagnostics.size - 14} more", Color.parseColor("#7C8798"), 8.6f))
        }
    }

    private fun rebuildOptions() {
        optionsBox.removeAllViews()
        optionRow("Destination", options.destinationFolder) {
            val next = (folders.indexOf(options.destinationFolder) + 1) % folders.size
            options.destinationFolder = folders[next]
        }
        optionRow("Extract Textures", if (options.importTextures) "ON" else "OFF") {
            options.importTextures = !options.importTextures
        }
        optionRow("Import Skeleton", if (options.importSkeleton) "ON" else "OFF") {
            options.importSkeleton = !options.importSkeleton
        }
        optionRow("Import Animations", if (options.importAnimations) "ON" else "OFF") {
            options.importAnimations = !options.importAnimations
        }
        optionRow("Mip Maps", if (options.generateMipMaps) "ON" else "OFF") {
            options.generateMipMaps = !options.generateMipMaps
        }
        optionRow("UV V-Flip", if (options.flipV) "ON" else "OFF") {
            options.flipV = !options.flipV
            rebuildOptions()
        }
        optionRow("Uniform Scale", "${options.uniformScale}") {
            val next = (scales.indexOf(options.uniformScale) + 1).mod(scales.size)
            options.uniformScale = scales[next]
        }
    }

    private fun optionRow(label: String, value: String, onCycle: () -> Unit) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        row.addView(text(label, Color.parseColor("#B5BDC8"), 9f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            text(value, Color.parseColor("#D6D6D6"), 9f).apply {
                setBackgroundResource(R.drawable.bg_input)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                setOnClickListener {
                    onCycle()
                    rebuildOptions()
                }
            },
        )
        optionsBox.addView(row)
    }

    private fun runImport(root: Path) {
        importButton.isEnabled = false
        importButton.text = "IMPORTING…"
        val result = runCatching { GlbImporter.import(root, fileName, bytes, options) }.getOrElse { error ->
            importButton.isEnabled = true
            importButton.text = "RETRY IMPORT"
            warningsView.visibility = View.VISIBLE
            warningsView.text = "Import failed: ${error.message}"
            return
        }
        onImported?.invoke(result)
        dismiss()
    }

    private fun text(value: String, color: Int, size: Float, bold: Boolean = false) = TextView(requireContext()).apply {
        text = value
        setTextColor(color)
        textSize = size
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(requireContext()).apply {
        text = label
        textSize = 9.5f
        letterSpacing = 0.08f
        setTextColor(if (primary) Color.WHITE else Color.parseColor("#D6D6D6"))
        gravity = Gravity.CENTER
        setBackgroundColor(if (primary) Color.parseColor("#2E7DF0") else Color.parseColor("#424242"))
        setPadding(dp(16), dp(8), dp(16), dp(8))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }
}
