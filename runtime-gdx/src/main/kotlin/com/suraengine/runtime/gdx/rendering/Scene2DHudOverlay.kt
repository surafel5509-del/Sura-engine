package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.TextureRegion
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

/**
 * libGDX Scene2D overlay rendered inside the viewport:
 * - Compact dark-charcoal FPS / frame-time / draw-call / mode badge
 * - On-screen Play Mode virtual D-Pad + Jump / Action buttons for real Android touch playtesting
 */
class Scene2DHudOverlay(
    private val assetCache: GdxAssetCache,
    private val inputSnapshot: InputSnapshot,
) : Disposable {
    val stage = Stage(ScreenViewport())

    private val statsLabel: Label
    private val modeBadgeLabel: Label
    private val controlsTable: Table

    private var leftHeld = false
    private var rightHeld = false
    private var upHeld = false
    private var downHeld = false

    init {
        val font = assetCache.getFont()
        val whiteRegion = TextureRegion(assetCache.getWhitePixel())

        val badgeBg = TextureRegionDrawable(whiteRegion).tint(Color(0.16f, 0.18f, 0.20f, 0.82f))
        val btnUp = TextureRegionDrawable(whiteRegion).tint(Color(0.19f, 0.21f, 0.25f, 0.78f))
        val btnDown = TextureRegionDrawable(whiteRegion).tint(Color(0.29f, 0.48f, 0.71f, 0.90f))

        val labelStyle = Label.LabelStyle(font, Color(0.88f, 0.90f, 0.93f, 1f))
        val secondaryStyle = Label.LabelStyle(font, Color(0.67f, 0.71f, 0.76f, 1f))
        val btnStyle = TextButton.TextButtonStyle(btnUp, btnDown, btnUp, font).apply {
            fontColor = Color(0.88f, 0.90f, 0.93f, 1f)
        }

        val root = Table().apply {
            setFillParent(true)
            pad(8f)
        }

        val topBar = Table().apply {
            background = badgeBg
            pad(4f, 8f, 4f, 8f)
        }
        modeBadgeLabel = Label("EDIT | 2D", labelStyle)
        statsLabel = Label("60 FPS  16.7ms", secondaryStyle)
        topBar.add(modeBadgeLabel).left().padRight(14f)
        topBar.add(statsLabel).left()

        root.add(topBar).top().left().expandX().row()
        root.add().expand().row()

        // Virtual touch controls shown during PLAY mode
        controlsTable = Table().apply { isVisible = false }

        val dpad = Table()
        val btnUpDir = makeHoldButton("▲", btnStyle) { upHeld = it; syncAxes() }
        val btnLeft = makeHoldButton("◀", btnStyle) { leftHeld = it; syncAxes() }
        val btnRight = makeHoldButton("▶", btnStyle) { rightHeld = it; syncAxes() }
        val btnDownDir = makeHoldButton("▼", btnStyle) { downHeld = it; syncAxes() }

        dpad.add().size(46f)
        dpad.add(btnUpDir).size(46f).pad(2f)
        dpad.add().size(46f).row()
        dpad.add(btnLeft).size(46f).pad(2f)
        dpad.add().size(46f)
        dpad.add(btnRight).size(46f).pad(2f).row()
        dpad.add().size(46f)
        dpad.add(btnDownDir).size(46f).pad(2f)
        dpad.add().size(46f)

        val actions = Table()
        val btnAction = makeHoldButton("ACT", btnStyle) { inputSnapshot.actionPressed = it }
        val btnJump = makeHoldButton("JMP", btnStyle) { inputSnapshot.jumpPressed = it }
        actions.add(btnAction).size(56f, 46f).pad(4f)
        actions.add(btnJump).size(56f, 46f).pad(4f)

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
        stats: DebugStats,
        showFps: Boolean,
        showVirtualControls: Boolean,
    ) {
        val dimText = if (dimensionMode == DimensionMode.MODE_2D) "2D" else "3D"
        modeBadgeLabel.setText("${mode.name} | $dimText")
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
        val shouldShowControls = (mode == EngineMode.PLAY) && showVirtualControls
        if (controlsTable.isVisible != shouldShowControls) {
            controlsTable.isVisible = shouldShowControls
            if (!shouldShowControls) {
                leftHeld = false; rightHeld = false; upHeld = false; downHeld = false
                inputSnapshot.clearAll()
            }
        }
        stage.act(deltaSeconds)
        stage.draw()
    }

    fun resize(width: Int, height: Int) {
        stage.viewport.update(width, height, true)
    }

    override fun dispose() {
        stage.dispose()
    }
}
