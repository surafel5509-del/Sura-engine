package com.suraengine.android.ui

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.Spinner
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.project.RecentProjectEntry
import com.suraengine.editor.console.LogCategory
import java.nio.file.Path

class ProjectHubDialogFragment : DialogFragment() {
    var onRequestBackupZip: (() -> Unit)? = null
    var onRequestRestoreZip: (() -> Unit)? = null

    private lateinit var adapter: ProjectListAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SuraDialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.dialog_project_hub, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as SuraApplication
        val edtName = view.findViewById<EditText>(R.id.edtNewProjectName)
        val spnTemplate = view.findViewById<Spinner>(R.id.spnProjectTemplate)
        val recycler = view.findViewById<RecyclerView>(R.id.recyclerProjects)

        val templates = ProjectTemplate.entries
        spnTemplate.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            templates.map { it.displayName },
        )

        adapter = ProjectListAdapter(
            onOpen = { entry ->
                runCatching {
                    app.workspace.openProject(java.nio.file.Paths.get(entry.path))
                    dismiss()
                }.onFailure {
                    app.workspace.console.error(LogCategory.ENGINE, "Open project failed: ${it.message}")
                }
            },
            onLongPress = { anchor, entry -> showProjectItemMenu(anchor, entry, app) },
        )
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter
        refreshProjects(app)

        view.findViewById<View>(R.id.btnCreateProject).setOnClickListener {
            val name = edtName.text.toString().trim().ifEmpty { "SuraGame_${System.currentTimeMillis() % 1000}" }
            val template = templates[spnTemplate.selectedItemPosition]
            app.workspace.createNewProject(name, template)
            dismiss()
        }

        view.findViewById<View>(R.id.btnProjectBackup).setOnClickListener {
            onRequestBackupZip?.invoke()
            dismiss()
        }

        view.findViewById<View>(R.id.btnProjectRestore).setOnClickListener {
            onRequestRestoreZip?.invoke()
            dismiss()
        }

        view.findViewById<View>(R.id.btnProjectHubClose).setOnClickListener { dismiss() }
    }

    private fun refreshProjects(app: SuraApplication) {
        adapter.submit(app.projectManager.listRecentProjects())
    }

    private fun showProjectItemMenu(anchor: View, entry: RecentProjectEntry, app: SuraApplication) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, 1, 0, "Open")
            menu.add(0, 2, 1, "Duplicate")
            menu.add(0, 3, 2, "Rename")
            menu.add(0, 4, 3, "Delete...")
            setOnMenuItemClickListener { item ->
                val path = java.nio.file.Paths.get(entry.path)
                when (item.itemId) {
                    1 -> {
                        app.workspace.openProject(path)
                        dismiss()
                    }
                    2 -> {
                        app.projectManager.duplicateProject(path, "${entry.name} Copy")
                        refreshProjects(app)
                    }
                    3 -> {
                        val input = EditText(requireContext()).apply { setText(entry.name) }
                        AlertDialog.Builder(requireContext())
                            .setTitle("Rename Project")
                            .setView(input)
                            .setPositiveButton("Rename") { _, _ ->
                                val newName = input.text.toString().trim()
                                if (newName.isNotEmpty()) {
                                    val (proj, scene) = app.projectManager.openProject(path)
                                    app.projectManager.renameProject(proj, scene, newName)
                                    refreshProjects(app)
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    4 -> {
                        AlertDialog.Builder(requireContext())
                            .setTitle("Delete Project '${entry.name}'?")
                            .setMessage("This permanently removes project files from workspace storage. Continue?")
                            .setPositiveButton("Delete") { _, _ ->
                                app.projectManager.deleteProject(path)
                                app.workspace.console.warn(LogCategory.ENGINE, "Deleted project '${entry.name}'.")
                                refreshProjects(app)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
                true
            }
            show()
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.85f).toInt(),
            (resources.displayMetrics.heightPixels * 0.85f).toInt(),
        )
    }
}
