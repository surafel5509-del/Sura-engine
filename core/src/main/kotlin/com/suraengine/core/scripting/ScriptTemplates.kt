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

    fun zombieSurvivorController(className: String = "ZombieSurvivorController"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float moveSpeed = 5.6f;
    public float fireCooldown = 0.0f;
    public float muzzleTimer = 0.0f;
    public float health = 100.0f;
    public float ammo = 32.0f;
    public float kills = 0.0f;
    public float aimAngle = 0.0f;
    public float bulletX = 0.0f;
    public float bulletY = 0.0f;
    public float bulletVx = 0.0f;
    public float bulletVy = 0.0f;
    public float bulletLife = 0.0f;

    @Override
    public void onStart() {
        log("DeadZone2D Survivor online! Move with stick, tap ACT/JMP to shoot.");
        scene.setHudText("HP 100 | AMMO 32 | KILLS 0");
    }

    @Override
    public void onUpdate(float dt) {
        float ax = input.getAxisX();
        float ay = input.getAxisY();
        float nx = Math.clamp(transform.getX() + ax * moveSpeed * dt, -10.5f, 10.5f);
        float ny = Math.clamp(transform.getY() + ay * moveSpeed * dt, -6.2f, 6.2f);
        transform.setPosition(nx, ny, 0.0f);

        if (Math.abs(ax) > 0.12f || Math.abs(ay) > 0.12f) {
            aimAngle = Math.deg(Math.atan2(ay, ax));
            transform.setRotZ(aimAngle);
        }

        // Keep dynamic player flashlight synced with Survivor
        scene.setObjectPos("PlayerFlashlight", nx, ny, 0.0f);

        if (fireCooldown > 0.0f) {
            fireCooldown -= dt;
        }
        if (muzzleTimer > 0.0f) {
            muzzleTimer -= dt;
            if (muzzleTimer <= 0.0f) {
                scene.setObjectActive("MuzzleFlash", false);
            }
        }

        // Fire plasma-rifle bolt on Action or Jump
        if ((input.isActionPressed() || input.isJumpPressed()) && fireCooldown <= 0.0f && ammo > 0.0f) {
            fireCooldown = 0.19f;
            ammo -= 1.0f;
            float rad = Math.rad(aimAngle);
            float fx = Math.cos(rad);
            float fy = Math.sin(rad);
            bulletX = nx + fx * 0.85f;
            bulletY = ny + fy * 0.85f;
            bulletVx = fx * 19.0f;
            bulletVy = fy * 19.0f;
            bulletLife = 0.55f;
            scene.setObjectPos("TracerBullet", bulletX, bulletY, 0.0f);
            scene.setObjectActive("TracerBullet", true);
            scene.setObjectPos("MuzzleFlash", nx + fx * 0.72f, ny + fy * 0.72f, 0.0f);
            scene.setObjectActive("MuzzleFlash", true);
            muzzleTimer = 0.07f;
            audio.playSound("assets/audio/sfx_gunshot.wav", 0.85f, 1.0f);
        }

        // Advance active bullet tracer & hit-check zombies
        if (bulletLife > 0.0f) {
            bulletLife -= dt;
            bulletX += bulletVx * dt;
            bulletY += bulletVy * dt;
            scene.setObjectPos("TracerBullet", bulletX, bulletY, 0.0f);

            float dx1 = bulletX - scene.getObjectX("Zombie_Walker_1");
            float dy1 = bulletY - scene.getObjectY("Zombie_Walker_1");
            if (Math.sqrt(dx1 * dx1 + dy1 * dy1) < 1.05f) {
                kills += 1.0f;
                bulletLife = 0.0f;
                scene.setObjectPos("Zombie_Walker_1", 10.2f, 4.8f, 0.0f);
                audio.playSound("assets/audio/sfx_zombie_hit.wav", 0.9f, 1.0f);
            }
            float dx2 = bulletX - scene.getObjectX("Zombie_Runner_2");
            float dy2 = bulletY - scene.getObjectY("Zombie_Runner_2");
            if (Math.sqrt(dx2 * dx2 + dy2 * dy2) < 1.05f) {
                kills += 1.0f;
                bulletLife = 0.0f;
                scene.setObjectPos("Zombie_Runner_2", -10.2f, -4.8f, 0.0f);
                audio.playSound("assets/audio/sfx_zombie_hit.wav", 0.9f, 1.15f);
            }
            float dx3 = bulletX - scene.getObjectX("Zombie_Brute_3");
            float dy3 = bulletY - scene.getObjectY("Zombie_Brute_3");
            if (Math.sqrt(dx3 * dx3 + dy3 * dy3) < 1.25f) {
                kills += 1.0f;
                bulletLife = 0.0f;
                scene.setObjectPos("Zombie_Brute_3", 9.8f, -5.2f, 0.0f);
                audio.playSound("assets/audio/sfx_zombie_hit.wav", 0.95f, 0.8f);
            }
            if (bulletLife <= 0.0f) {
                scene.setObjectActive("TracerBullet", false);
            }
        }

        // Check Medkit & Ammo pickups
        if (scene.distanceTo("Medkit_Pickup") < 1.05f) {
            health = Math.min(100.0f, health + 35.0f);
            scene.setObjectPos("Medkit_Pickup", -nx * 0.7f, -ny * 0.7f, 0.0f);
            audio.playSound("assets/audio/sfx_pickup.wav", 0.85f, 1.1f);
        }
        if (scene.distanceTo("AmmoCrate_Pickup") < 1.05f) {
            ammo = Math.min(64.0f, ammo + 18.0f);
            scene.setObjectPos("AmmoCrate_Pickup", -nx * 0.65f, ny * -0.65f, 0.0f);
            audio.playSound("assets/audio/sfx_pickup.wav", 0.85f, 0.95f);
        }

        // Zombie bite check
        if (scene.distanceTo("Zombie_Walker_1") < 0.92f || scene.distanceTo("Zombie_Runner_2") < 0.92f || scene.distanceTo("Zombie_Brute_3") < 1.1f) {
            health -= 18.0f * dt;
            if (health <= 0.0f) {
                health = 100.0f;
                ammo = 32.0f;
                kills = 0.0f;
                transform.setPosition(0.0f, 0.0f, 0.0f);
                log("Overwhelmed! Respawning Survivor.");
            }
        }

        scene.setHudText("HP " + Math.floor(health) + " | AMMO " + Math.floor(ammo) + " | KILLS " + Math.floor(kills));
    }
}
""".trimIndent()

    fun zombieEnemyAI(className: String = "ZombieEnemyAI"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float chaseSpeed = 2.15f;
    public float groanTimer = 3.5f;

    @Override
    public void onStart() {
        log("Zombie AI active on " + scene.getObjectName());
    }

    @Override
    public void onUpdate(float dt) {
        float px = scene.getObjectX("Survivor");
        float py = scene.getObjectY("Survivor");
        float dx = px - transform.getX();
        float dy = py - transform.getY();
        float dist = Math.sqrt(dx * dx + dy * dy);
        if (dist > 0.35f) {
            float vx = (dx / dist) * chaseSpeed * dt;
            float vy = (dy / dist) * chaseSpeed * dt;
            transform.translate(vx, vy, 0.0f);
            transform.setRotZ(Math.deg(Math.atan2(dy, dx)));
        }
        groanTimer -= dt;
        if (groanTimer <= 0.0f) {
            groanTimer = 4.5f;
            if (dist < 7.0f) {
                audio.playSound("assets/audio/sfx_zombie_groan.wav", 0.45f, 0.92f);
            }
        }
    }
}
""".trimIndent()

    fun carRacingController3D(className: String = "CarRacingController3D"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float speed = 0.0f;
    public float maxSpeed = 38.0f;
    public float accel = 22.0f;
    public float brakeDecel = 30.0f;
    public float steerRate = 92.0f;
    public float yawDeg = 0.0f;
    public float boostTimer = 0.0f;
    public float lap = 1.0f;
    public float checkpoint = 0.0f;
    public float raceTime = 0.0f;

    @Override
    public void onStart() {
        yawDeg = transform.getRotY();
        audio.play();
        log("ApexDrift3D GT Engine started! Steer Left/Right, Up/Down Throttle, ACT = Nitro Boost.");
    }

    @Override
    public void onUpdate(float dt) {
        raceTime += dt;
        float throttle = input.getAxisY();
        float steer = input.getAxisX();

        // Nitro boost trigger or BoostPad pickup
        if (input.isActionPressed() && boostTimer <= 0.0f) {
            boostTimer = 1.35f;
            audio.playSound("assets/audio/sfx_boost_nitro.wav", 0.9f, 1.1f);
        }
        if (scene.distanceTo("BoostPad_1") < 3.6f || scene.distanceTo("BoostPad_2") < 3.6f) {
            if (boostTimer < 0.8f) {
                boostTimer = 1.4f;
                audio.playSound("assets/audio/sfx_boost_nitro.wav", 0.85f, 1.25f);
            }
        }

        float topSpd = maxSpeed;
        float curAccel = accel;
        if (boostTimer > 0.0f) {
            boostTimer -= dt;
            topSpd = maxSpeed * 1.45f;
            curAccel = accel * 2.1f;
            speed += 14.0f * dt;
        }

        // Throttle & braking physics
        if (throttle > 0.05f) {
            speed += throttle * curAccel * dt;
        } else if (throttle < -0.05f) {
            speed += throttle * brakeDecel * dt;
        } else {
            speed *= (1.0f - 1.35f * dt);
        }
        speed = Math.clamp(speed, -12.0f, topSpd);

        // Speed-sensitive arcade-sim steering
        float steerFactor = Math.clamp(Math.abs(speed) / 7.5f, 0.0f, 1.0f);
        float reverseSign = 1.0f;
        if (speed < -0.2f) {
            reverseSign = -1.0f;
        }
        yawDeg -= steer * steerRate * steerFactor * reverseSign * dt;
        transform.setRotY(yawDeg);

        // Drive forward along local -Z with 3D rigidbody velocity integration
        float rad = Math.rad(yawDeg);
        float fx = -Math.sin(rad);
        float fz = -Math.cos(rad);
        float vy = rigidbody3D.getVelY();
        if (input.isJumpPressed() && transform.getY() < 0.75f) {
            vy = 9.5f;
        }
        // Stunt ramp vertical launch
        if (scene.distanceTo("StuntRamp_1") < 4.0f && speed > 14.0f && transform.getY() < 1.2f) {
            vy = 10.5f;
        }
        rigidbody3D.setVelocity(fx * speed, vy, fz * speed);

        // Soft circuit road boundary keep-in
        float cx = transform.getX();
        float cy = transform.getY();
        float cz = transform.getZ();
        if (cy < 0.05f) {
            transform.setPosition(cx, 0.05f, cz);
            cy = 0.05f;
        }
        if (cx < -38.0f || cx > 38.0f) {
            transform.setPosition(Math.clamp(cx, -38.0f, 38.0f), cy, cz);
            speed *= 0.75f;
        }
        if (cz < -115.0f) {
            // Loop highway straightaway seamlessly into next lap!
            transform.setPosition(cx, cy, 42.0f);
            cz = 42.0f;
            lap += 1.0f;
            audio.playSound("assets/audio/sfx_pickup.wav", 0.9f, 1.3f);
            log("LAP " + Math.floor(lap) + " COMPLETE!");
        }
        if (cz > 55.0f) {
            transform.setPosition(cx, cy, 55.0f);
            speed = 0.0f;
        }

        // Sync car headlights with vehicle nose
        scene.setObjectPos("CarHeadlight_L", cx + fx * 2.2f - fz * 0.7f, cy + 0.85f, cz + fz * 2.2f + fx * 0.7f);
        scene.setObjectPos("CarHeadlight_R", cx + fx * 2.2f + fz * 0.7f, cy + 0.85f, cz + fz * 2.2f - fx * 0.7f);

        // Dynamic RPM pitch modulation on 3D spatial engine audio
        float rpmPitch = 0.72f + (Math.abs(speed) / maxSpeed) * 1.15f;
        if (boostTimer > 0.0f) {
            rpmPitch += 0.28f;
        }
        audio.setPitch(rpmPitch);

        // Smooth Unity-style 3D chase camera behind GT car
        float camDist = 8.4f + (Math.abs(speed) / maxSpeed) * 2.1f;
        float camX = cx - fx * camDist;
        float camY = cy + 3.45f;
        float camZ = cz - fz * camDist;
        scene.setCamera3D(camX, camY, camZ, cx + fx * 6.0f, cy + 1.15f, cz + fz * 6.0f);

        float kmh = Math.floor(Math.abs(speed) * 5.8f);
        scene.setHudText("SPEED " + kmh + " KM/H | LAP " + Math.floor(lap) + " | NITRO " + Math.floor(boostTimer * 10.0f));
    }
}
""".trimIndent()

    /** 2D endless runner: auto-scrolling speed, jump arc, dash and animation-speed coupling. */
    fun neonRunnerController(className: String = "NeonRunnerController"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float runSpeed = 5.2f;
    public float jumpPower = 13.0f;
    public float gravity = 30.0f;
    public float vy = 0.0f;
    public boolean grounded = true;
    public float distance = 0.0f;
    public float score = 0.0f;
    public float groundY = -2.2f;

    @Override
    public void onStart() {
        animator.resume();
        log("NeonRunner2D ready: A/D or Left/Right to strafe, SPACE to jump, ACT for dash.");
    }

    @Override
    public void onUpdate(float dt) {
        runSpeed += dt * 0.16f;
        distance += runSpeed * dt;
        score += runSpeed * dt * 0.5f;

        // The baked run clip is a single loop; playback speed follows the actual run speed so the
        // legs never skate. This is the runtime animation hook the inspector exposes.
        animator.setSpeed(0.75f + runSpeed * 0.09f);

        float steer = input.getAxisX();
        if (Math.abs(steer) > 0.01f) {
            transform.translate(steer * 4.2f * dt, 0.0f, 0.0f);
        }

        vy -= gravity * dt;
        transform.translate(0.0f, vy * dt, 0.0f);
        if (transform.getY() <= groundY) {
            transform.setPosition(transform.getX(), groundY, 0.0f);
            vy = 0.0f;
            grounded = true;
        }

        if (input.isJumpPressed() && grounded) {
            vy = jumpPower;
            grounded = false;
            audio.play();
        }

        if (input.isActionPressed()) {
            transform.translate(runSpeed * dt * 5.0f, 0.0f, 0.0f);
        }

        float px = transform.getX();
        if (px > 6.0f) {
            transform.setPosition(-6.0f, transform.getY(), 0.0f);
        }
        if (px < -6.0f) {
            transform.setPosition(6.0f, transform.getY(), 0.0f);
        }

        scene.setHudText("DISTANCE " + Math.floor(distance) + " M | SCORE " + Math.floor(score) + " | SPEED " + Math.floor(runSpeed * 10.0f) / 10.0f);
    }
}
""".trimIndent()

    /** 3D animated character demo: locomotion, gravity, jump and named animation clips. */
    fun wardenController3D(className: String = "WardenController3D"): String = """
package scripts;

import com.suraengine.runtime.SuraBehaviour;

public class $className extends SuraBehaviour {
    public float moveSpeed = 3.4f;
    public float turnSpeed = 120.0f;
    public float jumpPower = 6.2f;
    public float gravity = 18.0f;
    public float vy = 0.0f;
    public boolean grounded = true;
    public float waveTimer = 0.0f;
    public String currentClip = "Idle";

    @Override
    public void onStart() {
        animator.play("Idle");
        log("CrystalValley3D: W/S move, A/D turn, SPACE jump, ACT wave. Clips: Idle + Wave.");
    }

    @Override
    public void onUpdate(float dt) {
        float move = input.getAxisY();
        float turn = input.getAxisX();

        if (Math.abs(turn) > 0.01f) {
            transform.rotate(0.0f, -turn * turnSpeed * dt, 0.0f);
        }

        if (Math.abs(move) > 0.01f) {
            transform.moveForward3D(move * moveSpeed * dt);
            animator.setSpeed(1.0f + Math.abs(move));
        } else {
            animator.setSpeed(1.0f);
        }

        vy -= gravity * dt;
        transform.translate(0.0f, vy * dt, 0.0f);
        if (transform.getY() <= 0.0f) {
            transform.setPosition(transform.getX(), 0.0f, transform.getZ());
            vy = 0.0f;
            grounded = true;
        }

        if (input.isJumpPressed() && grounded) {
            vy = jumpPower;
            grounded = false;
            audio.play();
        }

        if (input.isActionPressed() && waveTimer <= 0.0f) {
            waveTimer = 1.6f;
            animator.play("Wave");
            currentClip = "Wave";
        }
        if (waveTimer > 0.0f) {
            waveTimer -= dt;
            if (waveTimer <= 0.0f) {
                animator.play("Idle");
                currentClip = "Idle";
            }
        }

        scene.setHudText("CLIP " + animator.getClipName() + " | X " + Math.floor(transform.getX()) + " Z " + Math.floor(transform.getZ()));
    }
}
""".trimIndent()
}
