package io.github.chestds.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shown on the top screen when the game closes with an error, instead of the engine's crash screen. */
class GameExitActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        val signal = intent.getBooleanExtra(EXTRA_SIGNAL, false)
        val saved = intent.getStringExtra(EXTRA_LOG)?.let(::keepLog)
        // Controlify that ChestDS added and that broke this pack: off again, so the next Play works
        val controlify = if (saved == null) ControlifyAuto.Undo.NONE else runCatching {
            val pack = File(ControlifyAuto.lastPackFile.readText().trim())
            ControlifyAuto.undoAfterCrash(pack, saved)
        }.getOrDefault(ControlifyAuto.Undo.NONE)
        setContent {
            DesignCanvas(TOP_WIDTH) {
                Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.width(640.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ChestArt(Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)))
                        T("The game closed unexpectedly", size = 30.sp, display = true, weight = 700)
                        T(if (signal) "Stopped by signal $code" else "Exit code $code", size = 15.sp, color = Ds.Soft)
                        when (controlify) {
                            ControlifyAuto.Undo.TRY_OLDER -> T(
                                "This version of Controlify doesn't work with this pack. Press Play again and ChestDS will try an older one.",
                                size = 15.sp, color = Ds.Amber, weight = 600, maxLines = 3,
                            )
                            ControlifyAuto.Undo.OFF -> T(
                                "Controlify doesn't work with this pack, so ChestDS turned it off. Press Play again to start without it.",
                                size = 15.sp, color = Ds.Amber, weight = 600, maxLines = 3,
                            )
                            ControlifyAuto.Undo.NONE -> Unit
                        }
                        if (saved != null) T("Game log saved to ${saved.path}", size = 13.sp, color = Ds.Muted, maxLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            PrimaryButton("Back to ChestDS", "A", onClick = ::back)
                        }
                    }
                }
            }
        }
        keepKeyFocus()
    }

    /** Copies the game's log next to the packs, where a file manager can reach it. */
    private fun keepLog(path: String): File? = runCatching {
        val src = File(path).takeIf { it.isFile } ?: return null
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        File(CHESTDS_DIR, "logs/crash-$stamp.log").also { dst -> dst.parentFile?.mkdirs(); src.copyTo(dst, overwrite = true) }
    }.getOrNull()

    private fun back() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ENTER)) {
            back(); return true
        }
        return event.keyCode in setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK) || super.dispatchKeyEvent(event)
    }

    companion object {
        private const val EXTRA_CODE = "code"
        private const val EXTRA_SIGNAL = "signal"
        private const val EXTRA_LOG = "log"

        fun show(context: Context, code: Int, isSignal: Boolean, logPath: String) {
            context.startActivity(
                Intent(context, GameExitActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(EXTRA_CODE, code).putExtra(EXTRA_SIGNAL, isSignal).putExtra(EXTRA_LOG, logPath),
            )
        }
    }
}
