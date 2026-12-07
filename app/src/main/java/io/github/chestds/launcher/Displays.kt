package io.github.chestds.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.Display

const val ZALITH_PACKAGE = "com.movtery.zalithlauncher.v2"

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

    /** ChestDS's game launcher (the Zalith-based engine), found by its action. */
    const val ACTION_PLAY = "io.github.chestds.action.PLAY"

    /** Starts [pack] directly on the top screen; false when no ChestDS launcher is installed. */
    fun play(context: Context, topDisplay: Int, pack: String?, world: String?): Boolean {
        pack ?: return false
        val intent = Intent(ACTION_PLAY).putExtra("pack", pack).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (world != null) intent.putExtra("world", world)
        val target = context.packageManager.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo ?: return false
        intent.setClassName(target.packageName, target.name)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(topDisplay)
        return runCatching { context.startActivity(intent, options.toBundle()) }.isSuccess
    }

    fun zalithInstalled(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(ZALITH_PACKAGE) != null

    /** Opens Zalith on the top screen; the player presses Play there. */
    fun startZalith(context: Context, topDisplay: Int): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(ZALITH_PACKAGE) ?: return false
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
