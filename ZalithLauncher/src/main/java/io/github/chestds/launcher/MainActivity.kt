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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Top screen. Also owns the bottom-screen activity's lifetime and starting games. */
class MainActivity : ComponentActivity() {
    private var hasAccess by mutableStateOf(false)
    /** A modpack file opened from another app, installed once file access is there. */
    private var pendingImport: Uri? = null

    private val pickMrpack = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) AppState.importPack(uri, fileTitle(uri))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppState.app = applicationContext
        Engine.skipEngineTours()
        hideSystemBars()
        setContent {
            TopRoot(hasAccess = hasAccess, onGrantAccess = ::askForAccess)
        }
        keepKeyFocus()
        takeImport(intent)
        lifecycleScope.launch {
            AppState.commands.collect { cmd ->
                when (cmd) {
                    is Command.Play -> when {
                        !Engine.ready.value -> AppState.say("Still setting up, one moment")
                        Engine.work.value != null -> AppState.say("Wait for the install to finish")
                        else -> Displays.play(this@MainActivity, displayId(), cmd.pack, cmd.world)
                    }
                    Command.Quit -> moveTaskToBack(true)
                    Command.PickMrpack -> pickMrpack.launch(arrayOf("application/zip", "application/x-modrinth-modpack+zip", "application/octet-stream"))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        keepKeyFocus()
        hasAccess = Environment.isExternalStorageManager()
        if (hasAccess) {
            GAME_DIR.mkdirs()
            AppState.refresh()
            Engine.prepare(applicationContext)
            lifecycleScope.launch {
                Engine.useChestDSFolder(applicationContext)
                pendingImport?.let { uri -> pendingImport = null; AppState.importPack(uri, fileTitle(uri)) }
            }
        }
        // always: the bottom half may still exist but sit behind another app on that screen
        Displays.openBottom(this, displayId())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) BottomActivity.closeAll()
    }

    private fun displayId(): Int = display.displayId

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeImport(intent)
    }

    /** A .mrpack (or zip) opened or shared from another app. */
    private fun takeImport(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            else -> null
        } ?: return
        intent?.action = null
        pendingImport = uri
    }

    /** A readable name for an imported file: "Fabulously Optimized 6.4.mrpack" -> "Fabulously Optimized 6.4". */
    private fun fileTitle(uri: Uri): String {
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "pack"
        return name.substringAfterLast('/').substringBeforeLast('.')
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
    KeyEvent.KEYCODE_BUTTON_SELECT,
)
