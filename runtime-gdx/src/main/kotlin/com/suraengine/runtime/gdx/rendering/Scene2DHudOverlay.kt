package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.viewport.ScreenViewport
import com.suraengine.core.engine.DebugStats
import com.suraengine.core.engine.DimensionMode
import com.suraengine.core.engine.EngineMode
import com.suraengine.core.input.InputSnapshot
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * libGDX Scene2D overlay rendered inside the viewport:
 * - Compact dark-slate FPS / frame-time / draw-call / mode badge
 * - Live gizmo transform readout pill while moving, rotating, scaling, or resizing
 * - Top-right Unity/Godot-style XYZ Orientation Axis Compass
 * - On-screen Play Mode virtual D-Pad + Jump / Action buttons for Android touch playtesting
 */
class Scene2DHudOverlay(
    private val assetCache: GdxAssetCache,
    private val inputSnapshot: InputSnapshot,
) : Disposable {
    val stage = Stage(ScreenViewport())
    private val compassShapes = ShapeRenderer()

    private val statsLabel: Label
    private val modeBadgeLabel: Label
    private val transformReadoutTable: Table
    private val transformReadoutLabel: Label
    private val controlsTable: Table
    private val gameHudLabel: Label

    private var leftHeld = false
    private var rightHeld = false
    private var upHeld = false
    private var downHeld = false

    init {
        val font = assetCache.getFont()
        val whiteRegion = TextureRegion(assetCache.getWhitePixel())

        val badgeBg = TextureRegionDrawable(whiteRegion).tint(Color(0.11f, 0.13f, 0.17f, 0.78f))
        val readoutBg = TextureRegionDrawable(whiteRegion).tint(Color(0.14f, 0.24f, 0.38f, 0.90f))
        val btnUp = TextureRegionDrawable(whiteRegion).tint(Color(0.14f, 0.17f, 0.22f, 0.78f))
        val btnDown = TextureRegionDrawable(whiteRegion).tint(Color(0.24f, 0.50f, 0.84f, 0.92f))

        val labelStyle = Label.LabelStyle(font, Color(0.92f, 0.94f, 0.98f, 1f))
        val secondaryStyle = Label.LabelStyle(font, Color(0.72f, 0.77f, 0.85f, 1f))
        val goldStyle = Label.LabelStyle(font, Color(1.0f, 0.86f, 0.36f, 1f))
        val btnStyle = TextButton.TextButtonStyle(btnUp, btnDown, btnUp, font).apply {
            fontColor = Color(0.92f, 0.94f, 0.98f, 1f)
        }

        val root = Table().apply {
            setFillParent(true)
            pad(8f)
        }

        val topRow = Table()
        val topBar = Table().apply {
            background = badgeBg
            pad(4f, 8f, 4f, 8f)
        }
        modeBadgeLabel = Label("SCENE | 2D", labelStyle)
        statsLabel = Label("60 FPS  16.7ms", secondaryStyle)
        topBar.add(modeBadgeLabel).left().padRight(12f)
        topBar.add(statsLabel).left()

        transformReadoutLabel = Label("", goldStyle)
        transformReadoutTable = Table().apply {
            background = readoutBg
            pad(4f, 10f, 4f, 10f)
            add(transformReadoutLabel)
            isVisible = false
        }

        topRow.add(topBar).left()
        topRow.add(transformReadoutTable).expandX().center()
        topRow.add().width(90f) // Reserve top-right space for XYZ compass

        root.add(topRow).top().fillX().expandX().row()

        // Gameplay HUD line injected by scripts via scene.setHudText("...")
        gameHudLabel = Label("", goldStyle)
        val gameHudTable = Table().apply {
            background = readoutBg
            pad(3f, 12f, 3f, 12f)
            add(gameHudLabel)
            isVisible = false
        }
        root.add(gameHudTable).top().padTop(4f).row()
        gameHudTable.name = "gameHud"

        root.add().expand().row()

        // Virtual touch controls shown during PLAY mode
        controlsTable = Table().apply { isVisible = false }

        val dpad = Table()
        val btnUpDir = makeHoldButton("UP", btnStyle) { upHeld = it; syncAxes() }
        val btnLeft = makeHoldButton("<", btnStyle) { leftHeld = it; syncAxes() }
        val btnRight = makeHoldButton(">", btnStyle) { rightHeld = it; syncAxes() }
        val btnDownDir = makeHoldButton("DN", btnStyle) { downHeld = it; syncAxes() }

        dpad.add().size(52f)
        dpad.add(btnUpDir).size(52f).pad(3f)
        dpad.add().size(52f).row()
        dpad.add(btnLeft).size(52f).pad(3f)
        dpad.add().size(52f)
        dpad.add(btnRight).size(52f).pad(3f).row()
        dpad.add().size(52f)
        dpad.add(btnDownDir).size(52f).pad(3f)
        dpad.add().size(52f)

        val actions = Table()
        val btnAction = makeHoldButton("ACT", btnStyle) { inputSnapshot.actionPressed = it }
        val btnJump = makeHoldButton("JUMP", btnStyle) { inputSnapshot.jumpPressed = it }
        actions.add(btnAction).size(66f, 52f).pad(4f)
        actions.add(btnJump).size(66f, 52f).pad(4f)

        controlsTable.add(dpad).bottom().left().expandX()
        controlsTable.add(actions).bottom().right()

        root.add(controlsTable).fillX().bottom()
        stage.addActor(root)
    }

    private fun makeHoldButton(text: String, style: TextButton.TextButtonStyle, onState: (Boolean) -> Unit): TextButton {
        return TextButton(text, style).apply {
            label.setAlignment(Align.center)
            addListener(object : InputListener() {
                override fun touchDown(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int): Boolean {
                    onState(true)
                    return true
                }

                override fun touchUp(event: InputEvent?, x: Float, y: Float, pointer: Int, button: Int) {
                    onState(false)
                }
            })
        }
    }

    private fun syncAxes() {
        inputSnapshot.axisX = (if (rightHeld) 1f else 0f) - (if (leftHeld) 1f else 0f)
        inputSnapshot.axisY = (if (upHeld) 1f else 0f) - (if (downHeld) 1f else 0f)
    }

    fun updateAndRender(
        deltaSeconds: Float,
        mode: EngineMode,
        dimensionMode: DimensionMode,
        showOrientationCompass: Boolean,
        yaw3DDeg: Float,
        pitch3DDeg: Float,
        liveTransformText: String?,
        stats: DebugStats,
        showFps: Boolean,
        showVirtualControls: Boolean,
        hudText: String? = null,
    ) {
        val dimText = if (dimensionMode == DimensionMode.MODE_2D) "2D" else "3D"
        val modeLabel = if (mode == EngineMode.EDIT && !showOrientationCompass) "GAME" else mode.name
        modeBadgeLabel.setText("$modeLabel | $dimText")
        statsLabel.isVisible = showFps
        if (showFps) {
            statsLabel.setText(
                String.format(
                    "%d FPS  %.1fms  Obj:%d  Draw:%d",
                    stats.fps,
                    stats.frameTimeMs,
                    stats.entityCount,
                    stats.drawCalls,
                ),
            )
        }

        val hudTable = stage.root.findActor<Table>("gameHud")
        if (hudTable != null) {
            if (!hudText.isNullOrBlank()) {
                gameHudLabel.setText(hudText)
                hudTable.isVisible = true
            } else {
                hudTable.isVisible = false
            }
        }

        if (!liveTransformText.isNullOrBlank()) {
            transformReadoutLabel.setText(liveTransformText)
            transformReadoutTable.isVisible = true
        } else {
            transformReadoutTable.isVisible = false
        }

        val shouldShowControls = (mode == EngineMode.PLAY) && showVirtualControls
        if (controlsTable.isVisible != shouldShowControls) {
            controlsTable.isVisible = shouldShowControls
            if (!shouldShowControls) {
                leftHeld = false
                rightHeld = false
                upHeld = false
                downHeld = false
                inputSnapshot.clearAll()
            }
        }

        stage.act(deltaSeconds.coerceIn(0f, 0.05f))
        stage.draw()

        // Draw crisp top-right XYZ Orientation Axis Compass in Scene Edit Mode
        if (mode == EngineMode.EDIT && showOrientationCompass) {
            drawOrientationCompass(dimensionMode, yaw3DDeg, pitch3DDeg)
        }
    }

    private fun drawOrientationCompass(dimMode: DimensionMode, yawDeg: Float, pitchDeg: Float) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        if (w < 120f || h < 120f) return

        val cx = w - 54f
        val cy = h - 54f
        val arm = 30f

        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        compassShapes.projectionMatrix.setToOrtho2D(0f, 0f, w, h)
        compassShapes.begin(ShapeRenderer.ShapeType.Filled)

        // Subtle dark circular backdrop
        compassShapes.setColor(0.11f, 0.13f, 0.17f, 0.45f)
        compassShapes.circle(cx, cy, 38f, 28)

        if (dimMode == DimensionMode.MODE_2D) {
            // Crisp 2D X (Red Right), Y (Green Up), Z (Blue Depth) compass like reference screenshot
            // Negative subtle shafts
            compassShapes.setColor(0.85f, 0.32f, 0.32f, 0.35f)
            compassShapes.rectLine(cx, cy, cx - arm * 0.55f, cy, 2.5f)
            compassShapes.setColor(0.30f, 0.82f, 0.45f, 0.35f)
            compassShapes.rectLine(cx, cy, cx, cy - arm * 0.55f, 2.5f)
            // +X Red arrow
            compassShapes.setColor(0.95f, 0.30f, 0.30f, 1f)
            compassShapes.rectLine(cx, cy, cx + arm, cy, 3.2f)
            compassShapes.triangle(cx + arm + 8f, cy, cx + arm - 1f, cy + 5f, cx + arm - 1f, cy - 5f)
            // +Y Green arrow
            compassShapes.setColor(0.28f, 0.86f, 0.45f, 1f)
            compassShapes.rectLine(cx, cy, cx, cy + arm, 3.2f)
            compassShapes.triangle(cx, cy + arm + 8f, cx - 5f, cy + arm - 1f, cx + 5f, cy + arm - 1f)
            // +Z Blue diagonal accent
            compassShapes.setColor(0.28f, 0.62f, 0.98f, 0.95f)
            compassShapes.rectLine(cx, cy, cx - arm * 0.45f, cy - arm * 0.45f, 2.8f)
            compassShapes.circle(cx - arm * 0.45f, cy - arm * 0.45f, 3.5f, 12)
        } else {
            // Real 3D rotated orientation compass synced with 3D orbit camera!
            val yr = -yawDeg * (PI / 180.0)
            val pr = -pitchDeg * (PI / 180.0)
            fun project(ax: Float, ay: Float, az: Float): Vector3 {
                val x1 = (ax * cos(yr) + az * sin(yr)).toFloat()
                val z1 = (-ax * sin(yr) + az * cos(yr)).toFloat()
                val y2 = (ay * cos(pr) - z1 * sin(pr)).toFloat()
                val z2 = (ay * sin(pr) + z1 * cos(pr)).toFloat()
                return Vector3(x1, y2, z2)
            }
            val axes = listOf(
                Triple(project(1f, 0f, 0f), Color(0.95f, 0.30f, 0.30f, 1f), "X"),
                Triple(project(0f, 1f, 0f), Color(0.28f, 0.86f, 0.45f, 1f), "Y"),
                Triple(project(0f, 0f, 1f), Color(0.28f, 0.62f, 0.98f, 1f), "Z"),
            ).sortedBy { it.first.z }

            for ((vec, col, _) in axes) {
                val ex = cx + vec.x * arm
                val ey = cy + vec.y * arm
                compassShapes.setColor(col)
                compassShapes.rectLine(cx, cy, ex, ey, 3.2f)
                compassShapes.circle(ex, ey, 5.2f, 14)
            }
        }

        // Crisp white center orientation cube
        compassShapes.setColor(0.94f, 0.96f, 1.0f, 1f)
        compassShapes.rect(cx - 5f, cy - 5f, 10f, 10f)
        compassShapes.end()
    }

    fun resize(width: Int, height: Int) {
        stage.viewport.update(width, height, true)
    }

    override fun dispose() {
        stage.dispose()
        compassShapes.dispose()
    }
}
