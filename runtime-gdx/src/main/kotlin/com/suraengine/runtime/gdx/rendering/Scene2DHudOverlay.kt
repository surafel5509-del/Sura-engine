package com.suraengine.runtime.gdx.rendering

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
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
import com.suraengine.core.vehicle.RaceHudState
import com.suraengine.runtime.gdx.assets.GdxAssetCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * libGDX Scene2D overlay rendered inside the viewport:
 * - Compact dark-slate FPS / frame-time / draw-call / mode badge
 * - Live gizmo transform readout pill while moving, rotating, scaling, or resizing
 * - Top-right Unity/Godot-style XYZ Orientation Axis Compass
 * - On-screen Play Mode controls: a full racing cluster (steer / throttle / brake / drift / nitro)
 *   when a race is running, and the classic D-pad + ACT / JUMP set for everything else
 * - A broadcast-grade racing HUD: lap + split timing, minimap with the racing line, gear, RPM,
 *   nitro bottle, drift score, credits and level
 */
class Scene2DHudOverlay(
    private val assetCache: GdxAssetCache,
    private val inputSnapshot: InputSnapshot,
) : Disposable {
    val stage = Stage(ScreenViewport())
    private val compassShapes = ShapeRenderer()
    private val raceShapes = ShapeRenderer()
    private val hudFont: BitmapFont = assetCache.getFont()
    private val measure = GlyphLayout()

    private val statsLabel: Label
    private val modeBadgeLabel: Label
    private val transformReadoutTable: Table
    private val transformReadoutLabel: Label
    private val controlsTable: Table
    private val drivingControls: Table
    private val legacyControls: Table
    private val gameHudLabel: Label

    private var leftHeld = false
    private var rightHeld = false
    private var upHeld = false
    private var downHeld = false
    private var racingControlsVisible = false

    init {
        val font = assetCache.getFont()
        val whiteRegion = TextureRegion(assetCache.getWhitePixel())

        val badgeBg = TextureRegionDrawable(whiteRegion).tint(Color(0.11f, 0.13f, 0.17f, 0.78f))
        val readoutBg = TextureRegionDrawable(whiteRegion).tint(Color(0.14f, 0.24f, 0.38f, 0.90f))
        val btnUp = TextureRegionDrawable(whiteRegion).tint(Color(0.10f, 0.12f, 0.16f, 0.66f))
        val btnDown = TextureRegionDrawable(whiteRegion).tint(Color(0.24f, 0.50f, 0.84f, 0.92f))
        val gasUp = TextureRegionDrawable(whiteRegion).tint(Color(0.10f, 0.42f, 0.26f, 0.72f))
        val gasDown = TextureRegionDrawable(whiteRegion).tint(Color(0.16f, 0.72f, 0.42f, 0.95f))
        val brakeUp = TextureRegionDrawable(whiteRegion).tint(Color(0.46f, 0.13f, 0.16f, 0.72f))
        val brakeDown = TextureRegionDrawable(whiteRegion).tint(Color(0.86f, 0.22f, 0.28f, 0.95f))

        val labelStyle = Label.LabelStyle(font, Color(0.92f, 0.94f, 0.98f, 1f))
        val secondaryStyle = Label.LabelStyle(font, Color(0.72f, 0.77f, 0.85f, 1f))
        val goldStyle = Label.LabelStyle(font, Color(1.0f, 0.86f, 0.36f, 1f))
        val btnStyle = TextButton.TextButtonStyle(btnUp, btnDown, btnUp, font).apply {
            fontColor = Color(0.92f, 0.94f, 0.98f, 1f)
        }
        val gasStyle = TextButton.TextButtonStyle(gasUp, gasDown, gasUp, font).apply {
            fontColor = Color(0.94f, 1.0f, 0.96f, 1f)
        }
        val brakeStyle = TextButton.TextButtonStyle(brakeUp, brakeDown, brakeUp, font).apply {
            fontColor = Color(1.0f, 0.93f, 0.93f, 1f)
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

        // ---- Classic pad (non-racing scenes) ---------------------------------
        legacyControls = Table()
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

        legacyControls.add(dpad).bottom().left().expandX()
        legacyControls.add(actions).bottom().right()

        // ---- Racing cluster (Apex Drift) --------------------------------------
        drivingControls = Table()
        val steering = Table()
        val btnSteerLeft = makeHoldButton("<", btnStyle) { inputSnapshot.steerLeftHeld = it }
        val btnSteerRight = makeHoldButton(">", btnStyle) { inputSnapshot.steerRightHeld = it }
        val btnRespawn = makeHoldButton("RST", btnStyle) {
            if (it) inputSnapshot.respawnPressed = true
        }
        steering.add(btnSteerLeft).size(104f, 104f).pad(6f)
        steering.add(btnSteerRight).size(104f, 104f).pad(6f)
        steering.add(btnRespawn).size(58f, 46f).pad(6f).bottom()

        val pedals = Table()
        val btnNitro = makeHoldButton("N2O", btnStyle) { inputSnapshot.boostHeld = it }
        val btnGas = makeHoldButton("GAS", gasStyle) { inputSnapshot.throttleHeld = it }
        val btnDrift = makeHoldButton("DRIFT", btnStyle) { inputSnapshot.handbrakeHeld = it }
        val btnBrake = makeHoldButton("BRK", brakeStyle) { inputSnapshot.brakeHeld = it }
        pedals.add(btnNitro).size(78f, 70f).pad(4f)
        pedals.add(btnGas).size(104f, 104f).pad(4f).row()
        pedals.add(btnDrift).size(78f, 70f).pad(4f)
        pedals.add(btnBrake).size(92f, 92f).pad(4f)

        drivingControls.add(steering).bottom().left().expandX()
        drivingControls.add(pedals).bottom().right()
        drivingControls.isVisible = false

        controlsTable.add(drivingControls).growX().row()
        controlsTable.add(legacyControls).growX()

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
        raceHud: RaceHudState? = null,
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
        val racing = shouldShowControls && raceHud != null
        if (racingControlsVisible != racing) {
            racingControlsVisible = racing
            drivingControls.isVisible = racing
            legacyControls.isVisible = shouldShowControls && !racing
            if (!racing) {
                inputSnapshot.steerLeftHeld = false
                inputSnapshot.steerRightHeld = false
                inputSnapshot.throttleHeld = false
                inputSnapshot.brakeHeld = false
                inputSnapshot.handbrakeHeld = false
                inputSnapshot.boostHeld = false
            }
        }

        val activeHud = if (mode == EngineMode.PLAY) raceHud else null
        if (activeHud != null) {
            drawRaceHudPanels(activeHud)
        }

        stage.act(deltaSeconds.coerceIn(0f, 0.05f))
        if (activeHud != null) {
            drawRaceHudText(activeHud)
        }
        stage.draw()

        // Draw crisp top-right XYZ Orientation Axis Compass in Scene Edit Mode
        if (mode == EngineMode.EDIT && showOrientationCompass) {
            drawOrientationCompass(dimensionMode, yaw3DDeg, pitch3DDeg)
        }
    }

    // ------------------------------------------------------------------ race HUD

    private fun drawRaceHudPanels(hud: RaceHudState) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        if (w < 240f || h < 160f) return
        val scale = (h / 1080f).coerceIn(0.62f, 1.35f)

        val minimapSize = 168f * scale
        val panel = Color(0.05f, 0.06f, 0.09f, 0.66f)
        val accent = Color(0.21f, 0.91f, 1f, 1f)
        val magenta = Color(1f, 0.18f, 0.77f, 1f)

        raceShapes.projectionMatrix.setToOrtho2D(0f, 0f, w, h)
        raceShapes.begin(ShapeRenderer.ShapeType.Filled)

        // Panels
        raceShapes.setColor(panel)
        raceShapes.rect(12f, h - minimapSize - 24f, minimapSize, minimapSize)
        raceShapes.rect(w * 0.5f - 190f * scale, h - 62f * scale - 12f, 380f * scale, 62f * scale)
        raceShapes.rect(w - 236f * scale - 12f, h - 62f * scale - 12f, 236f * scale, 62f * scale)
        val clusterW = 268f * scale
        val clusterH = 196f * scale
        raceShapes.rect(w - clusterW - 12f, 214f * scale, clusterW, clusterH)

        // Minimap racing line
        val mx0 = 12f + 10f * scale
        val my0 = h - minimapSize - 24f + 10f * scale
        val inner = minimapSize - 20f * scale
        fun mapX(t: Float) = mx0 + t * inner
        fun mapY(t: Float) = my0 + (1f - t) * inner
        val points = hud.minimap
        raceShapes.setColor(0.16f, 0.20f, 0.28f, 1f)
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            raceShapes.rectLine(mapX(a.first), mapY(a.second), mapX(b.first), mapY(b.second), 7f * scale)
        }
        raceShapes.setColor(accent)
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            raceShapes.rectLine(mapX(a.first), mapY(a.second), mapX(b.first), mapY(b.second), 2.4f * scale)
        }
        // Player marker
        raceShapes.setColor(magenta)
        raceShapes.circle(mapX(hud.playerPoint.first), mapY(hud.playerPoint.second), 5.4f * scale, 18)
        raceShapes.setColor(Color.WHITE)
        raceShapes.circle(mapX(hud.playerPoint.first), mapY(hud.playerPoint.second), 2.2f * scale, 12)

        // Speed cluster: RPM strip + nitro bottle + gear badge
        val cx = w - clusterW - 12f
        val cy = 214f * scale
        val barX = cx + 16f * scale
        val barW = clusterW - 32f * scale

        val rpmSegments = 26
        val litSegments = (hud.telemetry.rpmFraction * rpmSegments).toInt().coerceIn(0, rpmSegments)
        val segW = barW / rpmSegments
        for (i in 0 until rpmSegments) {
            val t = i.toFloat() / rpmSegments
            when {
                i >= litSegments -> raceShapes.setColor(0.13f, 0.15f, 0.19f, 1f)
                t > 0.86f -> raceShapes.setColor(1f, 0.24f, 0.28f, 1f)
                t > 0.7f -> raceShapes.setColor(1f, 0.72f, 0.2f, 1f)
                else -> raceShapes.setColor(0.24f, 0.94f, 0.72f, 1f)
            }
            raceShapes.rect(barX + i * segW + 0.6f, cy + 132f * scale, segW - 1.6f, 11f * scale)
        }

        // Nitro bottle
        val nitroW = barW * hud.telemetry.nitro.coerceIn(0f, 1f)
        raceShapes.setColor(0.12f, 0.14f, 0.18f, 1f)
        raceShapes.rect(barX, cy + 116f * scale, barW, 9f * scale)
        raceShapes.setColor(if (hud.telemetry.boosting) Color(0.95f, 0.45f, 1f, 1f) else accent)
        raceShapes.rect(barX, cy + 116f * scale, nitroW, 9f * scale)

        // Gear badge
        raceShapes.setColor(0.09f, 0.11f, 0.15f, 1f)
        raceShapes.rect(cx + 18f * scale, cy + 22f * scale, 54f * scale, 54f * scale)
        raceShapes.setColor(accent)
        raceShapes.rect(cx + 18f * scale, cy + 22f * scale, 54f * scale, 3f * scale)

        // Career level progress bar (top-right)
        val xpW = 150f * scale
        val xpX = w - 236f * scale + 14f * scale
        val xpY = h - 58f * scale
        raceShapes.setColor(0.12f, 0.14f, 0.18f, 1f)
        raceShapes.rect(xpX, xpY, xpW, 6f * scale)
        raceShapes.setColor(1f, 0.85f, 0.35f, 1f)
        raceShapes.rect(xpX, xpY, xpW * hud.levelProgress.coerceIn(0f, 1f), 6f * scale)

        // Countdown / status banner backgrounds
        if (hud.countdown > 0 || hud.wrongWay || hud.offTrack || hud.drifting) {
            raceShapes.setColor(0f, 0f, 0f, 0.45f)
            raceShapes.rect(w * 0.5f - 190f * scale, h * 0.5f - 54f * scale, 380f * scale, 108f * scale)
        }
        raceShapes.end()
    }

    private fun drawRaceHudText(hud: RaceHudState) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        if (w < 240f || h < 160f) return
        val scale = (h / 1080f).coerceIn(0.62f, 1.35f)
        val batch = stage.batch
        batch.projectionMatrix = stage.camera.combined
        batch.begin()

        val white = Color(0.95f, 0.97f, 1f, 1f)
        val soft = Color(0.72f, 0.78f, 0.88f, 1f)
        val accent = Color(0.35f, 0.94f, 1f, 1f)
        val magenta = Color(1f, 0.35f, 0.82f, 1f)
        val gold = Color(1f, 0.85f, 0.35f, 1f)

        // ---- Lap / timing ------------------------------------------------------
        val topPanelW = 380f * scale
        val topX = w * 0.5f - topPanelW * 0.5f
        val topY = h - 12f
        drawText("${hud.modeLabel}   LAP ${hud.lap}/${hud.totalLaps}   P${hud.position}/${hud.carCount}", topX + 14f * scale, topY - 12f * scale, accent, 1.15f * scale)
        drawText("LAP ${hud.lapTimeText}    BEST ${hud.bestLapText}    LAST ${hud.lastLapText}", topX + 14f * scale, topY - 34f * scale, white, 1.0f * scale)
        drawText("NEXT ${hud.nextGateLabel}   TOTAL ${hud.totalTimeText}", topX + 14f * scale, topY - 52f * scale, soft, 0.85f * scale)

        // ---- Career panel ------------------------------------------------------
        val careerX = w - 236f * scale
        drawText("CR ${formatCredits(hud.credits)}", careerX + 14f * scale, h - 24f * scale, gold, 1.15f * scale)
        drawText("LEVEL ${hud.level}", careerX + 14f * scale, h - 46f * scale, white, 1.0f * scale)

        // ---- Speed cluster -----------------------------------------------------
        val clusterW = 268f * scale
        val clusterX = w - clusterW - 12f
        val clusterY = 214f * scale
        drawText("KM/H", clusterX + 84f * scale, clusterY + 148f * scale, soft, 0.85f * scale)
        drawText(hud.telemetry.speedKph.toInt().toString(), clusterX + 18f * scale, clusterY + 84f * scale, white, 2.9f * scale)
        drawText(hud.telemetry.gearLabel, clusterX + 32f * scale, clusterY + 46f * scale, accent, 2.2f * scale)
        drawText("GEAR", clusterX + 30f * scale, clusterY + 28f * scale, soft, 0.7f * scale)
        drawText("RPM ${hud.telemetry.rpm.toInt()}", clusterX + 86f * scale, clusterY + 112f * scale, soft, 0.8f * scale)
        drawText("NITRO", clusterX + 86f * scale, clusterY + 96f * scale, accent, 0.8f * scale)
        drawText(
            if (hud.telemetry.sliding) "DRIFT ${hud.telemetry.slipAngleDeg.toInt()}°" else hud.telemetry.surface.label,
            clusterX + 140f * scale,
            clusterY + 40f * scale,
            if (hud.telemetry.sliding) magenta else soft,
            0.9f * scale,
        )
        drawText("SCORE ${hud.driftScore}", clusterX + 140f * scale, clusterY + 24f * scale, soft, 0.8f * scale)

        // ---- Status / countdown ------------------------------------------------
        val statusColor = when {
            hud.wrongWay || hud.offTrack -> Color(1f, 0.35f, 0.35f, 1f)
            hud.drifting -> magenta
            else -> white
        }
        drawTextCentred(hud.statusText, w * 0.5f, h - 84f * scale, statusColor, 0.9f * scale)
        if (hud.countdown > 0) {
            drawTextCentred(hud.countdown.toString(), w * 0.5f, h * 0.5f - 30f * scale, accent, 5.2f * scale)
            drawTextCentred("HOLD THE LINE", w * 0.5f, h * 0.5f - 74f * scale, soft, 1.1f * scale)
        } else if (hud.statusText.startsWith("FINISHED")) {
            drawTextCentred(hud.statusText, w * 0.5f, h * 0.52f, gold, 1.6f * scale)
        }

        hudFont.data.setScale(1f)
        batch.end()
    }

    private fun drawText(text: String, x: Float, y: Float, color: Color, scale: Float) {
        hudFont.data.setScale(scale)
        hudFont.color = color
        hudFont.draw(stage.batch, text, x, y)
    }

    private fun drawTextCentred(text: String, centreX: Float, y: Float, color: Color, scale: Float) {
        hudFont.data.setScale(scale)
        hudFont.color = color
        measure.setText(hudFont, text)
        hudFont.draw(stage.batch, text, centreX - measure.width * 0.5f, y)
    }

    private fun formatCredits(credits: Int): String {
        val digits = credits.toString()
        val out = StringBuilder()
        for ((i, c) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(c)
        }
        return out.toString()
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
        raceShapes.dispose()
    }
}
