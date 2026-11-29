package com.suraengine.android.ui

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.assets.AssetPackGroup
import com.suraengine.core.assets.BuiltInAssetPackGenerator
import java.nio.file.Files

/**
 * SURA Studio Built-in Asset Library — full offline source of 50+ procedural
 * Pixel-Art Characters, Terrain Tilesets, Props, Backgrounds, VFX, 3D Materials,
 * 3D OBJ Meshes, and Synthesized WAV SFX. Supports 1-tap Install and 1-tap Spawn into Scene.
 */
class AssetLibraryDialogFragment : DialogFragment() {

    var onAssetsChanged: (() -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val workspace = (ctx.applicationContext as SuraApplication).workspace
        val projectRoot = workspace.activeProject?.rootDir
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        val allEntries = BuiltInAssetPackGenerator.catalog
        var selectedGroup: AssetPackGroup? = null
        var filtered = allEntries

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1E222B"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34))
        }
        val searchInput = EditText(ctx).apply {
            hint = "Search ${allEntries.size} studio assets..."
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(Color.parseColor("#E6ECF5"))
            setHintTextColor(Color.parseColor("#99A6BA"))
            textSize = 11f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(6) }
        }
        val btnInstallAll = TextView(ctx).apply {
            text = "Install All (${allEntries.size})"
            setTextColor(Color.WHITE)
            textSize = 10.5f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn_active)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        topBar.addView(searchInput)
        topBar.addView(btnInstallAll)
        root.addView(topBar)

        val chipScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(30)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        val statusLabel = TextView(ctx).apply {
            text = "Tap '+ Scene' to drop directly into the level, or 'Add' to install to Assets."
            setTextColor(Color.parseColor("#99A6BA"))
            textSize = 10f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        root.addView(statusLabel)

        val recycler = RecyclerView(ctx).apply {
            layoutManager = GridLayoutManager(ctx, 3)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(320))
        }

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val card = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundResource(R.drawable.bg_inspector_card)
                    setPadding(dp(5), dp(6), dp(5), dp(5))
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        dp(122),
                    ).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    }
                }
                val thumb = ImageView(parent.context).apply {
                    id = 2001
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_thumb_frame)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
                }
                val badge = TextView(parent.context).apply {
                    id = 2005
                    setTextColor(Color.parseColor("#38BDF8"))
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_thumb_frame)
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
                }
                val title = TextView(parent.context).apply {
                    id = 2002
                    setTextColor(Color.parseColor("#E6ECF5"))
                    textSize = 10f
                    isSingleLine = true
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(3)
                    }
                }
                val meta = TextView(parent.context).apply {
                    id = 2003
                    setTextColor(Color.parseColor("#99A6BA"))
                    textSize = 8.5f
                    isSingleLine = true
                    gravity = Gravity.CENTER
                }
                val btnRow = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22)).apply {
                        topMargin = dp(4)
                    }
                }
                val btnSpawn = TextView(parent.context).apply {
                    id = 2004
                    text = "+ Scene"
                    setTextColor(Color.WHITE)
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_toolbar_btn_active)
                    layoutParams = LinearLayout.LayoutParams(0, dp(20), 1f).apply { marginEnd = dp(3) }
                }
                val btnInstall = TextView(parent.context).apply {
                    id = 2006
                    text = "Add"
                    setTextColor(Color.parseColor("#3CCF65"))
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.bg_toolbar_btn)
                    layoutParams = LinearLayout.LayoutParams(0, dp(20), 0.7f)
                }
                btnRow.addView(btnSpawn)
                btnRow.addView(btnInstall)
                card.addView(thumb)
                card.addView(badge)
                card.addView(title)
                card.addView(meta)
                card.addView(btnRow)
                return object : RecyclerView.ViewHolder(card) {}
            }

            override fun getItemCount(): Int = filtered.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val entry = filtered[position]
                val card = holder.itemView as LinearLayout
                val thumb = card.findViewById<ImageView>(2001)
                val badge = card.findViewById<TextView>(2005)
                val title = card.findViewById<TextView>(2002)
                val meta = card.findViewById<TextView>(2003)
                val btnSpawn = card.findViewById<TextView>(2004)
                val btnInstall = card.findViewById<TextView>(2006)

                title.text = entry.title
                val installed = projectRoot != null && Files.exists(projectRoot.resolve(entry.relativePath))
                val kind = when {
                    entry.sheetCols > 1 || entry.sheetRows > 1 -> "${entry.sheetCols}x${entry.sheetRows} Sheet"
                    entry.group == AssetPackGroup.AUDIO -> "WAV SFX"
                    entry.group == AssetPackGroup.MODELS_3D -> "3D OBJ"
                    else -> entry.group.label
                }
                meta.text = "$kind${if (installed) " · ✓" else ""}"

                val bmp = TextureThumbnailCache.getBuiltInPreview(entry.id, 96)
                if (bmp != null) {
                    thumb.visibility = View.VISIBLE
                    badge.visibility = View.GONE
                    thumb.setImageBitmap(bmp)
                } else {
                    thumb.visibility = View.GONE
                    badge.visibility = View.VISIBLE
                    badge.text = when (entry.group) {
                        AssetPackGroup.AUDIO -> "♪ WAV"
                        AssetPackGroup.MODELS_3D -> "◆ OBJ"
                        else -> "✦"
                    }
                }

                btnInstall.text = if (installed) "✓" else "Add"
                btnInstall.setTextColor(if (installed) Color.parseColor("#99A6BA") else Color.parseColor("#3CCF65"))
                btnInstall.setOnClickListener {
                    workspace.installBuiltInAsset(entry.id)
                    statusLabel.text = "Installed ${entry.title} -> ${entry.relativePath}"
                    notifyItemChanged(holder.bindingAdapterPosition)
                    onAssetsChanged?.invoke()
                }
                btnSpawn.setOnClickListener {
                    val created = workspace.spawnBuiltInAsset(entry.id)
                    statusLabel.text = if (created != null) {
                        "Spawned '${created.name}' into scene!"
                    } else {
                        "Installed ${entry.title}"
                    }
                    notifyItemChanged(holder.bindingAdapterPosition)
                    onAssetsChanged?.invoke()
                }
                card.setOnClickListener { btnSpawn.performClick() }
            }
        }
        recycler.adapter = adapter
        root.addView(recycler)

        fun applyFilter() {
            val q = searchInput.text?.toString()?.trim()?.lowercase().orEmpty()
            filtered = allEntries.filter { entry ->
                val gOk = selectedGroup == null || entry.group == selectedGroup
                val qOk = q.isEmpty() ||
                    entry.title.lowercase().contains(q) ||
                    entry.description.lowercase().contains(q) ||
                    entry.relativePath.lowercase().contains(q)
                gOk && qOk
            }
            adapter.notifyDataSetChanged()
        }

        val chips = mutableListOf<Pair<AssetPackGroup?, TextView>>()
        fun updateChips() {
            chips.forEach { (g, tv) ->
                val active = g == selectedGroup
                tv.setBackgroundResource(if (active) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn)
                tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#99A6BA"))
            }
        }
        val groupOptions: List<Pair<AssetPackGroup?, String>> =
            listOf(null to "All (${allEntries.size})") + AssetPackGroup.entries.map { it to it.label }
        groupOptions.forEach { (grp, label) ->
            val tv = TextView(ctx).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(3), dp(9), dp(3))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply {
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    selectedGroup = grp
                    updateChips()
                    applyFilter()
                }
            }
            chipRow.addView(tv)
            chips += grp to tv
        }
        updateChips()

        btnInstallAll.setOnClickListener {
            val count = workspace.installAllBuiltInAssets()
            statusLabel.text = "Installed full studio library ($count assets ready in project)!"
            adapter.notifyDataSetChanged()
            onAssetsChanged?.invoke()
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { applyFilter() }
            override fun afterTextChanged(s: Editable?) {}
        })

        return AlertDialog.Builder(ctx)
            .setTitle("SURA Studio Asset Library")
            .setView(root)
            .setNegativeButton("Done", null)
            .create()
    }
}
