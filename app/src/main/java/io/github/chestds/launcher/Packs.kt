package io.github.chestds.launcher

import android.os.Environment
import org.json.JSONObject
import java.io.File

/** The shared game folder. Zalith runs from it (added as a game path); ChestDS reads and edits it. */
val GAME_DIR: File get() = File(Environment.getExternalStorageDirectory(), "ChestDS/.minecraft")

data class ModFile(val file: File, val enabled: Boolean) {
    val displayName: String
        get() = file.name.removeSuffix(".disabled").removeSuffix(".jar")
}

data class World(val dir: File, val name: String, val lastPlayed: Long, val icon: File?)

data class Pack(
    val dir: File,
    val name: String,
    val minecraft: String,
    val loader: String,
) {
    val modsDir get() = File(dir, "mods")
    val savesDir get() = File(dir, "saves")

    fun mods(): List<ModFile> {
        val inMods = modsDir.listFiles().orEmpty()
            .filter { it.isFile && (it.name.endsWith(".jar") || it.name.endsWith(".jar.disabled")) }
            .map { ModFile(it, enabled = it.name.endsWith(".jar")) }
        return inMods.sortedWith(compareBy({ !it.enabled }, { it.displayName.lowercase() }))
    }

    fun worlds(): List<World> = savesDir.listFiles().orEmpty()
        .filter { it.isDirectory }
        .map { dir ->
            val level = File(dir, "level.dat")
            World(
                dir = dir,
                name = dir.name,
                lastPlayed = maxOf(level.lastModified(), dir.lastModified()),
                icon = File(dir, "icon.png").takeIf { it.isFile },
            )
        }
        .sortedByDescending { it.lastPlayed }
}

object PackRepository {
    fun scan(): List<Pack> {
        val versions = File(GAME_DIR, "versions")
        return versions.listFiles().orEmpty()
            .filter { it.isDirectory && File(it, "${it.name}.json").isFile }
            .map { dir -> readPack(dir) }
            .sortedByDescending { it.dir.lastModified() }
    }

    private fun readPack(dir: File): Pack {
        var minecraft = ""
        var loader = "Vanilla"
        runCatching {
            val json = JSONObject(File(dir, "${dir.name}.json").readText())
            minecraft = json.optString("inheritsFrom").ifBlank { json.optString("id") }
            val libs = json.optJSONArray("libraries")
            if (libs != null) for (i in 0 until libs.length()) {
                val name = libs.optJSONObject(i)?.optString("name").orEmpty()
                when {
                    name.startsWith("net.fabricmc:fabric-loader:") -> loader = "Fabric " + name.substringAfterLast(':')
                    name.startsWith("org.quiltmc:quilt-loader:") -> loader = "Quilt " + name.substringAfterLast(':')
                    name.startsWith("net.neoforged:neoforge:") -> loader = "NeoForge " + name.substringAfterLast(':')
                    name.startsWith("net.minecraftforge:forge:") -> loader = "Forge " + name.substringAfterLast(':').substringAfter('-')
                }
            }
        }
        if (minecraft.isBlank()) minecraft = dir.name.substringBefore(' ')
        return Pack(dir = dir, name = dir.name, minecraft = minecraft, loader = loader)
    }

    /** Turns a mod on or off the way Zalith does it: a ".disabled" suffix on the jar. */
    fun setEnabled(mod: ModFile, enabled: Boolean): Boolean {
        if (mod.enabled == enabled) return true
        val target = if (enabled) File(mod.file.parentFile, mod.file.name.removeSuffix(".disabled"))
        else File(mod.file.parentFile, mod.file.name + ".disabled")
        return mod.file.renameTo(target)
    }
}
