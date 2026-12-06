package com.suraengine.ai.providers

import com.suraengine.core.serialization.JsonCodec
import com.suraengine.core.serialization.JsonValue
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

enum class AiTaskType {
    GENERATE_GAME_OBJECT,
    GENERATE_SCRIPT,
    GENERATE_SCENE_LAYOUT,
    EXPLAIN_ERROR,
    SUGGEST_FIX,
    PHYSICS_ADVISOR,
    ASSET_SUGGESTION,
    ENGINE_HELP,
}

data class AiProviderConfig(
    val providerId: String,
    val endpointUrl: String = "",
    val modelName: String = "",
    val apiKey: String = "", // Supplied dynamically from Android Keystore; NEVER hardcoded.
    val timeoutMillis: Int = 25_000,
)

data class AiRequest(
    val taskType: AiTaskType,
    val userPrompt: String,
    val sceneContextSummary: String = "",
    val errorText: String = "",
)

data class AiResponse(
    val success: Boolean,
    val providerId: String,
    val text: String,
    val errorMessage: String? = null,
)

interface AiProvider {
    val id: String
    val displayName: String
    val requiresApiKey: Boolean
    fun complete(config: AiProviderConfig, systemPrompt: String, request: AiRequest): AiResponse
}

/**
 * OpenAI-compatible HTTP chat completions provider (OpenAI, OpenRouter, Ollama, Groq, custom endpoints).
 * Uses standard JDK HttpURLConnection to avoid unnecessary dependency bloat.
 */
class OpenAiCompatibleProvider : AiProvider {
    override val id: String = "openai_compatible"
    override val displayName: String = "OpenAI-Compatible API"
    override val requiresApiKey: Boolean = true

    override fun complete(config: AiProviderConfig, systemPrompt: String, request: AiRequest): AiResponse {
        val endpoint = config.endpointUrl.trim().ifEmpty { "https://api.openai.com/v1/chat/completions" }
        val isLocal = endpoint.startsWith("http://localhost") || endpoint.startsWith("http://127.0.0.1") || endpoint.startsWith("http://10.")
        if (config.apiKey.isBlank() && !isLocal) {
            return AiResponse(false, id, "", "API key is not configured. Add your API key in Settings > AI.")
        }

        val payload = JsonValue.JObject()
            .put("model", config.modelName.ifBlank { "gpt-4o-mini" })
            .put("temperature", 0.3)
            .put(
                "messages",
                JsonValue.JArray()
                    .add(JsonValue.JObject().put("role", "system").put("content", systemPrompt))
                    .add(JsonValue.JObject().put("role", "user").put("content", buildUserContent(request))),
            )

        return try {
            val conn = (URI.create(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = config.timeoutMillis
                readTimeout = config.timeoutMillis
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (config.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                }
            }
            conn.outputStream.use { it.write(JsonCodec.stringify(payload, false).toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use(BufferedReader::readText) }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                return AiResponse(false, id, "", "HTTP $code from provider: ${body.take(300)}")
            }
            val parsed = JsonCodec.parseObject(body)
            val firstChoice = parsed.array("choices")?.items?.firstOrNull() as? JsonValue.JObject
            val content = firstChoice?.obj("message")?.string("content") ?: ""
            AiResponse(true, id, content)
        } catch (ex: Exception) {
            AiResponse(false, id, "", "Network error contacting AI provider: ${ex.message}")
        }
    }

    private fun buildUserContent(req: AiRequest): String = buildString {
        appendLine("Task: ${req.taskType.name}")
        if (req.sceneContextSummary.isNotBlank()) {
            appendLine("Scene Context:\n${req.sceneContextSummary}")
        }
        if (req.errorText.isNotBlank()) {
            appendLine("Error / Log:\n${req.errorText}")
        }
        appendLine("Request:\n${req.userPrompt}")
    }
}

/**
 * Anthropic Claude Messages API provider.
 */
class AnthropicProvider : AiProvider {
    override val id: String = "anthropic"
    override val displayName: String = "Anthropic Claude API"
    override val requiresApiKey: Boolean = true

    override fun complete(config: AiProviderConfig, systemPrompt: String, request: AiRequest): AiResponse {
        if (config.apiKey.isBlank()) {
            return AiResponse(false, id, "", "Anthropic API key is not configured. Add it in Settings > AI.")
        }
        val endpoint = config.endpointUrl.trim().ifEmpty { "https://api.anthropic.com/v1/messages" }
        val payload = JsonValue.JObject()
            .put("model", config.modelName.ifBlank { "claude-3-5-sonnet-latest" })
            .put("max_tokens", 1400)
            .put("system", systemPrompt)
            .put(
                "messages",
                JsonValue.JArray().add(
                    JsonValue.JObject()
                        .put("role", "user")
                        .put("content", "${request.taskType.name}\n${request.sceneContextSummary}\n${request.userPrompt}"),
                ),
            )
        return try {
            val conn = (URI.create(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = config.timeoutMillis
                readTimeout = config.timeoutMillis
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-api-key", config.apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
            }
            conn.outputStream.use { it.write(JsonCodec.stringify(payload, false).toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use(BufferedReader::readText) }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                return AiResponse(false, id, "", "HTTP $code from Anthropic: ${body.take(300)}")
            }
            val parsed = JsonCodec.parseObject(body)
            val contentObj = parsed.array("content")?.items?.firstOrNull() as? JsonValue.JObject
            AiResponse(true, id, contentObj?.string("text") ?: "")
        } catch (ex: Exception) {
            AiResponse(false, id, "", "Network error contacting Anthropic: ${ex.message}")
        }
    }
}

/**
 * Fully offline deterministic assistant so AI workflows remain useful with no internet connection.
 */
class OfflineRuleBasedProvider : AiProvider {
    override val id: String = "offline"
    override val displayName: String = "Built-in Offline SURA Assistant"
    override val requiresApiKey: Boolean = false

    override fun complete(config: AiProviderConfig, systemPrompt: String, request: AiRequest): AiResponse {
        val text = when (request.taskType) {
            AiTaskType.EXPLAIN_ERROR, AiTaskType.SUGGEST_FIX -> explainOfflineError(request.errorText + " " + request.userPrompt)
            AiTaskType.PHYSICS_ADVISOR -> advisePhysics(request.userPrompt)
            AiTaskType.ASSET_SUGGESTION -> suggestAssets(request.userPrompt)
            AiTaskType.ENGINE_HELP -> explainEngineFeature(request.userPrompt)
            else -> "Generated structured offline proposal for '${request.userPrompt}'."
        }
        return AiResponse(true, id, text)
    }

    private fun explainOfflineError(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.contains("sec_") || lower.contains("prohibited") ->
                "Sandbox Security Block: SURA Engine forbids Reflection, ProcessBuilder, Runtime.exec, and raw java.io/java.net calls inside gameplay scripts. Replace them with transform.*, rigidbody.*, input.*, audio.*, or scene.* APIs."
            lower.contains("instruction budget") || lower.contains("infinite loop") ->
                "Infinite Loop Guard: Your script exceeded 10,000 instructions in a single frame callback. Check 'while' loop termination conditions and ensure counters advance every iteration."
            lower.contains("unclosed") || lower.contains("unmatched") ->
                "Syntax Delimiter Error: Count your '{' / '}' and '(' / ')' pairs. Use the Format button in the Script Editor to visually locate mismatched blocks."
            lower.contains("missing asset") || lower.contains("not found") ->
                "Missing Asset Reference: One or more components point to a file removed or moved outside the project folder. Open Asset Browser > Validate Missing Assets and reassign or re-import via Storage Access Framework."
            lower.contains("package name") ->
                "Invalid Android Package Name: Android applicationId must have at least two dot-separated lowercase segments (e.g., com.studio.mygame) starting with letters."
            else ->
                "Check Console & Script Diagnostics: Verify your class declares 'public class <Name> extends SuraBehaviour', check missing semicolons, and confirm referenced assets exist inside the project."
        }
    }

    private fun advisePhysics(prompt: String): String {
        val lower = prompt.lowercase()
        return when {
            lower.contains("platformer") || lower.contains("jump") ->
                "Platformer Physics Preset: Scene gravity2D = (0, -18), Player Rigidbody2D = DYNAMIC, fixedRotation = true, linearDamping = 0.05, Collider2D = BOX(0.9, 1.4), friction = 0.2, restitution = 0.0. Ground = STATIC with friction = 0.6."
            lower.contains("top-down") || lower.contains("rpg") || lower.contains("space") ->
                "Top-Down Physics Preset: Scene gravity2D = (0, 0), Player Rigidbody2D = DYNAMIC, gravityScale = 0, linearDamping = 6.0, fixedRotation = true, Collider2D = CIRCLE(radius = 0.45)."
            lower.contains("bounce") || lower.contains("ball") ->
                "Bouncy Ball Physics Preset: Rigidbody2D = DYNAMIC, bullet = true (prevents tunneling), Collider2D = CIRCLE, restitution = 0.82, friction = 0.15."
            else ->
                "General Box2D Best Practice: Keep dynamic object sizes between 0.2 and 10.0 world units (meters). Use STATIC bodies for terrain, KINEMATIC for moving platforms, and DYNAMIC for players/crates."
        }
    }

    private fun suggestAssets(prompt: String): String {
        val lower = prompt.lowercase()
        return when {
            lower.contains("3d") ->
                "Recommended 3D Assets (libGDX G3D): Import triangulated .obj + .mtl files or fbx-conv converted .g3db/.g3dj models into Models/, diffuse PNG textures (power-of-two like 512x512 or 1024x1024) into Textures/, and OGG audio into Audio/."
            else ->
                "Recommended 2D Assets (libGDX): Pack related sprites into a .atlas + .png sprite sheet inside Textures/, use WAV for short SFX (<2s) and OGG for streaming BGM in Audio/, and TTF fonts in Assets/Fonts/ for FreeType rendering."
        }
    }

    private fun explainEngineFeature(prompt: String): String {
        val lower = prompt.lowercase()
        return when {
            lower.contains("apk") || lower.contains("build") || lower.contains("export") ->
                "Android Export in SURA STUDIO: Open Build > Export Android Project. SURA generates a complete Gradle + libGDX Android project bundle. You can compile a signed APK/AAB either via a configured Remote Build Service / GitHub Actions workflow, or by exporting the ZIP bundle for Android Studio / Companion Builder."
            lower.contains("3d") ->
                "3D Workflow: Switch the viewport toolbar toggle to 3D. Use Scene > Create > 3D Cube/Sphere/Plane or drop an .obj/.g3dj/.g3db model from Asset Browser. Orbit with one-finger drag on empty space, pan with two fingers, pinch to zoom."
            lower.contains("anim") ->
                "Animation Editor: Open the Timeline tab in the bottom panel, select a GameObject, move the playhead, tap +Key to record Position, Rotation, Scale, or Sprite Frame tracks, preview with Play, and save as .suraanim.json."
            else ->
                "SURA STUDIO Quick Guide: Left panel manages Scene Hierarchy & Assets; Center viewport runs live libGDX 2D/3D rendering; Right panel inspects & adds components; Bottom panel hosts Console, Files, Timeline, Debug Stats, and Build Logs."
        }
    }
}
