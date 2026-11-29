package com.suraengine.android.ui

import android.content.ClipData
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.suraengine.android.R
import com.suraengine.core.assets.AssetCategory
import com.suraengine.core.assets.AssetMetadata
import com.suraengine.core.project.RecentProjectEntry
import com.suraengine.editor.console.ConsoleEntry
import com.suraengine.editor.console.LogLevel
import com.suraengine.editor.hierarchy.HierarchyRow

class HierarchyAdapter(
    private val onSelect: (HierarchyRow) -> Unit,
    private val onToggleExpand: (HierarchyRow) -> Unit,
    private val onToggleActive: (HierarchyRow) -> Unit,
    private val onLongPress: (View, HierarchyRow) -> Unit,
) : RecyclerView.Adapter<HierarchyAdapter.VH>() {

    private var rows: List<HierarchyRow> = emptyList()

    fun submit(newRows: List<HierarchyRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_hierarchy_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = rows[position]
        val density = holder.itemView.resources.displayMetrics.density
        val leftPad = ((4 + row.depth * 14) * density).toInt()
        holder.root.setPadding(leftPad, 0, (4 * density).toInt(), 0)

        holder.root.setBackgroundColor(
            if (row.selected) Color.parseColor("#344760") else Color.TRANSPARENT,
        )
        holder.txtExpand.text = when {
            !row.hasChildren -> ""
            row.expanded -> "▾"
            else -> "▸"
        }
        holder.txtExpand.setOnClickListener {
            if (row.hasChildren) onToggleExpand(row)
        }

        holder.chkActive.setOnCheckedChangeListener(null)
        holder.chkActive.isChecked = row.active
        holder.chkActive.setOnCheckedChangeListener { _, _ -> onToggleActive(row) }

        holder.txtName.text = row.name
        holder.txtName.setTextColor(
            if (row.activeInHierarchy) Color.parseColor("#E0E5EC") else Color.parseColor("#6E7785"),
        )
        holder.txtBadge.text = row.primaryBadge.take(8)

        holder.root.setOnClickListener { onSelect(row) }
        holder.root.setOnLongClickListener {
            onLongPress(it, row)
            true
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val root: View = v.findViewById(R.id.rowRoot)
        val txtExpand: TextView = v.findViewById(R.id.txtExpand)
        val chkActive: CheckBox = v.findViewById(R.id.chkActive)
        val txtName: TextView = v.findViewById(R.id.txtName)
        val txtBadge: TextView = v.findViewById(R.id.txtBadge)
    }
}

class AssetAdapter(
    private val onOpenAsset: (AssetMetadata) -> Unit,
    private val onContextMenu: (View, AssetMetadata) -> Unit,
) : RecyclerView.Adapter<AssetAdapter.VH>() {

    private var items: List<AssetMetadata> = emptyList()

    fun submit(newItems: List<AssetMetadata>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_asset_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.txtName.text = item.name
        val sizeStr = if (item.isDirectory) "Folder" else "${(item.sizeBytes / 1024).coerceAtLeast(1)} KB"
        holder.txtMeta.text = "${item.relativePath}  ($sizeStr)"
        holder.txtTag.text = when (item.category) {
            AssetCategory.TEXTURES -> "TEX"
            AssetCategory.SPRITES -> "SPR"
            AssetCategory.AUDIO -> "AUD"
            AssetCategory.FONTS -> "FNT"
            AssetCategory.MODELS -> "3D"
            AssetCategory.MATERIALS -> "MAT"
            AssetCategory.SCRIPTS -> "JAVA"
            AssetCategory.SCENES -> "SCN"
            AssetCategory.PREFABS -> "PFB"
            AssetCategory.ANIMATIONS -> "ANM"
            AssetCategory.OTHER -> "FILE"
        }

        holder.root.setOnClickListener { onOpenAsset(item) }
        holder.root.setOnLongClickListener { view ->
            if (!item.isDirectory) {
                val clip = ClipData.newPlainText("sura_asset", item.relativePath)
                ViewCompat.startDragAndDrop(view, clip, View.DragShadowBuilder(view), item.relativePath, 0)
            }
            onContextMenu(view, item)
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

class ConsoleAdapter : RecyclerView.Adapter<ConsoleAdapter.VH>() {
    private var entries: List<ConsoleEntry> = emptyList()

    fun submit(newEntries: List<ConsoleEntry>) {
        entries = newEntries
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_console_row, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = entries.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val entry = entries[position]
        holder.txt.text = entry.formatLine()
        holder.txt.setTextColor(
            when (entry.level) {
                LogLevel.INFO -> Color.parseColor("#E0E5EC")
                LogLevel.SUCCESS -> Color.parseColor("#4E8C62")
                LogLevel.WARNING -> Color.parseColor("#B5894A")
                LogLevel.ERROR -> Color.parseColor("#B55050")
            },
        )
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val txt: TextView = v.findViewById(R.id.txtConsoleLine)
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
