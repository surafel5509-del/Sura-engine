package com.suraengine.ai.assistant

import com.suraengine.ai.generation.AiProposal
import com.suraengine.ai.generation.ProposedFileWrite
import com.suraengine.ai.generation.ProposedScenePhysicsUpdate
import com.suraengine.ai.providers.*
import com.suraengine.core.components.*
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.math.ColorRgba
import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import com.suraengine.core.scripting.ScriptSecurityValidator
import com.suraengine.core.scripting.ScriptTemplates

class AiAssistantService(
    providers: List<AiProvider> = listOf(
        OfflineRuleBasedProvider(),
        OpenAiCompatibleProvider(),
        AnthropicProvider(),
    ),
) {
    private val providerMap = LinkedHashMap<String, AiProvider>().apply {
        providers.forEach { put(it.id, it) }
    }

    fun registerProvider(provider: AiProvider) {
        providerMap[provider.id] = provider
    }

    fun listProviders(): List<AiProvider> = providerMap.values.toList()

    fun generateProposal(
        config: AiProviderConfig,
        taskType: AiTaskType,
        userPrompt: String,
        scene: Scene? = null,
        errorText: String = "",
    ): AiProposal {
        val provider = providerMap[config.providerId] ?: providerMap["offline"]!!
        val sceneSummary = scene?.let { summarizeScene(it) }.orEmpty()
        val request = AiRequest(taskType, userPrompt, sceneSummary, errorText)

        // If using an online provider, query it and parse code blocks into reviewable changes.
        if (provider.id != "offline") {
            val response = provider.complete(config, SYSTEM_PROMPT, request)
            if (!response.success) {
                return AiProposal(
                    title = "AI Provider Error",
                    explanation = response.errorMessage ?: "Unknown AI provider error.",
                    providerId = provider.id,
                )
            }
            return parseProviderResponseToProposal(taskType, userPrompt, provider.id, response.text, scene)
        }

        // Offline deterministic builder produces real reviewable scripts/objects/scenes immediately.
        return buildOfflineProposal(taskType, userPrompt, provider, config, request, scene)
    }

    private fun buildOfflineProposal(
        taskType: AiTaskType,
        userPrompt: String,
        provider: AiProvider,
        config: AiProviderConfig,
        request: AiRequest,
        scene: Scene?,
    ): AiProposal {
        val lower = userPrompt.lowercase()
        val is3D = scene?.dimensionMode == DimensionMode.MODE_3D || lower.contains("3d")
        return when (taskType) {
            AiTaskType.GENERATE_SCRIPT -> {
                val className = extractClassName(userPrompt)
                val code = when {
                    lower.contains("patrol") || lower.contains("enemy") -> """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float speed = 2.5f;
    public float patrolRange = 3.0f;
    public float originX = 0.0f;
    public float dir = 1.0f;

    @Override
    public void onStart() {
        originX = transform.getX();
    }

    @Override
    public void onUpdate(float dt) {
        transform.translate(dir * speed * dt, 0.0f, 0.0f);
        if (transform.getX() > originX + patrolRange) {
            dir = -1.0f;
        }
        if (transform.getX() < originX - patrolRange) {
            dir = 1.0f;
        }
    }
}
""".trimIndent()
                    lower.contains("platformer") || lower.contains("jump") -> ScriptTemplates.platformerController(className)
                    lower.contains("top") || lower.contains("rpg") -> ScriptTemplates.topDownController(className)
                    lower.contains("rotat") || lower.contains("spin") || is3D -> ScriptTemplates.autoRotator3D(className)
                    else -> ScriptTemplates.emptyBehaviour(className)
                }
                val relPath = "Scripts/$className.java"
                val diagnostics = ScriptSecurityValidator.validate(code)
                AiProposal(
                    title = "Generate Java Script: $className",
                    explanation = "Created a sandbox-verified SuraBehaviour Java script for '$userPrompt'. Review code before applying.",
                    providerId = provider.id,
                    fileWrites = listOf(ProposedFileWrite(relPath, code, "Java gameplay script", diagnostics)),
                )
            }

            AiTaskType.GENERATE_GAME_OBJECT -> {
                val objs = mutableListOf<GameObject>()
                val writes = mutableListOf<ProposedFileWrite>()
                when {
                    lower.contains("enemy") || lower.contains("patrol") -> {
                        val scriptPath = "Scripts/EnemyPatrol.java"
                        val code = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class EnemyPatrol extends SuraBehaviour {
    public float speed = 2.2f;
    public float range = 2.5f;
    public float startX = 0.0f;
    public float direction = 1.0f;

    @Override
    public void onStart() {
        startX = transform.getX();
    }

    @Override
    public void onUpdate(float dt) {
        transform.translate(direction * speed * dt, 0.0f, 0.0f);
        if (transform.getX() > startX + range) { direction = -1.0f; }
        if (transform.getX() < startX - range) { direction = 1.0f; }
    }
}
""".trimIndent()
                        writes.add(ProposedFileWrite(scriptPath, code, "Patrol AI script", ScriptSecurityValidator.validate(code)))
                        objs.add(
                            GameObject(
                                name = "PatrolEnemy",
                                components = mutableListOf(
                                    TransformComponent(position = Vec3(2f, 0f, 0f)),
                                    if (is3D) MeshRendererComponent(PrimitiveMeshType.BOX, diffuseColor = ColorRgba.MUTED_AMBER)
                                    else SpriteRendererComponent(color = ColorRgba.MUTED_AMBER, width = 1f, height = 1f),
                                    if (is3D) Collider3DComponent() else Collider2DComponent(size = Vec2(1f, 1f)),
                                    ScriptComponent(scriptAssetPath = scriptPath, className = "EnemyPatrol"),
                                ),
                            ),
                        )
                    }
                    lower.contains("coin") || lower.contains("pickup") || lower.contains("collect") -> {
                        objs.add(
                            GameObject(
                                name = "Collectible",
                                tag = "Collectible",
                                components = mutableListOf(
                                    TransformComponent(position = Vec3(1.5f, 1.5f, 0f), scale = Vec3(0.6f, 0.6f, 0.6f)),
                                    if (is3D) MeshRendererComponent(PrimitiveMeshType.SPHERE, diffuseColor = ColorRgba.MUTED_AMBER)
                                    else SpriteRendererComponent(color = ColorRgba.MUTED_AMBER, width = 0.6f, height = 0.6f),
                                    if (is3D) Collider3DComponent(shape = ColliderShape3D.SPHERE, isTrigger = true)
                                    else Collider2DComponent(shape = ColliderShape2D.CIRCLE, radius = 0.3f, isSensor = true),
                                    ParticleEmitterComponent(maxParticles = 24, emissionRate = 8f),
                                ),
                            ),
                        )
                    }
                    else -> {
                        objs.add(
                            GameObject(
                                name = extractClassName(userPrompt, fallback = "GeneratedObject"),
                                components = mutableListOf(
                                    TransformComponent(position = Vec3(0f, 1f, 0f)),
                                    if (is3D) MeshRendererComponent(PrimitiveMeshType.BOX, diffuseColor = ColorRgba.MUTED_BLUE)
                                    else SpriteRendererComponent(color = ColorRgba.MUTED_BLUE, width = 1f, height = 1f),
                                    if (is3D) Collider3DComponent() else Rigidbody2DComponent(bodyType = PhysicsBodyType.DYNAMIC),
                                ),
                            ),
                        )
                    }
                }
                AiProposal(
                    title = "Generate GameObject (${objs.first().name})",
                    explanation = "Constructed GameObject with components tailored to '$userPrompt'.",
                    providerId = provider.id,
                    fileWrites = writes,
                    objectsToAdd = objs,
                )
            }

            AiTaskType.GENERATE_SCENE_LAYOUT -> {
                val objs = if (is3D) {
                    listOf(
                        GameObject(
                            name = "ArenaFloor",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(0f, -0.5f, 0f), scale = Vec3(18f, 0.3f, 18f)),
                                MeshRendererComponent(PrimitiveMeshType.BOX, diffuseColor = ColorRgba.fromHex("#373D47")),
                                Collider3DComponent(),
                            ),
                        ),
                        GameObject(
                            name = "Pillar_North",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(0f, 1.5f, -5f), scale = Vec3(1.2f, 3f, 1.2f)),
                                MeshRendererComponent(PrimitiveMeshType.CYLINDER, diffuseColor = ColorRgba.fromHex("#5A687A")),
                                Collider3DComponent(),
                            ),
                        ),
                        GameObject(
                            name = "KeyLight",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(4f, 8f, 4f)),
                                LightComponent(lightType = LightType.DIRECTIONAL, intensity = 1.1f),
                            ),
                        ),
                    )
                } else {
                    listOf(
                        GameObject(
                            name = "Platform_Start",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(-4f, -2f, 0f)),
                                SpriteRendererComponent(color = ColorRgba.fromHex("#434C59"), width = 5f, height = 0.8f),
                                Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                                Collider2DComponent(size = Vec2(5f, 0.8f)),
                            ),
                        ),
                        GameObject(
                            name = "Platform_Mid",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(1.5f, -0.5f, 0f)),
                                SpriteRendererComponent(color = ColorRgba.fromHex("#4D596B"), width = 3.5f, height = 0.6f),
                                Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                                Collider2DComponent(size = Vec2(3.5f, 0.6f)),
                            ),
                        ),
                        GameObject(
                            name = "Platform_Goal",
                            components = mutableListOf(
                                TransformComponent(position = Vec3(6.5f, 1.2f, 0f)),
                                SpriteRendererComponent(color = ColorRgba.SUBTLE_GREEN, width = 3.5f, height = 0.6f),
                                Rigidbody2DComponent(bodyType = PhysicsBodyType.STATIC),
                                Collider2DComponent(size = Vec2(3.5f, 0.6f)),
                            ),
                        ),
                    )
                }
                AiProposal(
                    title = if (is3D) "Generate 3D Arena Layout" else "Generate 2D Platformer Course",
                    explanation = "Generated ${objs.size} structured level objects ready to insert into the active scene.",
                    providerId = provider.id,
                    objectsToAdd = objs,
                )
            }

            AiTaskType.PHYSICS_ADVISOR -> {
                val advice = provider.complete(config, SYSTEM_PROMPT, request).text
                val gravity = if (lower.contains("top") || lower.contains("space") || lower.contains("zero")) {
                    Vec2(0f, 0f)
                } else {
                    Vec2(0f, -18f)
                }
                AiProposal(
                    title = "Physics Configuration Advice",
                    explanation = advice,
                    providerId = provider.id,
                    physicsUpdate = ProposedScenePhysicsUpdate(gravity, "Recommended 2D gravity for '$userPrompt'"),
                )
            }

            else -> {
                val resp = provider.complete(config, SYSTEM_PROMPT, request)
                AiProposal(
                    title = taskType.name.replace('_', ' '),
                    explanation = resp.text,
                    providerId = provider.id,
                )
            }
        }
    }

    private fun parseProviderResponseToProposal(
        taskType: AiTaskType,
        userPrompt: String,
        providerId: String,
        rawText: String,
        scene: Scene?,
    ): AiProposal {
        val codeBlockRegex = Regex("""```(?:java)?\s*\n([\s\S]*?)```""")
        val writes = mutableListOf<ProposedFileWrite>()
        codeBlockRegex.findAll(rawText).forEachIndexed { idx, match ->
            val code = match.groupValues[1].trim()
            if (code.isNotEmpty() && code.contains("class ")) {
                val cls = Regex("""\bclass\s+([A-Za-z_]\w*)""").find(code)?.groupValues?.get(1)
                    ?: "AiGeneratedScript${idx + 1}"
                val diagnostics = ScriptSecurityValidator.validate(code)
                writes.add(ProposedFileWrite("Scripts/$cls.java", code, "AI-generated Java script", diagnostics))
            }
        }
        return AiProposal(
            title = "AI Proposal: ${taskType.name.replace('_', ' ')}",
            explanation = rawText.trim(),
            providerId = providerId,
            fileWrites = writes,
        )
    }

    private fun extractClassName(prompt: String, fallback: String = "CustomBehaviour"): String {
        val explicit = Regex("""\b([A-Z][A-Za-z0-9]{2,32})\b""").find(prompt)?.groupValues?.get(1)
        if (explicit != null) return explicit
        val words = prompt.split(Regex("[^A-Za-z0-9]+"))
            .filter { it.length >= 2 }
            .take(2)
            .joinToString("") { it.replaceFirstChar { c -> c.uppercaseChar() } }
        return if (words.isNotBlank() && words.first().isLetter()) "${words}Behaviour" else fallback
    }

    private fun summarizeScene(scene: Scene): String = buildString {
        appendLine("Scene '${scene.name}' (${scene.dimensionMode}), gravity2D=(${scene.gravity2D.x}, ${scene.gravity2D.y})")
        appendLine("Objects (${scene.objects.size}):")
        scene.allInHierarchyOrder().take(25).forEach { go ->
            val comps = go.components.joinToString(",") { it.typeId }
            appendLine("- ${go.name} [${comps}]")
        }
    }

    companion object {
        private const val SYSTEM_PROMPT = """
You are the SURA STUDIO AI Assistant for Android libGDX game development.
When generating gameplay scripts, output clean Java classes extending SuraBehaviour in ```java``` code blocks.
Only use safe SURA APIs: transform, rigidbody, input, audio, scene, Math, and log().
Never use Runtime.exec, ProcessBuilder, Reflection, ClassLoader, or java.io/java.net.
Keep explanations concise and practical for mobile game developers.
"""
    }
}
