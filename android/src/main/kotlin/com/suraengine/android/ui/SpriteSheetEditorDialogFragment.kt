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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.components.SpriteRendererComponent
import java.nio.file.Files

/**
 * SURA ENGINE v3.0 2D Sprite & Sprite Sheet Editor.
 *
 * Slices any project PNG into a rows × columns animation grid, previews individual frames,
 * steps through them, and writes the chosen slicing + frame index back onto the selected
 * SpriteRendererComponent (which the runtime and viewport both honor live).
 */
class SpriteSheetEditorDialogFragment : DialogFragment() {

    var onApplied: (() -> Unit)? = null

    private var bitmap: Bitmap? = null
    private var cols = 4
    private var rows = 1
    private var frameIndex = 0
    private var targetPath = ""

    private lateinit var frameView: ImageView
    private lateinit var infoLabel: TextView

    private val density: Float by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val app = ctx.applicationContext as? SuraApplication
        val workspace = app?.workspace
        val project = workspace?.activeProject

        val selected = workspace?.primarySelectedObject
        val sprite = selected?.getComponent<SpriteRendererComponent>()
        targetPath = sprite?.textureAssetPath.orEmpty()
        cols = sprite?.spriteSheetCols?.coerceAtLeast(1) ?: 4
        rows = sprite?.spriteSheetRows?.coerceAtLeast(1) ?: 1
        frameIndex = sprite?.frameIndex ?: 0

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B1F27"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        // ---- Sheet picker ----
        val db = workspace?.assetDatabase
        db?.refresh()
        val textures = db?.listAll()?.filter { it.extension == "png" }?.map { it.relativePath }.orEmpty()

        val pickerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, textures.ifEmpty { listOf("(no PNG assets)") })
            val idx = textures.indexOf(targetPath)
            if (idx >= 0) setSelection(idx)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position in textures.indices) {
                        targetPath = textures[position]
                        loadBitmap(workspace, targetPath)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        }
        pickerRow.addView(spinner)
        root.addView(pickerRow)

        // ---- Frame preview ----
        frameView = ImageView(ctx).apply {
            setBackgroundResource(R.drawable.bg_input)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(190)).apply { topMargin = dp(6) }
        }
        root.addView(frameView)

        infoLabel = TextView(ctx).apply {
            setTextColor(Color.parseColor("#8FD4FF"))
            textSize = 10f
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(infoLabel)

        // ---- Grid controls ----
        val gridRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow.addView(stepper(ctx, "Cols", cols, 1, 16) {
            cols = it
            frameIndex = 0
            renderFrame()
        })
        gridRow.addView(stepper(ctx, "Rows", rows, 1, 16) {
            rows = it
            frameIndex = 0
            renderFrame()
        })
        root.addView(gridRow)

        // ---- Frame scrubber ----
        val frameRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        frameRow.addView(TextView(ctx).apply {
            text = "Frame"
            setTextColor(Color.parseColor("#C7D2E0"))
            textSize = 10f
            minWidth = dp(48)
        })
        frameRow.addView(SeekBar(ctx).apply {
            max = (cols * rows - 1).coerceAtLeast(1)
            progress = frameIndex.coerceIn(0, max)
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    frameIndex = progress
                    renderFrame()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })
        root.addView(frameRow)

        val actionsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        actionsRow.addView(chip(ctx, "◀ Prev") {
            frameIndex = if (frameIndex <= 0) cols * rows - 1 else frameIndex - 1
            renderFrame()
        })
        actionsRow.addView(chip(ctx, "Next ▶") {
            frameIndex = (frameIndex + 1) % (cols * rows).coerceAtLeast(1)
            renderFrame()
        })
        actionsRow.addView(chip(ctx, "Apply to Sprite") { applyToSelection(workspace) })
        root.addView(actionsRow)

        if (targetPath.isNotBlank()) loadBitmap(workspace, targetPath) else renderFrame()

        val scroll = android.widget.ScrollView(ctx).apply { addView(root) }
        return AlertDialog.Builder(ctx)
            .setTitle("Sprite Sheet Editor")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()
    }

    private fun loadBitmap(workspace: com.suraengine.editor.workspace.EditorWorkspace?, relativePath: String) {
        val project = workspace?.activeProject ?: return
        val file = runCatching { project.resolve(relativePath) }.getOrNull() ?: return
        if (!Files.exists(file)) return
        bitmap = runCatching { BitmapFactory.decodeFile(file.toAbsolutePath().toString()) }.getOrNull()
        renderFrame()
    }

    private fun renderFrame() {
        val bmp = bitmap
        if (bmp == null) {
            infoLabel.text = "Pick a sprite sheet PNG to begin"
            frameView.setImageBitmap(null)
            return
        }
        val cellW = bmp.width / cols
        val cellH = bmp.height / rows
        if (cellW <= 0 || cellH <= 0) {
            infoLabel.text = "Grid too dense for ${bmp.width}×${bmp.height}"
            return
        }
        val index = frameIndex.coerceIn(0, cols * rows - 1)
        val col = index % cols
        val row = index / cols
        val frame = runCatching {
            Bitmap.createBitmap(bmp, col * cellW, row * cellH, cellW, cellH)
        }.getOrNull()
        frameView.setImageBitmap(frame)
        // Smooth the pixel art preview without mutating the source bitmap
        frameView.setColorFilter(null)
        infoLabel.text = "${bmp.width}×${bmp.height} · grid ${cols}×${rows} · cell ${cellW}×${cellH} · frame ${index + 1}/${cols * rows}"
    }

    private fun applyToSelection(workspace: com.suraengine.editor.workspace.EditorWorkspace?) {
        if (workspace == null) {
            toast("Open a project first")
            return
        }
        val selected = workspace.primarySelectedObject
        if (selected == null) {
            toast("Select a sprite object first")
            return
        }
        var comp = selected.getComponent<SpriteRendererComponent>()
        if (comp == null) {
            comp = SpriteRendererComponent()
            selected.addComponent(comp)
        }
        if (targetPath.isNotBlank()) comp.textureAssetPath = targetPath
        comp.spriteSheetCols = cols
        comp.spriteSheetRows = rows
        comp.frameIndex = frameIndex.coerceIn(0, cols * rows - 1)
        workspace.markDirty("Applied sprite sheet grid ${cols}×${rows}")
        workspace.notifyStateChanged()
        onApplied?.invoke()
        toast("Applied to ${selected.name}")
    }

    private fun stepper(
        ctx: android.content.Context,
        caption: String,
        initial: Int,
        min: Int,
        max: Int,
        onChange: (Int) -> Unit,
    ): LinearLayout {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, dp(2), dp(6), dp(2))
        }
        val label = TextView(ctx).apply {
            text = "$caption $initial"
            setTextColor(Color.parseColor("#C7D2E0"))
            textSize = 10f
            minWidth = dp(56)
        }
        var value = initial
        box.addView(label)
        box.addView(chip(ctx, "−") {
            value = (value - 1).coerceAtLeast(min)
            label.text = "$caption $value"
            onChange(value)
        })
        box.addView(chip(ctx, "+") {
            value = (value + 1).coerceAtMost(max)
            label.text = "$caption $value"
            onChange(value)
        })
        return box
    }

    private fun chip(ctx: android.content.Context, caption: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = caption
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 9.5f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn)
            setPadding(dp(7), dp(5), dp(7), dp(5))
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
        fun newInstance(objectId: String?): SpriteSheetEditorDialogFragment = SpriteSheetEditorDialogFragment().apply {
            arguments = Bundle().apply { putString("objectId", objectId) }
        }
    }
}
