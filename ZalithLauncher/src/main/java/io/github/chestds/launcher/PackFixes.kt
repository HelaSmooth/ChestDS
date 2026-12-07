package io.github.chestds.launcher

import android.content.Context
import com.movtery.zalithlauncher.setting.GameSettings
import com.movtery.zalithlauncher.utils.platform.getMaxMemoryForSettings
import com.movtery.zalithlauncher.utils.platform.getTotalMemory
import org.json.JSONObject
import java.io.File

/**
 * Changes made to a pack right before it starts, for mods built for desktop launchers.
 * Desktop pop-up windows (Java AWT/Swing) never appear on Android: a mod that opens one
 * makes the game wait forever, so ChestDS heads those off.
 */
object PackFixes {
    private const val SYSTEM_RESERVE_MB = 7168
    private const val STEP_MB = 512

    fun beforeLaunch(context: Context, packDir: File) {
        runCatching { memorySettings(context, packDir) }
        runCatching { controlifyMixedInput(packDir) }
        runCatching { framePacing(packDir) }
    }

    /**
     * Once per pack: VSync on and a 120 fps cap. A 60 cap without VSync left one frame in ten to
     * five a whole screen refresh late on the Thor (the game's timer drifts against the 60 Hz
     * screen); with VSync the screen sets the pace, and 120 rather than unlimited saves heat.
     * Measured: 59.8 fps with 0.1% of frames late. Done once, so the player's later choices stay.
     * A pack that has never run has the game's own defaults (VSync on, 120), so it's left alone.
     */
    private fun framePacing(packDir: File) {
        val options = File(packDir, "options.txt")
        val done = File(packDir, "ZalithLauncher/chestds-frame-pacing")
        if (!options.isFile || done.isFile) return
        val lines = options.readLines()
        val out = lines.map { line ->
            when {
                line.startsWith("enableVsync:") -> "enableVsync:true"
                line.startsWith("maxFps:") -> {
                    val fps = line.substringAfter(':').trim().toIntOrNull() ?: 120
                    if (fps < 120 || fps >= 260) "maxFps:120" else line
                }
                else -> line
            }
        }
        if (out != lines) options.writeText(out.joinToString("\n", postfix = "\n"))
        done.parentFile?.mkdirs()
        done.writeText("VSync on and 120 fps cap set once by ChestDS\n")
    }

    /**
     * Controlify's Mixed Input: the controller and the touch screens (which the game sees as a
     * mouse) work side by side. Without it a touch switches Controlify to mouse-and-keyboard mode,
     * and the next controller press only switches it back: that press is lost.
     * Controlify writes its config on its first start; from then on ChestDS keeps this on.
     */
    private fun controlifyMixedInput(packDir: File) {
        for (file in listOf(File(packDir, "config/controlify/controlify.json"), File(packDir, "config/controlify.json"))) {
            if (!file.isFile) continue
            val cfg = runCatching { JSONObject(file.readText()) }.getOrNull() ?: continue
            fun turnOn(o: JSONObject): Boolean {
                var changed = false
                for (k in o.keys().asSequence().toList()) {
                    val v = o.opt(k)
                    if (k == "mixed_input" && v == false) { o.put(k, true); changed = true }
                    else if (v is JSONObject && turnOn(v)) changed = true
                }
                return changed
            }
            if (turnOn(cfg)) file.writeText(cfg.toString(2))
        }
    }

    /** Memory (MB) a pack asks for, and what ChestDS will give it on this device. */
    data class Memory(val needed: Int, val given: Int)

    /** Packs that need more than this get a warning on the home screen. */
    const val WARN_ABOVE_MB = 4096

    /** What the pack's Memory Settings config asks for on this device; null when it has none. */
    fun memory(context: Context, packDir: File): Memory? {
        val file = File(packDir, "config/memorysettings.json").takeIf { it.isFile } ?: return null
        val cfg = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return null
        val minimum = cfg.optJSONObject("minimumClient")?.optInt("minimumClient") ?: 0
        val deviceMb = (getTotalMemory(context) / (1024 * 1024)).toInt()
        // "system memory:recommended", e.g. "12000:5000": the highest row the device reaches
        val table = cfg.optJSONObject("recommendedMemory")?.optJSONArray("memory values")
        var recommended = 0
        if (table != null) for (i in 0 until table.length()) {
            val (sys, rec) = table.optString(i).split(':').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 2 } ?: continue
            if (deviceMb >= sys * 0.95) recommended = maxOf(recommended, rec)
        }
        // The pack's table is written for PCs. On a phone the game also needs ~1.5 GB outside the
        // Java heap and Android needs the rest, so leave the system at least 7 GB: a 12 GB Thor
        // gets 4096 MB. More made Android's low-memory killer stall and kill everything (BMC2 at 5000).
        val cap = ((deviceMb - SYSTEM_RESERVE_MB) / STEP_MB * STEP_MB).coerceAtLeast(2048)
        val needed = maxOf(minimum, recommended)
        if (needed <= 0) return null
        return Memory(needed, maxOf(minimum, recommended.coerceAtMost(cap)).coerceAtMost(getMaxMemoryForSettings(context)))
    }

    /**
     * "Memory Settings" (config/memorysettings.json) opens a pop-up when the game has less memory
     * than the pack's minimum. Give this pack the memory the mod recommends for this device
     * (at least its minimum), and turn its pop-up off.
     */
    private fun memorySettings(context: Context, packDir: File) {
        val file = File(packDir, "config/memorysettings.json").takeIf { it.isFile } ?: return
        val cfg = JSONObject(file.readText())
        val want = memory(context, packDir)?.given ?: return

        val configFile = File(packDir, "ZalithLauncher/version.config")
        val versionCfg = runCatching { JSONObject(configFile.readText()) }.getOrDefault(JSONObject())
        val current = versionCfg.optInt("ramAllocation", -1).takeIf { it >= 256 } ?: (GameSettings.ramAllocation.getValue() ?: 0)
        if (want > 0 && current < want) {
            versionCfg.put("ramAllocation", want)
            configFile.parentFile?.mkdirs()
            configFile.writeText(versionCfg.toString(2))
        }

        val warnings = cfg.optJSONObject("disableWarnings") ?: JSONObject().also { cfg.put("disableWarnings", it) }
        if (!warnings.optBoolean("disableWarnings")) {
            warnings.put("disableWarnings", true)
            file.writeText(cfg.toString(2))
        }
    }
}
