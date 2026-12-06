package io.github.chestds.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Top screen. Also owns the bottom-screen activity's lifetime and launching Zalith. */
class MainActivity : ComponentActivity() {
    private var hasAccess by mutableStateOf(false)
    private var zalith by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            TopRoot(hasAccess = hasAccess, zalithInstalled = zalith, onGrantAccess = ::askForAccess)
        }
        lifecycleScope.launch {
            AppState.commands.collect { cmd ->
                when (cmd) {
                    Command.Play -> Displays.startZalith(this@MainActivity, displayId())
                    Command.Quit -> moveTaskToBack(true)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasAccess = Environment.isExternalStorageManager()
        zalith = Displays.zalithInstalled(this)
        if (hasAccess) {
            GAME_DIR.mkdirs()
            AppState.refresh()
        }
        if (!BottomActivity.running) Displays.openBottom(this, displayId())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) BottomActivity.closeAll()
    }

    private fun displayId(): Int = display.displayId

    private fun askForAccess() {
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }
            .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && !hasAccess && event.keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            askForAccess(); return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && hasAccess && AppState.onKey(event.keyCode)) return true
        if (event.action == KeyEvent.ACTION_UP && hasAccess && isHandled(event.keyCode)) return true
        return super.dispatchKeyEvent(event)
    }
}

/** Keys ChestDS uses, so their key-up events don't fall through to the system (e.g. Back). */
fun isHandled(code: Int) = code in setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
    KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BACK,
)
