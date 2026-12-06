package com.suraengine.core.scripting

import com.suraengine.core.audio.AudioEngine
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.physics.PhysicsWorld2D
import com.suraengine.core.physics.PhysicsWorld3D
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene

enum class DiagnosticSeverity {
    INFO,
    WARNING,
    ERROR,
    SECURITY_BLOCK,
}

data class ScriptDiagnostic(
    val line: Int,
    val column: Int,
    val severity: DiagnosticSeverity,
    val message: String,
    val code: String = "SURA_SCRIPT",
)

data class ScriptDocument(
    val relativePath: String,
    val className: String,
    var sourceCode: String,
    var isDirty: Boolean = false,
)

class ScriptContext(
    val scene: Scene,
    val gameObject: GameObject,
    val physics2D: PhysicsWorld2D?,
    val audio: AudioEngine?,
    val input: InputSnapshot,
    val onLog: (String) -> Unit = {},
    val onLoadScene: (String) -> Unit = {},
    val physics3D: PhysicsWorld3D? = null,
    val onSetCamera3D: ((Float, Float, Float, Float, Float, Float) -> Unit)? = null,
    val onHudText: ((String) -> Unit)? = null,
)

data class ScriptExecutionResult(
    val success: Boolean,
    val diagnostics: List<ScriptDiagnostic> = emptyList(),
    val instructionsExecuted: Int = 0,
    val errorMessage: String? = null,
)
