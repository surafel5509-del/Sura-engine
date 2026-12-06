package com.suraengine.android.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.ai.generation.AiProposal
import com.suraengine.ai.generation.ProposalApplicator
import com.suraengine.ai.providers.AiProviderConfig
import com.suraengine.ai.providers.AiTaskType
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.android.platform.SecureCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AiAssistantDialogFragment : DialogFragment() {
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var currentProposal: AiProposal? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SuraDialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.dialog_ai_assistant, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as SuraApplication
        val spnTask = view.findViewById<Spinner>(R.id.spnAiTask)
        val edtPrompt = view.findViewById<EditText>(R.id.edtAiPrompt)
        val txtPreview = view.findViewById<TextView>(R.id.txtAiProposalPreview)
        val txtBadge = view.findViewById<TextView>(R.id.txtAiProviderBadge)
        val btnApprove = view.findViewById<View>(R.id.btnAiApproveApply)

        txtBadge.text = "Provider: ${app.settings.ai.providerId} (${app.settings.ai.modelName})"

        val tasks = AiTaskType.entries
        spnTask.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            tasks.map { it.name.replace('_', ' ') },
        )

        view.findViewById<View>(R.id.btnAiGenerate).setOnClickListener {
            val prompt = edtPrompt.text.toString().trim()
            if (prompt.isEmpty()) return@setOnClickListener
            val task = tasks[spnTask.selectedItemPosition]
            txtPreview.text = "Generating reviewable proposal..."
            val apiKey = app.credentialStore.getSecret(SecureCredentialStore.KEY_AI_API)
            val cfg = AiProviderConfig(
                providerId = app.settings.ai.providerId,
                endpointUrl = app.settings.ai.endpointUrl,
                modelName = app.settings.ai.modelName,
                apiKey = apiKey,
            )
            uiScope.launch {
                val proposal = withContext(Dispatchers.IO) {
                    app.aiService.generateProposal(cfg, task, prompt, app.workspace.editorScene)
                }
                currentProposal = proposal
                val preview = buildString {
                    appendLine(proposal.renderReviewSummary())
                    for (fw in proposal.fileWrites) {
                        appendLine()
                        appendLine("----- FILE PREVIEW: ${fw.relativePath} -----")
                        appendLine(fw.content)
                    }
                }
                txtPreview.text = preview
                btnApprove.isEnabled = proposal.hasChanges && !proposal.hasBlockingIssues
            }
        }

        btnApprove.setOnClickListener {
            val proposal = currentProposal ?: return@setOnClickListener
            val res = ProposalApplicator.apply(proposal, app.workspace)
            txtPreview.text = "${res.message}\n\n${proposal.renderReviewSummary()}"
            currentProposal = null
        }

        view.findViewById<View>(R.id.btnAiDiscard).setOnClickListener {
            currentProposal = null
            txtPreview.text = "Proposal discarded. No files or objects were modified."
        }

        view.findViewById<View>(R.id.btnAiClose).setOnClickListener { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.86f).toInt(),
            (resources.displayMetrics.heightPixels * 0.86f).toInt(),
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        uiScope.cancel()
    }
}
