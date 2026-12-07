package io.github.chestds.launcher

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference

/** Bottom screen: pack grid and settings at home, the mod list inside a pack. */
class BottomActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppState.app = applicationContext
        instance = WeakReference(this)
        hideSystemBars()
        setContent { BottomRoot() }
        keepKeyFocus()
        GameLink.start(applicationContext)
        lifecycleScope.launch {
            GameLink.state.map { it != null }.distinctUntilChanged().collect { inWorld ->
                companionShown = inWorld
                if (inWorld) launch(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { GameAssets.load(File(ControlifyAuto.lastPackFile.readText().trim())) }
                }
                // while a world is open the controller stays with the game: this screen takes
                // touches but not focus (its text boxes use ChestDS's own keyboard)
                if (inWorld) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                if (!inWorld) CompanionUi.keys.value = null
            }
        }
    }

    private var companionShown = false

    override fun onResume() {
        super.onResume()
        keepKeyFocus()
    }

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (companionShown) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.action == KeyEvent.ACTION_UP) CompanionUi.keys.value = null
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN && AppState.onKey(event.keyCode)) return true
        if (event.action == KeyEvent.ACTION_UP && isHandled(event.keyCode)) return true
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private var instance: WeakReference<BottomActivity>? = null
        val running: Boolean get() = instance?.get()?.isFinishing == false
        fun closeAll() { instance?.get()?.finish() }
    }
}
