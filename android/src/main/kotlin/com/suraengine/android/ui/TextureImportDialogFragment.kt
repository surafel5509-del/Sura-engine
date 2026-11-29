package com.suraengine.android.ui

import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.core.assets.SpriteImportMode
import com.suraengine.core.assets.TextureCompression
import com.suraengine.core.assets.TextureImportSettings
import com.suraengine.core.assets.TextureImportSettingsStore
import com.suraengine.core.components.TextureFilterMode
import com.suraengine.core.components.TextureWrapMode
import java.nio.file.Path

/**
 * SURA STUDIO v4.0 — Unity-style per-texture import inspector.
 *
 * Every row cycles through its valid values on tap (thumb-friendly on a phone, no spinner theming
 * issues). Apply persists to `Assets/ImportSettings.json` and asks the runtime to hot-reload the
 * texture so the change is visible immediately in the viewport.
 */
class TextureImportDialogFragment : DialogFragment() {

    var assetRelativePath: String = ""
    var projectRoot: Path? = null
    var onApplied: ((relativePath: String, settings: TextureImportSettings) -> Unit)? = null

    private lateinit var store: TextureImportSettingsStore
    private lateinit var draft: TextureImportSettings
    private lateinit var content: LinearLayout
    private lateinit var summaryView: TextView

    private val maxSizes = listOf(64, 128, 256, 512, 1024, 2048, 4096)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val root = projectRoot
        val dialog = Dialog(requireContext(), R.style.SuraDialog)
        if (root == null || assetRelativePath.isBlank()) {
            return dialog
        }
        store = TextureImportSettingsStore(root)
        draft = store.get(assetRelativePath)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val panel = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }

        val title = TextView(requireContext()).apply {
            text = "TEXTURE IMPORT"
            setTextColor(Color.parseColor("#D6D6D6"))
            textSize = 12f
            letterSpacing = 0.16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        panel.addView(title)

        val pathView = TextView(requireContext()).apply {
            text = assetRelativePath.substringAfterLast('/')
            setTextColor(Color.parseColor("#9E9E9E"))
            textSize = 10f
            setPadding(0, dp(2), 0, dp(6))
        }
        panel.addView(pathView)

        summaryView = TextView(requireContext()).apply {
            setTextColor(Color.parseColor("#2E7DF0"))
            textSize = 9.5f
        }
        panel.addView(summaryView)

        val scroller = ScrollView(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(248))
        }
        content = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        scroller.addView(content)
        panel.addView(scroller)

        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        actions.addView(actionButton("RESET") {
            draft = TextureImportSettings.DEFAULT
            rebuild()
        })
        actions.addView(actionButton("CANCEL") { dismiss() })
        actions.addView(actionButton("APPLY", primary = true) {
            store.set(assetRelativePath, draft)
            store.save()
            onApplied?.invoke(assetRelativePath, draft.normalized())
            dismiss()
        })
        panel.addView(actions)

        rebuild()

        dialog.setContentView(panel)
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.62f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        return dialog
    }

    private fun rebuild() {
        content.removeAllViews()
        summaryView.text = draft.summary()

        row("Max Size", "${draft.maxSize} px") {
            val idx = maxSizes.indexOf(draft.maxSize).let { if (it < 0) maxSizes.indexOf(2048) else it }
            draft.maxSize = maxSizes[(idx + 1) % maxSizes.size]
        }
        row("Filter Mode", filterLabel(draft.filterMode)) {
            draft.filterMode = when (draft.filterMode) {
                TextureFilterMode.NEAREST -> TextureFilterMode.LINEAR
                TextureFilterMode.LINEAR -> TextureFilterMode.MIPMAP_LINEAR
                TextureFilterMode.MIPMAP_LINEAR -> TextureFilterMode.NEAREST
            }
        }
        row("Wrap Mode", wrapLabel(draft.wrapMode)) {
            draft.wrapMode = when (draft.wrapMode) {
                TextureWrapMode.REPEAT -> TextureWrapMode.CLAMP
                TextureWrapMode.CLAMP -> TextureWrapMode.MIRRORED_REPEAT
                TextureWrapMode.MIRRORED_REPEAT -> TextureWrapMode.REPEAT
            }
        }
        row("Compression", draft.compression.name) {
            draft.compression = when (draft.compression) {
                TextureCompression.AUTO -> TextureCompression.ETC2
                TextureCompression.ETC2 -> TextureCompression.ASTC
                TextureCompression.ASTC -> TextureCompression.NONE
                TextureCompression.NONE -> TextureCompression.AUTO
            }
        }
        row("Sprite Mode", draft.spriteMode.name.lowercase().replace('_', ' ')) {
            draft.spriteMode = when (draft.spriteMode) {
                SpriteImportMode.SINGLE -> SpriteImportMode.SPRITE_SHEET
                SpriteImportMode.SPRITE_SHEET -> SpriteImportMode.MULTIPLE
                SpriteImportMode.MULTIPLE -> SpriteImportMode.SINGLE
            }
        }
        row("Generate Mip Maps", if (draft.generateMipMaps) "ON" else "OFF") {
            draft.generateMipMaps = !draft.generateMipMaps
        }
        row("sRGB (Color)", if (draft.sRGB) "ON" else "OFF") {
            draft.sRGB = !draft.sRGB
        }
        row("Readable (CPU)", if (draft.readable) "ON" else "OFF") {
            draft.readable = !draft.readable
        }

        // Pixels-per-unit is only meaningful for sprites.
        if (draft.spriteMode != SpriteImportMode.MULTIPLE) {
            val ppu = EditText(requireContext()).apply {
                setText(draft.pixelsPerUnit.toInt().toString())
                textSize = 10f
                setTextColor(Color.parseColor("#D6D6D6"))
                setBackgroundResource(R.drawable.bg_input)
                setPadding(8, 4, 8, 4)
                setSingleLine(true)
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) runCatching { draft.pixelsPerUnit = text.toString().toFloat().coerceIn(1f, 2048f) }
                }
            }
            val line = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 4, 0, 4)
            }
            line.addView(caption("Pixels Per Unit"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(ppu, LinearLayout.LayoutParams((72 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            content.addView(line)
        }

        val hint = TextView(requireContext()).apply {
            text = "Mip maps, filter, wrap and max size are applied live in the viewport. " +
                "Compression and sprite mode are baked at export time."
            setTextColor(Color.parseColor("#7C8798"))
            textSize = 8.5f
            setPadding(0, 10, 0, 0)
        }
        content.addView(hint)
    }

    private fun row(label: String, value: String, onCycle: () -> Unit) {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 4)
        }
        line.addView(caption(label), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(requireContext()).apply {
            text = value
            setTextColor(Color.parseColor("#D6D6D6"))
            textSize = 9.5f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_input)
            setPadding(10, 5, 10, 5)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onCycle()
                rebuild()
            }
        }
        line.addView(valueView)
        content.addView(line)
    }

    private fun caption(text: String) = TextView(requireContext()).apply {
        this.text = text
        setTextColor(Color.parseColor("#B5BDC8"))
        textSize = 9.5f
    }

    private fun actionButton(text: String, primary: Boolean = false, onClick: () -> Unit) =
        TextView(requireContext()).apply {
            this.text = text
            textSize = 9.5f
            letterSpacing = 0.1f
            setTextColor(if (primary) Color.WHITE else Color.parseColor("#D6D6D6"))
            gravity = Gravity.CENTER
            setBackgroundColor(if (primary) Color.parseColor("#2E7DF0") else Color.parseColor("#424242"))
            setPadding(18, 8, 18, 8)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun filterLabel(mode: TextureFilterMode) = when (mode) {
        TextureFilterMode.NEAREST -> "Point"
        TextureFilterMode.LINEAR -> "Bilinear"
        TextureFilterMode.MIPMAP_LINEAR -> "Trilinear"
    }

    private fun wrapLabel(mode: TextureWrapMode) = when (mode) {
        TextureWrapMode.REPEAT -> "Repeat"
        TextureWrapMode.CLAMP -> "Clamp"
        TextureWrapMode.MIRRORED_REPEAT -> "Mirror"
    }
}
