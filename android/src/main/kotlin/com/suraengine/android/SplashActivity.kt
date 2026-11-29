package com.suraengine.android

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity

/**
 * SURA STUDIO v4.0 launch screen.
 *
 * Shows the studio emblem over the graphite gradient, cross-fades into the editor and hands over
 * once the core is warm. Tapping anywhere skips immediately; the hand-off happens exactly once.
 */
class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var launched = false
    private val reveal = Runnable { openEditor() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        val center = findViewById<View>(R.id.splash_center)
        val footer = findViewById<View>(R.id.splash_footer)

        center.alpha = 0f
        center.translationY = 28f
        center.scaleX = 0.94f
        center.scaleY = 0.94f
        center.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(560L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        footer.alpha = 0f
        footer.animate().alpha(1f).setStartDelay(220L).setDuration(520L).start()

        findViewById<View>(R.id.splash_root).setOnClickListener { openEditor() }
        handler.postDelayed(reveal, HOLD_MS)
    }

    private fun openEditor() {
        if (launched || isFinishing) return
        launched = true
        handler.removeCallbacks(reveal)
        startActivity(Intent(this, EditorActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(reveal)
        super.onDestroy()
    }

    private companion object {
        const val HOLD_MS = 1150L
    }
}
