package com.suraengine.android.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.suraengine.android.R
import com.suraengine.android.SuraApplication
import com.suraengine.android.platform.SecureCredentialStore
import com.suraengine.build.*
import com.suraengine.editor.console.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AndroidBuildDialogFragment : DialogFragment() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.SuraDialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.dialog_build_export, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as SuraApplication
        val project = app.workspace.activeProject

        val edtAppName = view.findViewById<EditText>(R.id.edtBuildAppName)
        val edtPackage = view.findViewById<EditText>(R.id.edtBuildPackage)
        val edtVersionName = view.findViewById<EditText>(R.id.edtBuildVersionName)
        val edtVersionCode = view.findViewById<EditText>(R.id.edtBuildVersionCode)
        val edtMinSdk = view.findViewById<EditText>(R.id.edtBuildMinSdk)
        val spnOrientation = view.findViewById<Spinner>(R.id.spnBuildOrientation)
        val spnFormat = view.findViewById<Spinner>(R.id.spnBuildFormat)
        val spnType = view.findViewById<Spinner>(R.id.spnBuildType)
        val spnBackend = view.findViewById<Spinner>(R.id.spnBuildBackend)
        val txtLimits = view.findViewById<TextView>(R.id.txtBackendLimitations)
        val txtLog = view.findViewById<TextView>(R.id.txtBuildOutputLog)

        val defaultCfg = project?.let { AndroidBuildConfig.fromProjectConfig(it.config) } ?: AndroidBuildConfig()
        edtAppName.setText(defaultCfg.applicationName)
        edtPackage.setText(defaultCfg.packageName)
        edtVersionName.setText(defaultCfg.versionName)
        edtVersionCode.setText(defaultCfg.versionCode.toString())
        edtMinSdk.setText(defaultCfg.minSdk.toString())

        val orientations = ScreenOrientationOption.entries
        val formats = AndroidOutputFormat.entries
        val buildTypes = AndroidBuildType.entries
        val backends = BuildBackendMode.entries

        spnOrientation.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, orientations.map { it.name })
        spnFormat.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, formats.map { it.name })
        spnType.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, buildTypes.map { it.name })
        spnBackend.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, backends.map { it.displayName })

        spnBackend.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                txtLimits.text = app.buildPipeline.getBackend(backends[pos]).limitationsSummary()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        txtLimits.text = app.buildPipeline.getBackend(backends[0]).limitationsSummary()

        fun collectConfig(): AndroidBuildConfig = AndroidBuildConfig(
            packageName = edtPackage.text.toString().trim(),
            applicationName = edtAppName.text.toString().trim(),
            versionCode = edtVersionCode.text.toString().toIntOrNull() ?: 1,
            versionName = edtVersionName.text.toString().trim(),
            orientation = orientations[spnOrientation.selectedItemPosition],
            minSdk = edtMinSdk.text.toString().toIntOrNull() ?: 24,
            targetSdk = app.settings.build.defaultTargetSdk,
            buildType = buildTypes[spnType.selectedItemPosition],
            outputFormat = formats[spnFormat.selectedItemPosition],
            backendMode = backends[spnBackend.selectedItemPosition],
            remoteServerUrl = app.settings.build.remoteBuildServerUrl,
            remoteAuthToken = app.credentialStore.getSecret(SecureCredentialStore.KEY_BUILD_TOKEN),
        )

        view.findViewById<View>(R.id.btnBuildValidate).setOnClickListener {
            val proj = app.workspace.activeProject ?: return@setOnClickListener
            app.workspace.saveProject()
            val cfg = collectConfig()
            val report = ExportValidator.validate(proj, cfg)
            val summary = buildString {
                appendLine("Validation: ${if (report.isValid) "PASSED" else "FAILED"} (${report.errorCount} errors, ${report.warningCount} warnings)")
                for (issue in report.issues) {
                    appendLine("[${issue.severity}] ${issue.code}: ${issue.message}")
                }
            }
            txtLog.text = summary
            app.workspace.console.info(LogCategory.BUILD, summary)
        }

        view.findViewById<View>(R.id.btnBuildExecute).setOnClickListener {
            val proj = app.workspace.activeProject ?: return@setOnClickListener
            app.workspace.saveProject()
            val cfg = collectConfig()
            proj.config.packageName = cfg.packageName
            proj.config.versionName = cfg.versionName
            proj.config.versionCode = cfg.versionCode
            proj.config.minSdk = cfg.minSdk

            val sb = StringBuilder()
            txtLog.text = "Running build pipeline...\n"
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    app.buildPipeline.runBuild(proj, cfg, app.exportsRoot) { line ->
                        app.workspace.console.info(LogCategory.BUILD, line)
                        sb.appendLine(line)
                        activity?.runOnUiThread { txtLog.text = sb.toString() }
                    }
                }
                if (result.success) {
                    sb.appendLine("\nSUCCESS: ${result.artifactDescription}")
                    sb.appendLine("Artifact: ${result.artifactPath}")
                    app.workspace.console.success(LogCategory.BUILD, "Export finished: ${result.artifactPath}")
                } else {
                    sb.appendLine("\nFAILED: ${result.errorMessage}")
                    app.workspace.console.error(LogCategory.BUILD, "Build failed: ${result.errorMessage}")
                }
                txtLog.text = sb.toString()
            }
        }

        view.findViewById<View>(R.id.btnBuildClose).setOnClickListener { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        scope.cancel()
    }
}
