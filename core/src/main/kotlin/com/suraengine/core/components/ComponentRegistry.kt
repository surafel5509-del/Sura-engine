package com.suraengine.core.components

enum class ComponentCategory {
    CORE,
    RENDERING_2D,
    RENDERING_3D,
    CAMERA_AND_LIGHT,
    PHYSICS,
    AUDIO,
    ANIMATION,
    EFFECTS,
    SCRIPTING,
}

data class ComponentDescriptor(
    val typeId: String,
    val displayName: String,
    val category: ComponentCategory,
    val allowMultiple: Boolean = false,
    val removable: Boolean = true,
    val description: String,
    val factory: () -> SuraComponent,
)

class ComponentRegistry {
    private val descriptors = LinkedHashMap<String, ComponentDescriptor>()

    init {
        registerBuiltIns()
    }

    fun register(descriptor: ComponentDescriptor) {
        descriptors[descriptor.typeId] = descriptor
    }

    fun get(typeId: String): ComponentDescriptor? = descriptors[typeId]

    fun listAll(): List<ComponentDescriptor> = descriptors.values.toList()

    fun listAddable(): List<ComponentDescriptor> = descriptors.values.filter { it.removable }

    fun listByCategory(category: ComponentCategory): List<ComponentDescriptor> =
        descriptors.values.filter { it.category == category }

    fun create(typeId: String): SuraComponent {
        val descriptor = descriptors[typeId]
            ?: throw IllegalArgumentException("Unknown SuraComponent typeId: '$typeId'")
        return descriptor.factory()
    }

    private fun registerBuiltIns() {
        register(
            ComponentDescriptor(
                typeId = TransformComponent.TYPE_ID,
                displayName = "Transform",
                category = ComponentCategory.CORE,
                allowMultiple = false,
                removable = false,
                description = "Position, Euler rotation, and scale in local/world space.",
                factory = { TransformComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = SpriteRendererComponent.TYPE_ID,
                displayName = "Sprite Renderer",
                category = ComponentCategory.RENDERING_2D,
                description = "Renders a 2D sprite, sprite-sheet frame, or texture atlas region.",
                factory = { SpriteRendererComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = TileMapComponent.TYPE_ID,
                displayName = "Tile Map",
                category = ComponentCategory.RENDERING_2D,
                description = "Grid-based 2D tile level with multi-layer brush editing.",
                factory = { TileMapComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = ParallaxComponent.TYPE_ID,
                displayName = "Parallax Background",
                category = ComponentCategory.RENDERING_2D,
                description = "Camera-tracked scrolling 2D background layer.",
                factory = { ParallaxComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = MeshRendererComponent.TYPE_ID,
                displayName = "Mesh Renderer (3D)",
                category = ComponentCategory.RENDERING_3D,
                description = "Renders 3D primitives or imported OBJ/G3DJ/G3DB models with libGDX G3D materials.",
                factory = { MeshRendererComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = CameraComponent.TYPE_ID,
                displayName = "Camera",
                category = ComponentCategory.CAMERA_AND_LIGHT,
                description = "Orthographic 2D or Perspective 3D gameplay camera.",
                factory = { CameraComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = LightComponent.TYPE_ID,
                displayName = "Light",
                category = ComponentCategory.CAMERA_AND_LIGHT,
                description = "Directional, Point, Spot (3D G3D), or 2D Radial light source.",
                factory = { LightComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = Rigidbody2DComponent.TYPE_ID,
                displayName = "Rigidbody 2D",
                category = ComponentCategory.PHYSICS,
                description = "Box2D rigid body simulation (Dynamic, Kinematic, Static).",
                factory = { Rigidbody2DComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = Collider2DComponent.TYPE_ID,
                displayName = "Collider 2D",
                category = ComponentCategory.PHYSICS,
                allowMultiple = true,
                description = "Box2D collision fixture (Box, Circle, or Convex Polygon).",
                factory = { Collider2DComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = Rigidbody3DComponent.TYPE_ID,
                displayName = "Rigidbody 3D",
                category = ComponentCategory.PHYSICS,
                description = "Full 3D rigid body physics simulation (gravity, drag, impulses, collisions).",
                factory = { Rigidbody3DComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = Collider3DComponent.TYPE_ID,
                displayName = "Collider 3D",
                category = ComponentCategory.PHYSICS,
                description = "3D Box, Sphere, Capsule, or MeshBounds physics collider & trigger volume.",
                factory = { Collider3DComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = AudioSourceComponent.TYPE_ID,
                displayName = "Audio Source (2D/3D)",
                category = ComponentCategory.AUDIO,
                allowMultiple = true,
                description = "Plays 2D or 3D spatialized sound effects & music with distance rolloff and stereo pan.",
                factory = { AudioSourceComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = AudioListenerComponent.TYPE_ID,
                displayName = "Audio Listener 3D",
                category = ComponentCategory.AUDIO,
                description = "3D spatial audio listener and master/SFX/music/vehicle bus mixer.",
                factory = { AudioListenerComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = AnimatorComponent.TYPE_ID,
                displayName = "Animator",
                category = ComponentCategory.ANIMATION,
                description = "Evaluates SURA keyframe and sprite animation clips.",
                factory = { AnimatorComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = SkeletalAnimatorComponent.TYPE_ID,
                displayName = "Skeletal Animator 3D",
                category = ComponentCategory.ANIMATION,
                description = "Plays imported 3D skeletal clips with cross-fades, state machines and root motion.",
                factory = { SkeletalAnimatorComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = ParticleEmitterComponent.TYPE_ID,
                displayName = "Particle Emitter",
                category = ComponentCategory.EFFECTS,
                description = "2D particle burst/continuous effect emitter.",
                factory = { ParticleEmitterComponent() },
            ),
        )
        register(
            ComponentDescriptor(
                typeId = ScriptComponent.TYPE_ID,
                displayName = "Script Component",
                category = ComponentCategory.SCRIPTING,
                allowMultiple = true,
                description = "Attaches a sandboxed SURA Java gameplay script to this object.",
                factory = { ScriptComponent() },
            ),
        )
    }

    companion object {
        val DEFAULT: ComponentRegistry = ComponentRegistry()
    }
}
