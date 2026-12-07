package io.github.chestds.launcher

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
    }

    override fun onResume() {
        super.onResume()
        keepKeyFocus()
    }

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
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
