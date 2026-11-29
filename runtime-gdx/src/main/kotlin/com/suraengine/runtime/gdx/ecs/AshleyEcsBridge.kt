package com.suraengine.runtime.gdx.ecs

import com.badlogic.ashley.core.Component
import com.badlogic.ashley.core.ComponentMapper
import com.badlogic.ashley.core.Engine
import com.badlogic.ashley.core.Entity
import com.badlogic.ashley.core.EntitySystem
import com.badlogic.ashley.core.Family
import com.suraengine.core.animation.AnimationClip
import com.suraengine.core.animation.AnimationSerializer
import com.suraengine.core.audio.AudioEngine
import com.suraengine.core.components.AnimatorComponent
import com.suraengine.core.components.AudioSourceComponent
import com.suraengine.core.components.ScriptComponent
import com.suraengine.core.input.InputSnapshot
import com.suraengine.core.physics.Collision3DSystem
import com.suraengine.core.physics.PhysicsWorld2D
import com.suraengine.core.physics.PhysicsWorld3D
import com.suraengine.core.project.SuraProject
import com.suraengine.core.scene.GameObject
import com.suraengine.core.scene.Scene
import com.suraengine.core.scripting.ScriptContext
import com.suraengine.core.scripting.SuraScriptInterpreter
import com.suraengine.editor.console.ConsoleLogger
import com.suraengine.editor.console.LogCategory
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class SuraGameObjectEcsComponent(
    val gameObject: GameObject,
) : Component

class RuntimeScriptEcsComponent(
    val instances: MutableList<SuraScriptInterpreter.ScriptInstance> = mutableListOf(),
) : Component

class RuntimeAnimatorEcsComponent(
    val clip: AnimationClip,
    val animator: AnimatorComponent,
) : Component

/**
 * Bridges SURA's Scene graph into a live libGDX Ashley ECS Engine during PLAY mode.
 * Runs sandboxed Java scripts, keyframe animations, awake audio, and 3D bounds collisions.
 */
class AshleyEcsBridge(
    private val console: ConsoleLogger,
) {
    private val engine = Engine()
    private val interpreter = SuraScriptInterpreter()

    private var activeScene: Scene? = null
    private var physics2D: PhysicsWorld2D? = null
    private var physics3D: PhysicsWorld3D? = null
    private var audioEngine: AudioEngine? = null
    private var inputSnapshot: InputSnapshot = InputSnapshot()
    private var onSceneTransitionRequest: (String) -> Unit = {}
    private var onSetCamera3DRequest: ((Float, Float, Float, Float, Float, Float) -> Unit)? = null
    private var onHudTextRequest: ((String) -> Unit)? = null

    private val nodeMapper = ComponentMapper.getFor(SuraGameObjectEcsComponent::class.java)
    private val scriptMapper = ComponentMapper.getFor(RuntimeScriptEcsComponent::class.java)
    private val animMapper = ComponentMapper.getFor(RuntimeAnimatorEcsComponent::class.java)

    init {
        engine.addSystem(object : EntitySystem(10) {
            override fun update(deltaTime: Float) {
                val scene = activeScene ?: return
                val animEntities = engine.getEntitiesFor(
                    Family.all(SuraGameObjectEcsComponent::class.java, RuntimeAnimatorEcsComponent::class.java).get(),
                )
                for (entity in animEntities) {
                    val go = nodeMapper.get(entity).gameObject
                    if (!scene.isActiveInHierarchy(go.id)) continue
                    val animHolder = animMapper.get(entity)
                    val comp = animHolder.animator
                    if (!comp.enabled || !comp.isPlaying) continue
                    comp.currentTime += deltaTime * comp.speed
                    if (comp.currentTime > animHolder.clip.durationSeconds) {
                        if (comp.loop) {
                            comp.currentTime %= animHolder.clip.durationSeconds.coerceAtLeast(0.05f)
                        } else {
                            comp.currentTime = animHolder.clip.durationSeconds
                            comp.isPlaying = false
                        }
                    }
                    animHolder.clip.applyTo(go, comp.currentTime)
                }
            }
        })

        engine.addSystem(object : EntitySystem(20) {
            override fun update(deltaTime: Float) {
                val scene = activeScene ?: return
                val scriptEntities = engine.getEntitiesFor(
                    Family.all(SuraGameObjectEcsComponent::class.java, RuntimeScriptEcsComponent::class.java).get(),
                )
                for (entity in scriptEntities) {
                    val go = nodeMapper.get(entity).gameObject
                    if (!scene.isActiveInHierarchy(go.id)) continue
                    val scriptHolder = scriptMapper.get(entity)
                    val ctx = ScriptContext(
                        scene = scene,
                        gameObject = go,
                        physics2D = physics2D,
                        audio = audioEngine,
                        input = inputSnapshot,
                        onLog = { msg -> console.info(LogCategory.SCRIPT, "[${go.name}] $msg") },
                        onLoadScene = { path -> onSceneTransitionRequest(path) },
                        physics3D = physics3D,
                        onSetCamera3D = { x, y, z, tx, ty, tz -> onSetCamera3DRequest?.invoke(x, y, z, tx, ty, tz) },
                        onHudText = { text -> onHudTextRequest?.invoke(text) },
                    )
                    for (instance in scriptHolder.instances) {
                        if (!instance.started) {
                            instance.started = true
                            val res = interpreter.invoke(instance, "onStart", ctx)
                            if (!res.success) {
                                console.error(LogCategory.SCRIPT, "${instance.compiled.className}.onStart: ${res.errorMessage}")
                            }
                        }
                        val res = interpreter.invoke(instance, "onUpdate", ctx, listOf(deltaTime.toDouble()))
                        if (!res.success) {
                            console.error(LogCategory.SCRIPT, "${instance.compiled.className}.onUpdate: ${res.errorMessage}")
                        }
                    }
                }

                // Dispatch 2D physics contacts and 3D bounds collisions to onCollision(String other)
                val contacts2D = physics2D?.getContacts().orEmpty()
                for (c in contacts2D) {
                    notifyCollision(scene, c.objectAId, c.objectBId)
                    notifyCollision(scene, c.objectBId, c.objectAId)
                }
                val contacts3D = Collision3DSystem.detectCollisions(scene)
                for (c in contacts3D) {
                    notifyCollision(scene, c.objectAId, c.objectBId)
                    notifyCollision(scene, c.objectBId, c.objectAId)
                }
            }
        })
    }

    private fun notifyCollision(scene: Scene, selfId: String, otherId: String) {
        val otherName = scene.getObject(otherId)?.name ?: return
        val scriptEntities = engine.getEntitiesFor(
            Family.all(SuraGameObjectEcsComponent::class.java, RuntimeScriptEcsComponent::class.java).get(),
        )
        for (entity in scriptEntities) {
            val go = nodeMapper.get(entity).gameObject
            if (go.id != selfId) continue
            val ctx = ScriptContext(
                scene = scene,
                gameObject = go,
                physics2D = physics2D,
                audio = audioEngine,
                input = inputSnapshot,
                onLog = { msg -> console.info(LogCategory.SCRIPT, "[${go.name}] $msg") },
                onLoadScene = { path -> onSceneTransitionRequest(path) },
                physics3D = physics3D,
                onSetCamera3D = { x, y, z, tx, ty, tz -> onSetCamera3DRequest?.invoke(x, y, z, tx, ty, tz) },
                onHudText = { text -> onHudTextRequest?.invoke(text) },
            )
            for (inst in scriptMapper.get(entity).instances) {
                interpreter.invoke(inst, "onCollision", ctx, listOf(otherName))
            }
        }
    }

    fun startSession(
        project: SuraProject?,
        scene: Scene,
        physics: PhysicsWorld2D?,
        audio: AudioEngine?,
        input: InputSnapshot,
        onRequestSceneLoad: (String) -> Unit,
        physics3d: PhysicsWorld3D? = null,
        onSetCamera3D: ((Float, Float, Float, Float, Float, Float) -> Unit)? = null,
        onHudText: ((String) -> Unit)? = null,
    ) {
        clear()
        activeScene = scene
        physics2D = physics
        physics3D = physics3d
        audioEngine = audio
        inputSnapshot = input
        onSceneTransitionRequest = onRequestSceneLoad
        onSetCamera3DRequest = onSetCamera3D
        onHudTextRequest = onHudText

        for (go in scene.allInHierarchyOrder()) {
            val entity = Entity()
            entity.add(SuraGameObjectEcsComponent(go))

            // Compile & attach active scripts
            val scripts = go.getComponentsOfType<ScriptComponent>().filter { it.enabled && it.scriptAssetPath.isNotBlank() }
            if (scripts.isNotEmpty() && project != null) {
                val holder = RuntimeScriptEcsComponent()
                for (sc in scripts) {
                    val file = runCatching { project.resolve(sc.scriptAssetPath) }.getOrNull()
                    if (file == null || !Files.exists(file)) {
                        console.warn(LogCategory.SCRIPT, "Missing script '${sc.scriptAssetPath}' on '${go.name}'.")
                        continue
                    }
                    val code = String(Files.readAllBytes(file), StandardCharsets.UTF_8)
                    val (compiled, diags) = interpreter.compile(code)
                    if (compiled == null) {
                        diags.forEach { console.error(LogCategory.SCRIPT, "${sc.scriptAssetPath}:${it.line} ${it.message}") }
                    } else {
                        holder.instances.add(interpreter.instantiate(compiled, sc.properties))
                    }
                }
                if (holder.instances.isNotEmpty()) entity.add(holder)
            }

            // Load animation clip if AnimatorComponent attached
            val animator = go.getComponent<AnimatorComponent>()?.takeIf { it.enabled && it.animationClipPath.isNotBlank() }
            if (animator != null && project != null) {
                val clipFile = runCatching { project.resolve(animator.animationClipPath) }.getOrNull()
                if (clipFile != null && Files.exists(clipFile)) {
                    runCatching {
                        val clip = AnimationSerializer.fromJson(String(Files.readAllBytes(clipFile), StandardCharsets.UTF_8))
                        animator.currentTime = 0f
                        animator.isPlaying = animator.playOnAwake
                        entity.add(RuntimeAnimatorEcsComponent(clip, animator))
                    }.onFailure { ex ->
                        console.warn(LogCategory.ANIMATION, "Failed to load clip '${animator.animationClipPath}': ${ex.message}")
                    }
                }
            }

            // Play on-awake audio sources
            if (scene.isActiveInHierarchy(go.id)) {
                for (src in go.getComponentsOfType<AudioSourceComponent>()) {
                    if (src.enabled && src.playOnAwake && src.audioAssetPath.isNotBlank()) {
                        val sourcePos = scene.getWorldTransform(go.id).position
                        if (src.isMusic) {
                            audio?.playMusic(src.audioAssetPath, src.volume, src.loop)
                        } else if (src.spatial3D) {
                            audio?.playSpatialForObject(
                                objectId = go.id,
                                assetPath = src.audioAssetPath,
                                sourcePos = sourcePos,
                                volume = src.volume,
                                pitch = src.pitch,
                                minDistance = src.minDistance,
                                maxDistance = src.maxDistance,
                                rolloff = src.rolloffFactor,
                                bus = src.bus,
                                loop = src.loop,
                            )
                        } else {
                            audio?.playSound(src.audioAssetPath, src.volume, src.pitch, src.loop)
                        }
                    }
                }
            }

            engine.addEntity(entity)
        }
    }

    fun update(deltaTime: Float) {
        engine.update(deltaTime)
    }

    fun getEntityCount(): Int = engine.entities.size()

    fun clear() {
        engine.removeAllEntities()
        activeScene = null
        physics3D = null
        onSetCamera3DRequest = null
        onHudTextRequest = null
    }

}
