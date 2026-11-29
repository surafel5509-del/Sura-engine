package com.suraengine.core.scripting

object ScriptTemplates {
    fun emptyBehaviour(className: String): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float speed = 4.0f;

    @Override
    public void onStart() {
        log("$className started on " + scene.getObjectName());
    }

    @Override
    public void onUpdate(float dt) {
        // Update game logic each frame
    }
}
""".trimIndent()

    fun platformerController(className: String = "PlatformerController"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float moveSpeed = 6.0f;
    public float jumpImpulse = 8.5f;
    public float jumpCooldown = 0.0f;

    @Override
    public void onStart() {
        log("PlatformerController ready.");
    }

    @Override
    public void onUpdate(float dt) {
        float axisX = input.getAxisX();
        float vy = rigidbody.getVelY();
        rigidbody.setVelocity(axisX * moveSpeed, vy);

        if (jumpCooldown > 0.0f) {
            jumpCooldown -= dt;
        }

        if (input.isJumpPressed() && jumpCooldown <= 0.0f) {
            rigidbody.applyImpulse(0.0f, jumpImpulse);
            jumpCooldown = 0.45f;
            audio.play();
        }
    }
}
""".trimIndent()

    fun topDownController(className: String = "TopDownController"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float moveSpeed = 5.5f;

    @Override
    public void onStart() {
        log("TopDownController ready.");
    }

    @Override
    public void onUpdate(float dt) {
        float dx = input.getAxisX() * moveSpeed * dt;
        float dy = input.getAxisY() * moveSpeed * dt;
        transform.translate(dx, dy, 0.0f);
    }
}
""".trimIndent()

    fun autoRotator3D(className: String = "AutoRotator3D"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float degreesPerSecond = 45.0f;

    @Override
    public void onStart() {
        log("AutoRotator3D attached.");
    }

    @Override
    public void onUpdate(float dt) {
        transform.rotate(0.0f, degreesPerSecond * dt, 0.0f);
    }
}
""".trimIndent()
}
