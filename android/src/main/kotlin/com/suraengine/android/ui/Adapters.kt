package com.suraengine.android.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.suraengine.android.R
import com.suraengine.core.assets.AssetCategory
import com.suraengine.core.assets.AssetMetadata
import com.suraengine.core.components.CameraComponent
import com.suraengine.core.components.LightComponent
import com.suraengine.core.components.MeshRendererComponent
import com.suraengine.core.components.ParticleEmitterComponent
import com.suraengine.core.components.SpriteRendererComponent
import com.suraengine.core.project.RecentProjectEntry
import com.suraengine.core.scene.GameObject
import com.suraengine.editor.console.ConsoleEntry
import com.suraengine.editor.console.LogLevel
import com.suraengine.editor.hierarchy.HierarchyRow
import java.nio.file.Path

class HierarchyAdapter(
    private val resolveObject: (String) -> GameObject?,
    private val onSelect: (HierarchyRow) -> Unit,
    private val onToggleExpand: (HierarchyRow) -> Unit,
    private val onToggleActive: (HierarchyRow) -> Unit,
    private val onLongPress: (View, HierarchyRow) -> Unit,
) : RecyclerView.Adapter<HierarchyAdapter.VH>() {

    private val items = mutableListOf<HierarchyRow>()

    fun submit(rows: List<HierarchyRow>) {
        items.clear()
        items.addAll(rows)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.rowRoot)
        val txtExpand: TextView = view.findViewById(R.id.txtExpand)
        val txtNodeIcon: TextView = view.findViewById(R.id.txtNodeIcon)
        val chkActive: CheckBox = view.findViewById(R.id.chkActive)
        val txtName: TextView = view.findViewById(R.id.txtName)
        val txtBadge: TextView = view.findViewById(R.id.txtBadge)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_hierarchy_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = items[position]
        val density = holder.itemView.resources.displayMetrics.density
        val indentPx = ((4 + row.depth * 14) * density).toInt()
        holder.root.setPadding(indentPx, 0, (4 * density).toInt(), 0)
        holder.root.setBackgroundColor(
            if (row.selected) ContextCompat.getColor(holder.itemView.context, R.color.sura_selection_row)
            else Color.TRANSPARENT,
        )

        holder.txtExpand.text = when {
            !row.hasChildren -> ""
            row.expanded -> "▾"
            else -> "▸"
        }
        holder.txtExpand.setOnClickListener {
            if (row.hasChildren) onToggleExpand(row)
        }

        val obj = resolveObject(row.id)
        val (glyph, tint) = when {
            obj?.getComponent<CameraComponent>() != null -> "◉" to "#38BDF8"
            obj?.getComponent<LightComponent>() != null -> "☀" to "#FACC15"
            obj?.getComponent<ParticleEmitterComponent>() != null -> "✦" to "#F472B6"
            obj?.getComponent<MeshRendererComponent>() != null -> "◆" to "#A78BFA"
            obj?.tag == "Player" -> "♟" to "#60A5FA"
            obj?.tag == "Collectible" -> "★" to "#FBBF24"
            obj?.tag == "Ground" -> "▤" to "#4ADE80"
            obj?.getComponent<SpriteRendererComponent>() != null -> "▣" to "#34D399"
            else -> "○" to "#99A6BA"
        }
        holder.txtNodeIcon.text = glyph
        holder.txtNodeIcon.setTextColor(Color.parseColor(tint))

        holder.chkActive.setOnCheckedChangeListener(null)
        holder.chkActive.isChecked = row.active
        holder.chkActive.setOnCheckedChangeListener { _, _ ->
            onToggleActive(row)
        }

        holder.txtName.text = row.name
        holder.txtName.setTextColor(
            if (row.selected) Color.WHITE
            else if (row.activeInHierarchy) ContextCompat.getColor(holder.itemView.context, R.color.sura_text_primary)
            else ContextCompat.getColor(holder.itemView.context, R.color.sura_text_secondary),
        )
        holder.txtBadge.text = row.primaryBadge

        holder.root.setOnClickListener { onSelect(row) }
        holder.root.setOnLongClickListener {
            onLongPress(holder.root, row)
            true
        }
    }
}

class AssetAdapter(
    private val projectRootProvider: () -> Path?,
    private val onOpenAsset: (AssetMetadata) -> Unit,
    private val onContextMenu: (View, AssetMetadata) -> Unit,
) : RecyclerView.Adapter<AssetAdapter.VH>() {

    private val items = mutableListOf<AssetMetadata>()

    fun submit(assets: List<AssetMetadata>) {
        items.clear()
        items.addAll(assets)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.assetRowRoot)
        val imgThumb: ImageView = view.findViewById(R.id.imgAssetThumb)
        val txtTag: TextView = view.findViewById(R.id.txtAssetTypeTag)
        val txtName: TextView = view.findViewById(R.id.txtAssetName)
        val txtMeta: TextView = view.findViewById(R.id.txtAssetMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_asset_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val asset = items[position]
        val isImage = asset.category == AssetCategory.TEXTURES || asset.category == AssetCategory.SPRITES
        val thumb = if (isImage && !asset.isDirectory) {
            TextureThumbnailCache.getProjectTexture(projectRootProvider(), asset.relativePath, 72)
        } else {
            null
        }
        if (thumb != null) {
            holder.imgThumb.visibility = View.VISIBLE
            holder.txtTag.visibility = View.GONE
            holder.imgThumb.setImageBitmap(thumb)
        } else {
            holder.imgThumb.visibility = View.GONE
            holder.txtTag.visibility = View.VISIBLE
            val (tagText, tagColor) = when (asset.category) {
                AssetCategory.TEXTURES, AssetCategory.SPRITES -> "PNG" to "#38BDF8"
                AssetCategory.AUDIO -> "WAV" to "#F472B6"
                AssetCategory.MODELS -> "OBJ" to "#A78BFA"
                AssetCategory.SCRIPTS -> "JAVA" to "#FBBF24"
                AssetCategory.SCENES -> "SCN" to "#4ADE80"
                AssetCategory.PREFABS -> "PFB" to "#2DD4BF"
                AssetCategory.FONTS -> "TTF" to "#E6ECF5"
                AssetCategory.ANIMATIONS -> "ANM" to "#FB923C"
                AssetCategory.MATERIALS -> "MAT" to "#F87171"
                AssetCategory.OTHER -> (if (asset.isDirectory) "DIR" else "FILE") to "#99A6BA"
            }
            holder.txtTag.text = tagText
            holder.txtTag.setTextColor(Color.parseColor(tagColor))
        }

        holder.txtName.text = asset.name
        val kb = (asset.sizeBytes / 1024L).coerceAtLeast(1L)
        val folder = asset.relativePath.substringBeforeLast('/', "Project").removePrefix("Assets/")
        holder.txtMeta.text = if (asset.isDirectory) "Folder" else "$folder · ${kb} KB"
        holder.root.setOnClickListener { onOpenAsset(asset) }
        holder.root.setOnLongClickListener {
            onContextMenu(holder.root, asset)
            true
        }
    }
}

class ConsoleAdapter : RecyclerView.Adapter<ConsoleAdapter.VH>() {

    private val items = mutableListOf<ConsoleEntry>()

    fun submit(entries: List<ConsoleEntry>) {
        items.clear()
        items.addAll(entries)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val txtLine: TextView = view.findViewById(R.id.txtConsoleLine)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_console_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = items[position]
        holder.txtLine.text = entry.formatLine()
        val color = when (entry.level) {
            LogLevel.ERROR -> Color.parseColor("#EB4D4D")
            LogLevel.WARNING -> Color.parseColor("#E8B238")
            LogLevel.SUCCESS -> Color.parseColor("#3CCF65")
            LogLevel.INFO -> Color.parseColor("#CBD5E1")
        }
        holder.txtLine.setTextColor(color)
    }
}

class ProjectListAdapter(
    private val onOpen: (RecentProjectEntry) -> Unit,
    private val onLongPress: (View, RecentProjectEntry) -> Unit,
) : RecyclerView.Adapter<ProjectListAdapter.VH>() {
    private var entries: List<RecentProjectEntry> = emptyList()

    fun submit(items: List<RecentProjectEntry>) {
        entries = items
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_asset_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = entries.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = entries[position]
        holder.txtTag.text = if (e.dimensionMode.name.contains("3D")) "3D" else "2D"
        holder.txtTag.visibility = View.VISIBLE
        holder.txtName.text = e.name
        holder.txtMeta.text = e.path
        holder.root.setOnClickListener { onOpen(e) }
        holder.root.setOnLongClickListener {
            onLongPress(it, e)
            true
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val root: View = v.findViewById(R.id.assetRowRoot)
        val txtTag: TextView = v.findViewById(R.id.txtAssetTypeTag)
        val txtName: TextView = v.findViewById(R.id.txtAssetName)
        val txtMeta: TextView = v.findViewById(R.id.txtAssetMeta)
    }
}
