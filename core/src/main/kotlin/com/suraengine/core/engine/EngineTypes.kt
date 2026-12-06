package com.suraengine.core.engine

import java.util.concurrent.CopyOnWriteArrayList

enum class EngineMode {
    EDIT,
    PLAY,
    PAUSED,
}

enum class DimensionMode {
    MODE_2D,
    MODE_3D,
}

data class DebugStats(
    val fps: Int = 0,
    val frameTimeMs: Float = 0f,
    val entityCount: Int = 0,
    val activeComponentCount: Int = 0,
    val drawCalls: Int = 0,
    val physicsBodies2D: Int = 0,
    val physicsBodies3D: Int = 0,
    val activeLights: Int = 0,
    /** Objects skipped by frustum / draw-distance culling on the last frame. */
    val culledObjects: Int = 0,
    /** Triangles submitted to the GPU on the last frame. */
    val triangleCount: Int = 0,
    val usedMemoryMb: Float = 0f,
    val loadedTextures: Int = 0,
    val textureMemoryKb: Int = 0,
)

class EngineClock(
    val fixedStepSeconds: Float = 1f / 60f,
    val maxDeltaSeconds: Float = 0.05f,
) {
    private var accumulator: Float = 0f
    private var fpsTimer: Float = 0f
    private var fpsFrames: Int = 0

    var currentFps: Int = 0
        private set
    var smoothedFrameTimeMs: Float = 16.67f
        private set
    var totalElapsedSeconds: Double = 0.0
        private set

    fun tick(rawDeltaSeconds: Float, onFixedStep: (Float) -> Unit): Float {
        val dt = rawDeltaSeconds.coerceIn(0f, maxDeltaSeconds)
        totalElapsedSeconds += dt
        smoothedFrameTimeMs = smoothedFrameTimeMs * 0.9f + (rawDeltaSeconds * 1000f) * 0.1f

        fpsTimer += rawDeltaSeconds
        fpsFrames++
        if (fpsTimer >= 0.5f) {
            currentFps = (fpsFrames / fpsTimer).toInt()
            fpsTimer = 0f
            fpsFrames = 0
        }

        accumulator += dt
        var substeps = 0
        while (accumulator >= fixedStepSeconds && substeps < 5) {
            onFixedStep(fixedStepSeconds)
            accumulator -= fixedStepSeconds
            substeps++
        }
        return dt
    }

    fun reset() {
        accumulator = 0f
        fpsTimer = 0f
        fpsFrames = 0
        totalElapsedSeconds = 0.0
    }
}

sealed interface EngineEvent {
    data class ModeChanged(val previous: EngineMode, val current: EngineMode) : EngineEvent
    data class SceneLoaded(val sceneId: String, val sceneName: String) : EngineEvent
    data class SceneModified(val reason: String) : EngineEvent
    data class SelectionChanged(val selectedIds: Set<String>) : EngineEvent
    data class ProjectOpened(val projectName: String, val rootPath: String) : EngineEvent
    data class AssetImported(val relativePath: String) : EngineEvent
    data class LogEmitted(val level: String, val category: String, val message: String) : EngineEvent
    data class RuntimeError(val source: String, val message: String) : EngineEvent
}

class EngineEventBus {
    private val listeners = CopyOnWriteArrayList<(EngineEvent) -> Unit>()

    fun subscribe(listener: (EngineEvent) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun publish(event: EngineEvent) {
        for (listener in listeners) {
            listener(event)
        }
    }
}

/**
 * Lightweight dependency injection container keeping engine, runtime, and Android platform decoupled.
 */
class SuraServiceContainer {
    private val services = LinkedHashMap<Class<*>, Any>()

    fun <T : Any> register(type: Class<T>, instance: T) {
        services[type] = instance
    }

    inline fun <reified T : Any> register(instance: T) {
        register(T::class.java, instance)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> resolve(type: Class<T>): T {
        return services[type] as? T
            ?: throw IllegalStateException("Service not registered in SuraServiceContainer: ${type.name}")
    }

    inline fun <reified T : Any> resolve(): T = resolve(T::class.java)

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> resolveOrNull(type: Class<T>): T? = services[type] as? T

    inline fun <reified T : Any> resolveOrNull(): T? = resolveOrNull(T::class.java)
}
