package com.suraengine.android.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.android.platform.SecureCredentialStore
import com.suraengine.editor.console.LogCategory

class SettingsDialogFragment : DialogFragment() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SuraDialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.dialog_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as SuraApplication
        val s = app.settings

        val chkFps = view.findViewById<CheckBox>(R.id.chkSetFps).apply { isChecked = s.graphics.showFpsOverlay }
        val chkCam = view.findViewById<CheckBox>(R.id.chkSetCamPreview).apply { isChecked = s.layout.showCameraPreview }
        val chkVirt = view.findViewById<CheckBox>(R.id.chkSetVirtualControls).apply { isChecked = s.input.showVirtualControlsInPlay }
        val chkAuto = view.findViewById<CheckBox>(R.id.chkSetAutoSave).apply { isChecked = s.storage.autoSaveEnabled }

        val providers = app.aiService.listProviders()
        val spnProvider = view.findViewById<Spinner>(R.id.spnSetAiProvider).apply {
            adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                providers.map { "${it.displayName} (${it.id})" },
            )
            setSelection(providers.indexOfFirst { it.id == s.ai.providerId }.coerceAtLeast(0))
        }
        val edtAiEndpoint = view.findViewById<EditText>(R.id.edtSetAiEndpoint).apply { setText(s.ai.endpointUrl) }
        val edtAiModel = view.findViewById<EditText>(R.id.edtSetAiModel).apply { setText(s.ai.modelName) }
        val edtAiKey = view.findViewById<EditText>(R.id.edtSetAiKey).apply {
            if (app.credentialStore.getSecret(SecureCredentialStore.KEY_AI_API).isNotBlank()) {
                hint = "API Key stored securely (enter new key to replace)"
            }
        }

        val edtBuildUrl = view.findViewById<EditText>(R.id.edtSetBuildServerUrl).apply {
            setText(s.build.remoteBuildServerUrl)
        }
        val edtBuildToken = view.findViewById<EditText>(R.id.edtSetBuildServerToken).apply {
            if (app.credentialStore.getSecret(SecureCredentialStore.KEY_BUILD_TOKEN).isNotBlank()) {
                hint = "Build Token stored securely (enter new token to replace)"
            }
        }

        view.findViewById<View>(R.id.btnSettingsSave).setOnClickListener {
            s.graphics.showFpsOverlay = chkFps.isChecked
            s.layout.showCameraPreview = chkCam.isChecked
            s.input.showVirtualControlsInPlay = chkVirt.isChecked
            s.storage.autoSaveEnabled = chkAuto.isChecked

            s.ai.providerId = providers[spnProvider.selectedItemPosition].id
            s.ai.endpointUrl = edtAiEndpoint.text.toString().trim()
            s.ai.modelName = edtAiModel.text.toString().trim()
            val newAiKey = edtAiKey.text.toString().trim()
            if (newAiKey.isNotEmpty()) {
                app.credentialStore.putSecret(SecureCredentialStore.KEY_AI_API, newAiKey)
            }

            s.build.remoteBuildServerUrl = edtBuildUrl.text.toString().trim()
            val newBuildTok = edtBuildToken.text.toString().trim()
            if (newBuildTok.isNotEmpty()) {
                app.credentialStore.putSecret(SecureCredentialStore.KEY_BUILD_TOKEN, newBuildTok)
            }

            app.saveSettings()
            app.workspace.console.success(LogCategory.ENGINE, "Saved SURA ENGINE settings.")
            app.workspace.notifyStateChanged()
            dismiss()
        }

        view.findViewById<View>(R.id.btnSettingsClose).setOnClickListener { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.80f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }
}
