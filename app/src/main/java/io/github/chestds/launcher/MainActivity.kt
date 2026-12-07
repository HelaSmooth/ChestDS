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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Top screen. Also owns the bottom-screen activity's lifetime and launching Zalith. */
class MainActivity : ComponentActivity() {
    private var hasAccess by mutableStateOf(false)
    private var zalith by mutableStateOf(false)

    private val pickMrpack = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sendToZalith(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppState.app = applicationContext
        hideSystemBars()
        setContent {
            TopRoot(hasAccess = hasAccess, zalithInstalled = zalith, onGrantAccess = ::askForAccess)
        }
        lifecycleScope.launch {
            AppState.commands.collect { cmd ->
                when (cmd) {
                    is Command.Play -> if (!Displays.play(this@MainActivity, displayId(), cmd.pack, cmd.world)) Displays.startZalith(this@MainActivity, displayId())
                    Command.OpenZalith -> Displays.startZalith(this@MainActivity, displayId())
                    Command.Quit -> moveTaskToBack(true)
                    Command.PickMrpack -> pickMrpack.launch(arrayOf("application/zip", "application/x-modrinth-modpack+zip", "application/octet-stream"))
                    is Command.ImportMrpack -> sendToZalith(FileProvider.getUriForFile(this@MainActivity, "$packageName.files", cmd.file))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        hasAccess = Environment.isExternalStorageManager()
        zalith = Displays.zalithInstalled(this)
        if (hasAccess) {
            GAME_DIR.mkdirs()
            AppState.refresh()
        }
        // always: the bottom half may still exist but sit behind another app on that screen
        Displays.openBottom(this, displayId())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) BottomActivity.closeAll()
    }

    private fun displayId(): Int = display.displayId

    /** Opens a modpack in Zalith's importer, on the top screen. */
    private fun sendToZalith(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setClassName(ZALITH_PACKAGE, "com.movtery.activity.ImportModpackActivity")
            .setDataAndType(uri, "application/zip")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId())
        runCatching { startActivity(intent, options.toBundle()) }
            .onFailure { AppState.say("Couldn't open Zalith's importer: ${it.message}") }
    }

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
