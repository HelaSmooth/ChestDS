package io.github.chestds.launcher

import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * The shared game folder. Zalith runs from it (added in Zalith as a game path),
 * ChestDS reads and edits it. Zalith keeps each version isolated:
 * versions/<pack>/mods, versions/<pack>/saves, versions/<pack>/screenshots.
 */
val GAME_DIR: File get() = File(Environment.getExternalStorageDirectory(), "ChestDS/.minecraft")

data class ModFile(
    val file: File,
    val enabled: Boolean,
    val name: String,
    val version: String,
)

data class World(val dir: File, val name: String, val lastPlayed: Long, val icon: File?)

data class Pack(
    val dir: File,
    val name: String,
    val minecraft: String,
    val loader: String,
) {
    val modsDir get() = File(dir, "mods")
    val savesDir get() = File(dir, "saves")

    fun mods(): List<ModFile> = modsDir.listFiles().orEmpty()
        .filter { it.isFile && (it.name.endsWith(".jar") || it.name.endsWith(".jar.disabled")) }
        .map { ModMeta.read(it) }
        .sortedWith(compareBy({ !it.enabled }, { it.name.lowercase() }))

    fun worlds(): List<World> = savesDir.listFiles().orEmpty()
        .filter { it.isDirectory && File(it, "level.dat").isFile }
        .map { dir ->
            World(
                dir = dir,
                name = dir.name,
                lastPlayed = maxOf(File(dir, "level.dat").lastModified(), File(dir, "session.lock").lastModified()),
                icon = File(dir, "icon.png").takeIf { it.isFile },
            )
        }
        .sortedByDescending { it.lastPlayed }

    /** Newest screenshot, used as the pack's artwork. */
    fun latestScreenshot(): File? = File(dir, "screenshots").listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".png") }
        .maxByOrNull { it.lastModified() }
}

/** Reads a mod's display name and version from the jar's fabric.mod.json (cached). */
object ModMeta {
    private data class Key(val path: String, val modified: Long)
    private val cache = ConcurrentHashMap<Key, Pair<String, String>>()

    fun read(file: File): ModFile {
        val enabled = file.name.endsWith(".jar")
        val baseName = file.name.removeSuffix(".disabled").removeSuffix(".jar")
        val (name, version) = cache.getOrPut(Key(file.path, file.lastModified())) {
            runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("fabric.mod.json") ?: zip.getEntry("quilt.mod.json")
                    if (entry == null) baseName to "" else {
                        val json = JSONObject(zip.getInputStream(entry).bufferedReader().readText())
                        val loader = json.optJSONObject("quilt_loader")
                        val meta = loader?.optJSONObject("metadata")
                        val n = json.optString("name").ifBlank { meta?.optString("name").orEmpty() }.ifBlank { baseName }
                        val v = json.optString("version").ifBlank { loader?.optString("version").orEmpty() }
                        n to (if (v.startsWith("$")) "" else v)
                    }
                }
            }.getOrDefault(baseName to "")
        }
        return ModFile(file, enabled, name, version)
    }
}

object PackRepository {
    fun scan(): List<Pack> = File(GAME_DIR, "versions").listFiles().orEmpty()
        .filter { it.isDirectory && File(it, "${it.name}.json").isFile }
        .map(::readPack)
        .sortedByDescending { pack -> pack.worlds().firstOrNull()?.lastPlayed ?: pack.dir.lastModified() }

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
        if (minecraft.isBlank() || minecraft == dir.name) minecraft = dir.name.substringBefore(' ')
        return Pack(dir = dir, name = dir.name, minecraft = minecraft, loader = loader)
    }

    /** Turns a mod on or off the way Zalith does: a ".disabled" suffix on the jar. */
    fun setEnabled(mod: ModFile, enabled: Boolean): Boolean {
        if (mod.enabled == enabled) return true
        val parent = mod.file.parentFile ?: return false
        val target = if (enabled) File(parent, mod.file.name.removeSuffix(".disabled"))
        else File(parent, mod.file.name + ".disabled")
        return mod.file.renameTo(target)
    }
}
