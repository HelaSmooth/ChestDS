package io.github.chestds.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.Display
import com.movtery.zalithlauncher.chestds.ChestDSLaunchActivity


object Displays {
    /** The screen that isn't [current]: on the Thor, the 1240x1080 bottom panel. */
    fun other(context: Context, current: Int): Display? {
        val dm = context.getSystemService(DisplayManager::class.java)
        return dm.displays.firstOrNull { it.displayId != current && it.state != Display.STATE_OFF }
    }

    fun openBottom(context: Context, topDisplay: Int) {
        val target = other(context, topDisplay) ?: return
        val intent = Intent(context, BottomActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(target.displayId)
        runCatching { context.startActivity(intent, options.toBundle()) }
    }

    /** Starts [pack] directly on the top screen through the built-in Zalith engine. */
    fun play(context: Context, topDisplay: Int, pack: String?, world: String?): Boolean {
        pack ?: return false
        val intent = Intent(context, ChestDSLaunchActivity::class.java)
            .setAction(ChestDSLaunchActivity.ACTION_PLAY)
            .putExtra(ChestDSLaunchActivity.EXTRA_PACK, pack)
            .putExtra(ChestDSLaunchActivity.EXTRA_GAME_DIR, GAME_DIR.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (world != null) intent.putExtra(ChestDSLaunchActivity.EXTRA_WORLD, world)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(topDisplay)
        return runCatching { context.startActivity(intent, options.toBundle()) }.isSuccess
    }

    private fun startOnTop(context: Context, topDisplay: Int, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(topDisplay)
        return runCatching { context.startActivity(intent, options.toBundle()) }.isSuccess
    }
}

/** Full screen: hide Android's status and navigation bars (swipe to show them briefly). */
fun android.app.Activity.hideSystemBars() {
    val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
    c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
}

/**
 * Keeps focus on the screen's root view, even after a touch. Otherwise Android uses the first
 * D-pad press after a touch (or after opening) to leave "touch mode" and ChestDS never sees it.
 */
fun android.app.Activity.keepKeyFocus() {
    val content = findViewById<android.view.ViewGroup>(android.R.id.content)
    content.post {
        val root = content.getChildAt(0) ?: return@post
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.requestFocus()
    }
}
