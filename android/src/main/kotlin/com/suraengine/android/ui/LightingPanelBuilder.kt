package com.suraengine.android.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.LightType
import com.suraengine.core.components.SkyPreset
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec3
import com.suraengine.editor.workspace.EditorWorkspace

/**
 * SURA STUDIO v3.0 Lighting workspace docked beside the Inspector & Settings tabs.
 *
 * Exposes the full 3D environment: sky presets, gradient colors, sun azimuth/elevation,
 * ambient light, distance fog, shadow toggles, plus quick light creation.
 */
object LightingPanelBuilder {

    fun populate(
        context: Context,
        container: LinearLayout,
        workspace: EditorWorkspace,
        onRequestColorPick: (ColorRgba, (ColorRgba) -> Unit) -> Unit,
        onMutated: () -> Unit,
    ) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()
        container.removeAllViews()
        val scene = workspace.editorScene

        fun label(caption: String, size: Float = 10.5f, bold: Boolean = false): TextView = TextView(context).apply {
            this.text = caption
            setTextColor(Color.parseColor("#99A6BA"))
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(2))
        }

        fun section(title: String): LinearLayout {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(com.suraengine.android.R.drawable.bg_panel)
                setPadding(dp(8), dp(6), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(6) }
            }
            box.addView(TextView(context).apply {
                text = title
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(4))
            })
            container.addView(box)
            return box
        }

        fun floatSlider(host: LinearLayout, title: String, value: Float, min: Float, max: Float, step: Float, onChange: (Float) -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tv = TextView(context).apply {
                text = "$title  ${String.format("%.1f", value)}"
                setTextColor(Color.parseColor("#C7D2E0"))
                textSize = 10f
                minWidth = dp(108)
            }
            val bar = SeekBar(context).apply {
                this.max = (((max - min) / step).toInt()).coerceAtLeast(1)
                progress = ((value - min) / step).toInt().coerceIn(0, this.max)
                layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        val v = min + progress * step
                        tv.text = "$title  ${String.format("%.1f", v)}"
                        if (fromUser) onChange(v)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        workspace.markDirty("Adjusted $title")
                        onMutated()
                    }
                })
            }
            row.addView(tv)
            row.addView(bar)
            host.addView(row)
        }

        fun check(host: LinearLayout, title: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
            host.addView(CheckBox(context).apply {
                text = title
                isChecked = checked
                setTextColor(Color.parseColor("#C7D2E0"))
                textSize = 10f
                setOnCheckedChangeListener { _, value ->
                    onToggle(value)
                    workspace.markDirty(title)
                    onMutated()
                }
            })
        }

        fun swatch(host: LinearLayout, title: String, color: ColorRgba, onPicked: (ColorRgba) -> Unit) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(2))
            }
            val chip = View(context).apply {
                setBackgroundColor(Color.argb((color.a * 255).toInt(), (color.r * 255).toInt(), (color.g * 255).toInt(), (color.b * 255).toInt()))
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(20)).apply { marginEnd = dp(8) }
            }
            val tv = TextView(context).apply {
                text = title
                setTextColor(Color.parseColor("#C7D2E0"))
                textSize = 10f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(chip)
            row.addView(tv)
            row.isClickable = true
            row.setOnClickListener {
                onRequestColorPick(color) { picked ->
                    onPicked(picked)
                    workspace.markDirty("Changed $title")
                    onMutated()
                }
            }
            host.addView(row)
        }

        // ---------------- Sky & Sun ----------------
        val sky = section("SKY & SUN")
        val presets = SkyPreset.entries.map { it.displayName }
        sky.addView(label("Sky Preset"))
        sky.addView(Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, presets)
            setSelection(SkyPreset.entries.indexOf(scene.skyPreset).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    scene.applySkyPreset(SkyPreset.entries[position])
                    workspace.markDirty("Applied sky preset")
                    onMutated()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32))
        })
        swatch(sky, "Sky Zenith", scene.skyTopColor) { scene.skyTopColor = it }
        swatch(sky, "Sky Horizon", scene.skyHorizonColor) { scene.skyHorizonColor = it }
        swatch(sky, "Ground Haze", scene.skyGroundColor) { scene.skyGroundColor = it }
        floatSlider(sky, "Sun Azimuth", scene.sunAzimuthDeg, 0f, 360f, 5f) { scene.sunAzimuthDeg = it }
        floatSlider(sky, "Sun Elevation", scene.sunElevationDeg, -10f, 90f, 2f) { scene.sunElevationDeg = it }

        // ---------------- Ambient & Shadows ----------------
        val amb = section("AMBIENT & SHADOWS")
        swatch(amb, "Ambient Color", scene.ambientLight) { scene.ambientLight = it }
        floatSlider(amb, "Ambient", scene.ambientLight.r, 0f, 1f, 0.02f) {
            scene.ambientLight = ColorRgba(it, it, it, 1f)
        }
        check(amb, "Directional Shadows", scene.shadowsEnabled) { scene.shadowsEnabled = it }

        // ---------------- Fog ----------------
        val fog = section("DISTANCE FOG")
        check(fog, "Enable Fog", scene.fogEnabled) { scene.fogEnabled = it }
        swatch(fog, "Fog Color", scene.fogColor) { scene.fogColor = it }
        floatSlider(fog, "Fog Start", scene.fogStart, 0f, 200f, 2f) { scene.fogStart = it }
        floatSlider(fog, "Fog End", scene.fogEnd, 10f, 500f, 5f) {
            scene.fogEnd = it.coerceAtLeast(scene.fogStart + 1f)
        }

        // ---------------- Gravity (3D) ----------------
        val phys = section("3D PHYSICS")
        floatSlider(phys, "Gravity Y", scene.gravity3D.y, -60f, 10f, 1f) {
            scene.gravity3D = Vec3(0f, it, 0f)
        }

        // ---------------- Scene lights ----------------
        val lights = section("SCENE LIGHTS")
        val lightObjects = scene.objects.values.filter { it.getComponent<LightComponent>() != null }
        if (lightObjects.isEmpty()) {
            lights.addView(label("No lights yet — add a Directional, Point or Spot light."))
        } else {
            for (go in lightObjects) {
                val comp = go.getComponent<LightComponent>() ?: continue
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(2))
                }
                row.addView(TextView(context).apply {
                    text = "${lightTypeGlyph(comp.lightType)}  ${go.name}"
                    setTextColor(Color.parseColor("#C7D2E0"))
                    textSize = 10f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(context).apply {
                    text = "int ${String.format("%.2f", comp.intensity)}"
                    setTextColor(Color.parseColor("#8E9BB0"))
                    textSize = 9f
                })
                row.isClickable = true
                row.setOnClickListener { workspace.selectSingle(go.id) }
                lights.addView(row)
            }
        }
        val quick = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        for (type in listOf(LightType.DIRECTIONAL, LightType.POINT, LightType.SPOT)) {
            quick.addView(TextView(context).apply {
                text = "+ ${type.name.lowercase().replaceFirstChar { c -> c.uppercase() }}"
                setTextColor(Color.parseColor("#E6ECF5"))
                textSize = 9.5f
                setBackgroundResource(com.suraengine.android.R.drawable.bg_toolbar_btn)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(4) }
                setOnClickListener {
                    addLight(workspace, type)
                    onMutated()
                }
            })
        }
        lights.addView(quick)
    }

    private fun lightTypeGlyph(type: LightType): String = when (type) {
        LightType.DIRECTIONAL -> "☀"
        LightType.POINT -> "●"
        LightType.SPOT -> "▽"
        LightType.LIGHT_2D_RADIAL -> "◉"
    }

    private fun addLight(workspace: EditorWorkspace, type: LightType) {
        val pos = if (workspace.dimensionMode == com.suraengine.core.engine.DimensionMode.MODE_3D) {
            Vec3(workspace.camera3D.target.x, workspace.camera3D.target.y + 4f, workspace.camera3D.target.z + 2f)
        } else {
            Vec3(workspace.camera2D.centerX, workspace.camera2D.centerY, 0f)
        }
        workspace.createPresetObject(
            when (type) {
                LightType.DIRECTIONAL -> com.suraengine.editor.workspace.ObjectPreset.DIRECTIONAL_LIGHT
                LightType.POINT -> com.suraengine.editor.workspace.ObjectPreset.POINT_LIGHT
                LightType.SPOT -> com.suraengine.editor.workspace.ObjectPreset.SPOT_LIGHT
                LightType.LIGHT_2D_RADIAL -> com.suraengine.editor.workspace.ObjectPreset.LIGHT_2D
            },
            position = pos,
        )
    }
}
