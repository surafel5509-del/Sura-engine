package com.suraengine.android.ui

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.core.math.ColorRgba

/**
 * Interactive Visual Color Picker with RGBA sliders, curated studio swatches, and Hex input.
 */
class ColorPickerDialogFragment : DialogFragment() {

    var onColorSelected: ((ColorRgba) -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        var r = arguments?.getFloat("r", 1f) ?: 1f
        var g = arguments?.getFloat("g", 1f) ?: 1f
        var b = arguments?.getFloat("b", 1f) ?: 1f
        var a = arguments?.getFloat("a", 1f) ?: 1f

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#232833"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val preview = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34)).apply {
                bottomMargin = dp(8)
            }
        }
        val hexEdit = EditText(ctx).apply {
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(Color.parseColor("#E6ECF5"))
            textSize = 12f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(30)).apply {
                bottomMargin = dp(8)
            }
        }

        fun updatePreview() {
            val cr = ColorRgba(r, g, b, a)
            preview.setBackgroundColor(Color.argb((a * 255).toInt(), (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt()))
            hexEdit.setText(cr.toHexRgb())
        }

        root.addView(preview)
        root.addView(hexEdit)

        fun addSlider(label: String, initial: Float, onVal: (Float) -> Unit): SeekBar {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(28))
            }
            val tv = TextView(ctx).apply {
                text = label
                setTextColor(Color.parseColor("#99A6BA"))
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(dp(26), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val sb = SeekBar(ctx).apply {
                max = 255
                progress = (initial * 255f).toInt().coerceIn(0, 255)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            onVal(progress / 255f)
                            updatePreview()
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            row.addView(tv)
            row.addView(sb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row)
            return sb
        }

        val sbR = addSlider("R", r) { r = it }
        val sbG = addSlider("G", g) { g = it }
        val sbB = addSlider("B", b) { b = it }
        val sbA = addSlider("A", a) { a = it }

        // Preset Swatch Row
        val presets = listOf(
            "#FFFFFF", "#E6ECF5", "#2D7BE5", "#3CCF65", "#FFCA28",
            "#EB4D4D", "#A855F7", "#38BDF8", "#F97316", "#1E222B",
        )
        val swatchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(28)).apply {
                topMargin = dp(8)
            }
        }
        for (hex in presets) {
            val sw = View(ctx).apply {
                setBackgroundColor(Color.parseColor(hex))
                layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f).apply { marginEnd = dp(3) }
                setOnClickListener {
                    val c = ColorRgba.fromHex(hex, a)
                    r = c.r; g = c.g; b = c.b
                    sbR.progress = (r * 255).toInt()
                    sbG.progress = (g * 255).toInt()
                    sbB.progress = (b * 255).toInt()
                    updatePreview()
                }
            }
            swatchRow.addView(sw)
        }
        root.addView(swatchRow)
        updatePreview()

        return AlertDialog.Builder(ctx)
            .setTitle("Select Color")
            .setView(root)
            .setPositiveButton("Apply") { _, _ ->
                val typed = hexEdit.text?.toString()?.trim().orEmpty()
                val finalColor = if (typed.startsWith("#") && (typed.length == 7 || typed.length == 9)) {
                    ColorRgba.fromHex(typed, a)
                } else {
                    ColorRgba(r, g, b, a)
                }
                onColorSelected?.invoke(finalColor)
            }
            .setNegativeButton("Cancel", null)
            .create()
    }

    companion object {
        fun newInstance(color: ColorRgba): ColorPickerDialogFragment = ColorPickerDialogFragment().apply {
            arguments = Bundle().apply {
                putFloat("r", color.r)
                putFloat("g", color.g)
                putFloat("b", color.b)
                putFloat("a", color.a)
            }
        }
    }
}
