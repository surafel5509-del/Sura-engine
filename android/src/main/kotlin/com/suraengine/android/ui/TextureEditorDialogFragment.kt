package com.suraengine.android.ui

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.math.ColorRgba
import com.suraengine.editor.console.LogCategory
import java.io.ByteArrayOutputStream
import java.nio.file.Files

/**
 * SURA STUDIO v3.0 texture painter for both 2D sprites and 3D material maps.
 *
 * Loads any PNG from the project (or creates a fresh canvas), paints with pencil / eraser /
 * bucket fill / eyedropper, then writes the result back and hot-reloads it in the GL viewport.
 */
class TextureEditorDialogFragment : DialogFragment() {

    var onTextureSaved: ((String) -> Unit)? = null

    private lateinit var canvasView: PixelCanvasView
    private lateinit var titleLabel: TextView
    private var targetPath: String = ""
    private var swatchIndex = 0

    private val density: Float by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()

    private val palette = intArrayOf(
        Color.WHITE, Color.parseColor("#C7D2E0"), Color.parseColor("#8A93A5"),
        Color.parseColor("#1F2430"), Color.parseColor("#E04A3C"), Color.parseColor("#F0913C"),
        Color.parseColor("#F2C94C"), Color.parseColor("#3CC46E"), Color.parseColor("#35B7E7"),
        Color.parseColor("#4B6FE0"), Color.parseColor("#9B5BE0"), Color.parseColor("#E05BA8"),
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val app = ctx.applicationContext as? SuraApplication
        val workspace = app?.workspace
        val project = workspace?.activeProject

        val selected = workspace?.primarySelectedObject
        val sprite = selected?.getComponent<SpriteRendererComponent>()
        val mesh = selected?.getComponent<MeshRendererComponent>()
        targetPath = sprite?.textureAssetPath?.takeIf { it.isNotBlank() }
            ?: mesh?.diffuseTexturePath?.takeIf { it.isNotBlank() }
            ?: ""

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B1F27"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        titleLabel = TextView(ctx).apply {
            setTextColor(Color.parseColor("#8FD4FF"))
            textSize = 10.5f
            setPadding(0, 0, 0, dp(4))
        }
        root.addView(titleLabel)

        // ---- Texture source picker ----
        val db = workspace?.assetDatabase
        db?.refresh()
        val textures = db?.listAll()
            ?.filter { it.extension == "png" || it.extension == "jpg" || it.extension == "jpeg" }
            ?.map { it.relativePath }
            .orEmpty()

        val pickerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val spinner = Spinner(ctx).apply {
            val options = listOf("— new 32×32 canvas —") + textures
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection((textures.indexOf(targetPath) + 1).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position == 0) {
                        targetPath = ""
                        canvasView.newCanvas(32, 32)
                        titleLabel.text = "New texture · 32×32"
                    } else {
                        targetPath = textures[position - 1]
                        loadTexture(workspace, targetPath)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        }
        pickerRow.addView(spinner)
        pickerRow.addView(chip(ctx, "64²") {
            canvasView.newCanvas(64, 64)
            targetPath = ""
            updateTitle()
        })
        pickerRow.addView(chip(ctx, "128²") {
            canvasView.newCanvas(128, 128)
            targetPath = ""
            updateTitle()
        })
        root.addView(pickerRow)

        // ---- Painting surface ----
        canvasView = PixelCanvasView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(240)).apply { topMargin = dp(6) }
            setBackgroundResource(R.drawable.bg_input)
            paintColor = palette[0]
            onColorPicked = { picked ->
                paintColor = picked
                titleLabel.text = "Picked #%08X".format(picked)
            }
        }
        root.addView(canvasView)

        // ---- Palette ----
        val paletteRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        for (i in palette.indices) {
            val color = palette[i]
            paletteRow.addView(View(ctx).apply {
                setBackgroundColor(color)
                layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) }
                setOnClickListener {
                    swatchIndex = i
                    canvasView.paintColor = color
                    canvasView.tool = PixelCanvasView.Tool.PENCIL
                    titleLabel.text = "Brush #%08X".format(color)
                }
            })
        }
        root.addView(paletteRow)

        // ---- Tools + brush size ----
        val toolsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        toolsRow.addView(chip(ctx, "Pencil") { canvasView.tool = PixelCanvasView.Tool.PENCIL })
        toolsRow.addView(chip(ctx, "Eraser") { canvasView.tool = PixelCanvasView.Tool.ERASER })
        toolsRow.addView(chip(ctx, "Fill") { canvasView.tool = PixelCanvasView.Tool.FILL })
        toolsRow.addView(chip(ctx, "Pick") { canvasView.tool = PixelCanvasView.Tool.PICKER })
        toolsRow.addView(chip(ctx, "Undo") { canvasView.undo() })
        toolsRow.addView(chip(ctx, "Flip H") { canvasView.flipHorizontal() })
        toolsRow.addView(chip(ctx, "Clear") { canvasView.clear(Color.TRANSPARENT) })
        root.addView(toolsRow)

        val brushLabel = TextView(ctx).apply {
            text = "Brush 1 px"
            setTextColor(Color.parseColor("#C7D2E0"))
            textSize = 9.5f
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(brushLabel)
        root.addView(SeekBar(ctx).apply {
            max = 15
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    canvasView.brushSize = progress + 1
                    brushLabel.text = "Brush ${progress + 1} px"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        // ---- Save / apply ----
        val saveRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        saveRow.addView(chip(ctx, "Save PNG") { save(workspace, applyToSelection = false) })
        saveRow.addView(chip(ctx, "Save + Apply") { save(workspace, applyToSelection = true) })
        root.addView(saveRow)

        // Initial content
        if (targetPath.isNotBlank()) loadTexture(workspace, targetPath) else {
            canvasView.newCanvas(32, 32)
            updateTitle()
        }

        val scroll = android.widget.ScrollView(ctx).apply { addView(root) }
        return AlertDialog.Builder(ctx)
            .setTitle("Texture Painter")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
    }

    private fun updateTitle() {
        val bmp = canvasView.currentBitmap() ?: return
        val label = targetPath.ifBlank { "<unsaved>" }
        titleLabel.text = "$label · ${bmp.width}×${bmp.height}"
    }

    private fun loadTexture(workspace: com.suraengine.editor.workspace.EditorWorkspace?, relativeOrAbsolute: String) {
        val project = workspace?.activeProject
        if (project == null) return
        val file = runCatching { project.resolve(relativeOrAbsolute) }.getOrNull()
        if (file == null || !Files.exists(file)) {
            updateTitle()
            return
        }
        val bmp = runCatching { BitmapFactory.decodeFile(file.toAbsolutePath().toString()) }.getOrNull()
        if (bmp == null) {
            titleLabel.text = "Failed to decode $relativeOrAbsolute"
            return
        }
        canvasView.setBitmap(bmp.copy(Bitmap.Config.ARGB_8888, true))
        updateTitle()
    }

    private fun save(workspace: com.suraengine.editor.workspace.EditorWorkspace?, applyToSelection: Boolean) {
        if (workspace == null) {
            toast("Open a project first")
            return
        }
        val project = workspace.activeProject
        if (project == null) {
            toast("Open a project first")
            return
        }
        val bmp = canvasView.currentBitmap()
        if (bmp == null) {
            toast("Nothing to save")
            return
        }
        val rel = if (targetPath.isBlank()) {
            val stamp = System.currentTimeMillis() % 100000
            "Assets/Textures/Painted/texture_$stamp.png"
        } else {
            targetPath
        }
        runCatching {
            val target = project.resolve(rel)
            Files.createDirectories(target.parent)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            Files.write(target, out.toByteArray())
            targetPath = rel
            onTextureSaved?.invoke(rel)
            workspace.console.success(LogCategory.ASSETS, "Saved texture $rel (${bmp.width}×${bmp.height})")
            if (applyToSelection) {
                val selected = workspace.primarySelectedObject
                selected?.getComponent<SpriteRendererComponent>()?.let { it.textureAssetPath = rel }
                selected?.getComponent<MeshRendererComponent>()?.let { it.diffuseTexturePath = rel }
                workspace.notifyStateChanged()
            }
            workspace.assetDatabase?.refresh()
            updateTitle()
            toast("Saved $rel")
        }.onFailure { toast("Save failed: ${it.message}") }
    }

    private fun chip(ctx: android.content.Context, caption: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = caption
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 9.5f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn)
            setPadding(dp(7), dp(6), dp(7), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(4) }
            setOnClickListener { onClick() }
        }

    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun newInstance(objectId: String?): TextureEditorDialogFragment = TextureEditorDialogFragment().apply {
            arguments = Bundle().apply { putString("objectId", objectId) }
        }

        /** Utility used by the color picker bridge to keep parity with the core color model. */
        fun toColorRgba(argb: Int): ColorRgba = ColorRgba(
            ((argb shr 16) and 0xFF) / 255f,
            ((argb shr 8) and 0xFF) / 255f,
            (argb and 0xFF) / 255f,
            ((argb ushr 24) and 0xFF) / 255f,
        )
    }
}
