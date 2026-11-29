package com.suraengine.android.ui

import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.core.components.ScriptComponent
import com.suraengine.core.scripting.DiagnosticSeverity
import com.suraengine.core.scripting.ScriptTemplates
import com.suraengine.editor.codeeditor.CodeEditorEngine
import com.suraengine.editor.codeeditor.SyntaxTokenType
import com.suraengine.editor.console.LogCategory
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class ScriptEditorDialogFragment : DialogFragment() {
    private var relativePath: String = "Scripts/CustomBehaviour.java"
    private var suppressWatcher = false

    private lateinit var edtCode: EditText
    private lateinit var txtLineNumbers: TextView
    private lateinit var txtDiagnostics: TextView
    private lateinit var autocompleteBar: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SuraDialog)
        relativePath = arguments?.getString(ARG_PATH) ?: relativePath
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.dialog_script_editor, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as SuraApplication
        val workspace = app.workspace
        val project = workspace.activeProject

        view.findViewById<TextView>(R.id.txtScriptTitle).text = relativePath
        edtCode = view.findViewById(R.id.edtScriptCode)
        txtLineNumbers = view.findViewById(R.id.txtLineNumbers)
        txtDiagnostics = view.findViewById(R.id.txtScriptDiagnostics)
        autocompleteBar = view.findViewById(R.id.autocompleteBar)

        val edtFind = view.findViewById<EditText>(R.id.edtScriptFind)
        val edtReplace = view.findViewById<EditText>(R.id.edtScriptReplace)

        // Load script file or initialize from template
        val initialCode = if (project != null) {
            val file = project.resolve(relativePath)
            if (Files.exists(file)) {
                String(Files.readAllBytes(file), StandardCharsets.UTF_8)
            } else {
                val cls = relativePath.substringAfterLast('/').substringBeforeLast('.').ifBlank { "CustomBehaviour" }
                ScriptTemplates.emptyBehaviour(cls)
            }
        } else {
            ScriptTemplates.emptyBehaviour("CustomBehaviour")
        }

        edtCode.setText(initialCode)
        refreshHighlightingAndLines()
        refreshDiagnostics()
        refreshAutocomplete()

        edtCode.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!suppressWatcher && count == 1 && s != null && start < s.length && s[start] == '\n') {
                    val indent = CodeEditorEngine.computeAutoIndent(s.toString(), start)
                    if (indent.isNotEmpty()) {
                        suppressWatcher = true
                        edtCode.text.insert(start + 1, indent)
                        suppressWatcher = false
                    }
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher) return
                refreshHighlightingAndLines()
                refreshDiagnostics()
                refreshAutocomplete()
            }
        })

        view.findViewById<View>(R.id.btnScriptFormat).setOnClickListener {
            val formatted = CodeEditorEngine.formatIndentation(edtCode.text.toString())
            suppressWatcher = true
            edtCode.setText(formatted)
            suppressWatcher = false
            refreshHighlightingAndLines()
            refreshDiagnostics()
        }

        view.findViewById<View>(R.id.btnScriptValidate).setOnClickListener {
            refreshDiagnostics()
        }

        view.findViewById<View>(R.id.btnScriptReplaceAll).setOnClickListener {
            val q = edtFind.text.toString()
            val r = edtReplace.text.toString()
            val (replaced, count) = CodeEditorEngine.replaceAll(edtCode.text.toString(), q, r)
            if (count > 0) {
                suppressWatcher = true
                edtCode.setText(replaced)
                suppressWatcher = false
                refreshHighlightingAndLines()
                refreshDiagnostics()
                workspace.console.info(LogCategory.SCRIPT, "Replaced $count occurrence(s) of '$q'.")
            }
        }

        view.findViewById<View>(R.id.btnScriptSave).setOnClickListener {
            saveCurrentScript(app)
        }

        view.findViewById<View>(R.id.btnScriptAttach).setOnClickListener {
            saveCurrentScript(app)
            val target = workspace.primarySelectedObject
            if (target != null) {
                val cls = relativePath.substringAfterLast('/').substringBeforeLast('.')
                val exists = target.getComponentsOfType<ScriptComponent>().any { it.scriptAssetPath == relativePath }
                if (!exists) {
                    target.addComponent(ScriptComponent(scriptAssetPath = relativePath, className = cls))
                    workspace.markDirty("Attached script $relativePath")
                    workspace.notifyStateChanged()
                    workspace.console.success(LogCategory.SCRIPT, "Attached '$relativePath' to '${target.name}'.")
                }
            }
        }

        view.findViewById<View>(R.id.btnScriptClose).setOnClickListener { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90f).toInt(),
            (resources.displayMetrics.heightPixels * 0.90f).toInt(),
        )
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun saveCurrentScript(app: SuraApplication) {
        val project = app.workspace.activeProject ?: return
        val dest = project.resolve(relativePath)
        Files.createDirectories(dest.parent)
        Files.write(dest, (edtCode.text.toString()).toByteArray(StandardCharsets.UTF_8))
        app.workspace.assetDatabase?.refresh()
        app.workspace.console.success(LogCategory.SCRIPT, "Saved script $relativePath")
        refreshDiagnostics()
    }

    private fun refreshHighlightingAndLines() {
        val text = edtCode.text
        val code = text.toString()
        val lineCount = code.count { it == '\n' } + 1
        txtLineNumbers.text = (1..lineCount).joinToString("\n")

        suppressWatcher = true
        val existingSpans = text.getSpans(0, text.length, ForegroundColorSpan::class.java)
        for (sp in existingSpans) text.removeSpan(sp)

        for (span in CodeEditorEngine.tokenize(code)) {
            if (span.start < 0 || span.end > text.length || span.start >= span.end) continue
            val color = when (span.type) {
                SyntaxTokenType.KEYWORD -> Color.parseColor("#6D9EEB")
                SyntaxTokenType.TYPE -> Color.parseColor("#76B59C")
                SyntaxTokenType.STRING -> Color.parseColor("#C29E63")
                SyntaxTokenType.COMMENT -> Color.parseColor("#6E7886")
                SyntaxTokenType.NUMBER -> Color.parseColor("#B5894A")
                SyntaxTokenType.ANNOTATION -> Color.parseColor("#B889B8")
                SyntaxTokenType.API_SYMBOL -> Color.parseColor("#88B8D8")
                SyntaxTokenType.IDENTIFIER -> Color.parseColor("#E0E5EC")
                SyntaxTokenType.PUNCTUATION -> Color.parseColor("#AAB5C2")
            }
            text.setSpan(ForegroundColorSpan(color), span.start, span.end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        suppressWatcher = false
    }

    private fun refreshDiagnostics() {
        val diags = CodeEditorEngine.analyze(edtCode.text.toString())
        if (diags.isEmpty()) {
            txtDiagnostics.text = "Sandbox Verified — 0 errors, 0 security blocks."
            txtDiagnostics.setTextColor(Color.parseColor("#4E8C62"))
        } else {
            val hasErr = diags.any { it.severity == DiagnosticSeverity.ERROR || it.severity == DiagnosticSeverity.SECURITY_BLOCK }
            txtDiagnostics.setTextColor(Color.parseColor(if (hasErr) "#B55050" else "#B5894A"))
            txtDiagnostics.text = diags.take(3).joinToString("\n") { "[${it.severity}] L${it.line}: ${it.message}" }
        }
    }

    private fun refreshAutocomplete() {
        val cursor = edtCode.selectionStart.coerceAtLeast(0)
        val suggestions = CodeEditorEngine.autocomplete(edtCode.text.toString(), cursor)
        autocompleteBar.removeAllViews()
        val d = resources.displayMetrics.density
        for (sug in suggestions.take(8)) {
            val chip = TextView(requireContext()).apply {
                text = sug.label
                setBackgroundResource(R.drawable.bg_toolbar_btn)
                setTextColor(Color.parseColor("#E0E5EC"))
                textSize = 10f
                setPadding((7 * d).toInt(), (2 * d).toInt(), (7 * d).toInt(), (2 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (22 * d).toInt(),
                ).apply { marginEnd = (4 * d).toInt() }
                setOnClickListener {
                    val pos = edtCode.selectionStart.coerceIn(0, edtCode.text.length)
                    edtCode.text.insert(pos, sug.insertText)
                }
            }
            autocompleteBar.addView(chip)
        }
    }

    companion object {
        private const val ARG_PATH = "script_path"

        fun newInstance(relativePath: String): ScriptEditorDialogFragment =
            ScriptEditorDialogFragment().apply {
                arguments = Bundle().apply { putString(ARG_PATH, relativePath) }
            }
    }
}
