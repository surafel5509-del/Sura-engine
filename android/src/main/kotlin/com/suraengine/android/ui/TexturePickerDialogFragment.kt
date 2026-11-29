package com.suraengine.android.ui

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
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
 * Visual Studio Texture Picker showing live decoded PNG thumbnails of all Project textures
 * PLUS built-in Asset Library textures (auto-installed into the project on tap).
 */
class TexturePickerDialogFragment : DialogFragment() {

    var onTextureSelected: ((relativePath: String) -> Unit)? = null
    var onRequestImportImage: (() -> Unit)? = null

    private data class TextureItem(
        val displayName: String,
        val relativePath: String,
        val category: String,
        val builtInId: String?,
        val installed: Boolean,
        val subtitle: String,
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val workspace = (ctx.applicationContext as SuraApplication).workspace
        val projectRoot = workspace.activeProject?.rootDir
        val currentPath = arguments?.getString("currentPath").orEmpty()
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1E222B"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        // Top action row: Search + Import + None
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32))
        }
        val searchEdit = EditText(ctx).apply {
            hint = "Search textures (hero, terrain, coin, crate...)"
            setBackgroundResource(R.drawable.bg_input)
            setTextColor(Color.parseColor("#E6ECF5"))
            setHintTextColor(Color.parseColor("#99A6BA"))
            textSize = 11f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(6) }
        }
        val btnImport = TextView(ctx).apply {
            text = "+ Import"
            setTextColor(Color.parseColor("#3CCF65"))
            textSize = 11f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener {
                dismiss()
                onRequestImportImage?.invoke()
            }
        }
        val btnClear = TextView(ctx).apply {
            text = "None"
            setTextColor(Color.parseColor("#EB4D4D"))
            textSize = 11f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_toolbar_btn)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                marginStart = dp(4)
            }
            setOnClickListener {
                onTextureSelected?.invoke("")
                dismiss()
            }
        }
        topRow.addView(searchEdit)
        topRow.addView(btnImport)
        topRow.addView(btnClear)
        root.addView(topRow)

        val categories = listOf("All", "Project", "Characters", "Terrain", "Props", "Environments", "VFX", "3D Materials")
        var selectedCategory = "All"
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

        fun collectAllItems(): List<TextureItem> {
            val map = LinkedHashMap<String, TextureItem>()
            workspace.assetDatabase?.listAll().orEmpty().forEach { asset ->
                val lower = asset.relativePath.lowercase()
                if (!asset.isDirectory && (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp"))) {
                    val dims = TextureThumbnailCache.getDimensionsLabel(projectRoot, asset.relativePath)
                    map[asset.relativePath] = TextureItem(
                        displayName = asset.name,
                        relativePath = asset.relativePath,
                        category = inferCategory(asset.relativePath),
                        builtInId = null,
                        installed = true,
                        subtitle = if (dims.isNotBlank()) dims else "Project",
                    )
                }
            }
            BuiltInAssetPackGenerator.catalog.forEach { entry ->
                if (entry.relativePath.lowercase().endsWith(".png")) {
                    val exists = projectRoot != null && Files.exists(projectRoot.resolve(entry.relativePath))
                    val existing = map[entry.relativePath]
                    val cat = when (entry.group) {
                        AssetPackGroup.CHARACTERS -> "Characters"
                        AssetPackGroup.TERRAIN -> "Terrain"
                        AssetPackGroup.PROPS -> "Props"
                        AssetPackGroup.ENVIRONMENTS -> "Environments"
                        AssetPackGroup.VFX -> "VFX"
                        AssetPackGroup.MATERIALS_3D -> "3D Materials"
                        else -> "Other"
                    }
                    val dims = if (exists) TextureThumbnailCache.getDimensionsLabel(projectRoot, entry.relativePath) else ""
                    val sheetNote = if (entry.sheetCols > 1 || entry.sheetRows > 1) "${entry.sheetCols}x${entry.sheetRows} sheet" else ""
                    val sub = listOfNotNull(
                        dims.ifBlank { null },
                        sheetNote.ifBlank { null },
                        if (exists || existing != null) "Installed" else "Built-in",
                    ).joinToString(" · ")
                    map[entry.relativePath] = TextureItem(
                        displayName = entry.title,
                        relativePath = entry.relativePath,
                        category = cat,
                        builtInId = entry.id,
                        installed = exists || existing != null,
                        subtitle = sub,
                    )
                }
            }
            return map.values.toList()
        }

        val allItems = collectAllItems()
        var displayedItems = allItems

        val recycler = RecyclerView(ctx).apply {
            layoutManager = GridLayoutManager(ctx, 4)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(300))
        }

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val card = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundResource(R.drawable.bg_inspector_card)
                    setPadding(dp(4), dp(5), dp(4), dp(5))
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        dp(94),
                    ).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    }
                }
                val img = ImageView(parent.context).apply {
                    id = 1001
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundResource(R.drawable.bg_thumb_frame)
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    layoutParams = LinearLayout.LayoutParams(dp(50), dp(50))
                }
                val tvTitle = TextView(parent.context).apply {
                    id = 1002
                    setTextColor(Color.parseColor("#E6ECF5"))
                    textSize = 10f
                    isSingleLine = true
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(3)
                    }
                }
                val tvSub = TextView(parent.context).apply {
                    id = 1003
                    setTextColor(Color.parseColor("#99A6BA"))
                    textSize = 8.5f
                    isSingleLine = true
                    gravity = Gravity.CENTER
                }
                card.addView(img)
                card.addView(tvTitle)
                card.addView(tvSub)
                return object : RecyclerView.ViewHolder(card) {}
            }

            override fun getItemCount(): Int = displayedItems.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val item = displayedItems[position]
                val card = holder.itemView as LinearLayout
                val img = card.findViewById<ImageView>(1001)
                val tvTitle = card.findViewById<TextView>(1002)
                val tvSub = card.findViewById<TextView>(1003)

                tvTitle.text = item.displayName
                tvSub.text = item.subtitle

                val bmp = if (item.installed) {
                    TextureThumbnailCache.getProjectTexture(projectRoot, item.relativePath, 96)
                        ?: item.builtInId?.let { TextureThumbnailCache.getBuiltInPreview(it, 96) }
                } else {
                    item.builtInId?.let { TextureThumbnailCache.getBuiltInPreview(it, 96) }
                }
                if (bmp != null) img.setImageBitmap(bmp) else img.setImageDrawable(null)

                val isSelected = item.relativePath.equals(currentPath, ignoreCase = true)
                card.setBackgroundResource(if (isSelected) R.drawable.bg_toolbar_btn_active else R.drawable.bg_inspector_card)

                card.setOnClickListener {
                    if (!item.installed && item.builtInId != null) {
                        workspace.installBuiltInAsset(item.builtInId)
                    }
                    onTextureSelected?.invoke(item.relativePath)
                    dismiss()
                }
            }
        }
        recycler.adapter = adapter
        root.addView(recycler)

        fun applyFilter() {
            val q = searchEdit.text?.toString()?.trim()?.lowercase().orEmpty()
            displayedItems = allItems.filter { item ->
                val catOk = when (selectedCategory) {
                    "All" -> true
                    "Project" -> item.installed
                    else -> item.category == selectedCategory
                }
                val qOk = q.isEmpty() ||
                    item.displayName.lowercase().contains(q) ||
                    item.relativePath.lowercase().contains(q) ||
                    item.category.lowercase().contains(q)
                catOk && qOk
            }
            adapter.notifyDataSetChanged()
        }

        val chipViews = mutableListOf<Pair<String, TextView>>()
        fun refreshChips() {
            chipViews.forEach { (cat, tv) ->
                val active = cat == selectedCategory
                tv.setBackgroundResource(if (active) R.drawable.bg_toolbar_btn_active else R.drawable.bg_toolbar_btn)
                tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#99A6BA"))
            }
        }
        categories.forEach { cat ->
            val tv = TextView(ctx).apply {
                text = cat
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(9), dp(3), dp(9), dp(3))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply {
                    marginEnd = dp(4)
                }
                setOnClickListener {
                    selectedCategory = cat
                    refreshChips()
                    applyFilter()
                }
            }
            chipRow.addView(tv)
            chipViews += cat to tv
        }
        refreshChips()

        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { applyFilter() }
            override fun afterTextChanged(s: Editable?) {}
        })

        return AlertDialog.Builder(ctx)
            .setTitle("Select Texture (${allItems.size} available)")
            .setView(root)
            .setNegativeButton("Close", null)
            .create()
    }

    private fun inferCategory(path: String): String {
        val p = path.lowercase()
        return when {
            p.contains("character") || p.contains("hero") || p.contains("slime") || p.contains("knight") -> "Characters"
            p.contains("terrain") || p.contains("tile") || p.contains("brick") || p.contains("platform") -> "Terrain"
            p.contains("prop") || p.contains("coin") || p.contains("crate") || p.contains("chest") -> "Props"
            p.contains("environment") || p.contains("bg_") || p.contains("cloud") || p.contains("tree") || p.contains("bush") -> "Environments"
            p.contains("vfx") || p.contains("spark") || p.contains("fire") || p.contains("smoke") -> "VFX"
            p.contains("material") -> "3D Materials"
            else -> "Project"
        }
    }

    companion object {
        fun newInstance(currentPath: String): TexturePickerDialogFragment = TexturePickerDialogFragment().apply {
            arguments = Bundle().apply { putString("currentPath", currentPath) }
        }
    }
}
