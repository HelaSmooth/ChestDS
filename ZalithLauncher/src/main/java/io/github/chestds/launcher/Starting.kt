package io.github.chestds.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/** Shown over the game window until Minecraft draws its first frame (in the game's own process). */
@Composable
fun GameStarting(packName: String, packDir: File) {
    // the same artwork the pack has in ChestDS
    val art = remember(packDir) { Pack(dir = packDir, name = packName, minecraft = "", loader = "Vanilla").art() }
    var progress by remember { mutableStateOf(LoadProgress.Status("Starting Minecraft", null)) }
    var seconds by remember { mutableStateOf(0) }
    LaunchedEffect(packDir) {
        val log = File(packDir, "logs/latest.log")
        val started = System.currentTimeMillis()
        val reader = LoadProgress(started)
        while (true) {
            withContext(Dispatchers.IO) { reader.read(log) }?.let { progress = it }
            seconds = ((System.currentTimeMillis() - started) / 1000).toInt()
            delay(500)
        }
    }
    DesignCanvas(TOP_WIDTH) {
        Box(Modifier.fillMaxSize().background(Ds.Panel).padding(48.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(640.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val artMod = Modifier.size(160.dp).clip(RoundedCornerShape(16.dp))
                if (art != null) FileArt(art, artMod, maxSide = 480) else ChestArt(artMod)
                T("Starting $packName", size = 28.sp, display = true, weight = 700, maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    T(progress.stage, size = 16.sp, color = Ds.Soft, weight = 600)
                    T("%d:%02d".format(seconds / 60, seconds % 60), size = 14.sp, color = Ds.Muted)
                }
                ProgressBar(-1f, Modifier.fillMaxWidth())
                T(progress.detail.orEmpty(), size = 12.sp, color = Ds.Muted, maxLines = 2)
            }
        }
    }
}

/**
 * Follows Minecraft's log while it loads and turns it into a stage ("Loading 356 mods",
 * "Loading resource packs"…) plus the latest message, for the starting screen.
 */
class LoadProgress(private val since: Long) {
    data class Status(val stage: String, val detail: String?)

    private var offset = 0L
    private var stage = "Starting Minecraft"
    private var detail: String? = null

    /** Reads what was added to [log] since last time; null when nothing changed. */
    fun read(log: File): Status? {
        // the log of an earlier run doesn't count
        if (!log.isFile || log.lastModified() < since - 2000) return null
        val added = runCatching {
            RandomAccessFile(log, "r").use { f ->
                if (f.length() < offset) offset = 0 // a new log replaced the old one
                if (f.length() == offset) return null
                f.seek(offset)
                val bytes = ByteArray((f.length() - offset).coerceAtMost(256 * 1024).toInt())
                f.readFully(bytes)
                offset += bytes.size
                String(bytes)
            }
        }.getOrNull() ?: return null
        added.lineSequence().forEach(::take)
        return Status(stage, detail)
    }

    private val line = Regex("""^\[[\d:.]+] \[([^/\]]+)/(\w+)]: (.*)$""")

    private fun take(raw: String) {
        val m = line.find(raw.trimEnd()) ?: return
        val (thread, level, text) = m.destructured
        if (level == "DEBUG" || level == "TRACE" || text.isBlank()) return
        stageFor(thread, text)?.let { stage = it }
        if (level == "INFO" || level == "WARN") detail = text.take(140)
    }

    private fun stageFor(thread: String, text: String): String? = when {
        text.startsWith("Loading Minecraft") -> Regex("""Loading (\d+) mods""").find(text)?.let { "Loading ${it.groupValues[1]} mods" } ?: "Loading mods"
        Regex("""^Loading \d+ mods:""").containsMatchIn(text) -> "Loading ${text.substringAfter("Loading ").substringBefore(' ')} mods"
        text.contains("mixin", ignoreCase = true) && stage.startsWith("Loading") && stage.endsWith("mods") -> "Preparing mods"
        thread == "Render thread" && text.startsWith("Setting user") -> "Starting the game"
        thread == "Render thread" && (text.startsWith("Initializing") || text.startsWith("Initialized")) &&
            !stage.startsWith("Loading resource") && !stage.startsWith("Building") -> "Starting mods"
        text.startsWith("Backend library") || text.contains("OpenGL", ignoreCase = true) && stage == "Starting mods" -> "Opening the game window"
        text.startsWith("Reloading ResourceManager") -> "Loading resource packs"
        text.startsWith("Created:") && text.contains("atlas") -> "Building textures"
        text.contains("Sound engine started") -> "Almost ready"
        else -> null
    }
}
