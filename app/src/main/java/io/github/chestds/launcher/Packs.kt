package io.github.chestds.launcher

import android.content.Context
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
val CHESTDS_DIR: File get() = File(Environment.getExternalStorageDirectory(), "ChestDS")
val GAME_DIR: File get() = File(CHESTDS_DIR, ".minecraft")
val BACKUP_DIR: File get() = File(CHESTDS_DIR, "backups")
val DOWNLOAD_DIR: File get() = File(CHESTDS_DIR, "downloads")

/** Mod ids that are part of the loader or the game, never shown as "needs ...". */
private val PLATFORM_IDS = setOf("minecraft", "java", "fabricloader", "fabric", "fabric-api", "quilt_loader", "quilted_fabric_api")
const val BRIDGE_ID = "controlify_android_bridge"
private const val BRIDGE_ASSET = "builtin/controlify-android-bridge-0.3.0.jar"

data class ModFile(
    val file: File,
    val enabled: Boolean,
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val authors: List<String>,
    val depends: List<String>,
    val breaks: List<String>,
    val provides: List<String>,
)

data class World(val dir: File, val name: String, val lastPlayed: Long, val icon: File?)

data class Pack(
    val dir: File,
    val name: String,
    val minecraft: String,
    val loader: String,
    /** Mods turned on, counted when the pack list was read. */
    val modCount: Int = 0,
) {
    val modsDir get() = File(dir, "mods")
    val savesDir get() = File(dir, "saves")
    /** "fabric", "quilt", "neoforge", "forge" or null for vanilla — Modrinth's loader names. */
    val loaderId: String? get() = loader.substringBefore(' ').lowercase().takeIf { it != "vanilla" }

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

    /** Newest screenshot, used as the pack's artwork; then Zalith's version icon. */
    fun art(): File? = File(dir, "screenshots").listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".png") }
        .maxByOrNull { it.lastModified() }
        ?: File(dir, "ZalithLauncher/VersionIcon.png").takeIf { it.isFile }

    /** The renderer chosen for this version in Zalith, or Zalith's global default. */
    fun renderer(): String {
        val id = runCatching { JSONObject(File(dir, "ZalithLauncher/version.config").readText()).optString("renderer") }.getOrNull()
        return RENDERERS[id] ?: if (id.isNullOrBlank()) "Zalith default" else id
    }

    companion object {
        val RENDERERS = mapOf(
            "gallium_freedreno" to "Freedreno (Adreno)",
            "opengles2" to "GL4ES",
            "opengles3_desktopgl_zink_kopper" to "Kopper Zink",
            "opengles3_mobileglues" to "MobileGlues",
            "opengles3" to "Krypton Wrapper",
            "gallium_panfrost" to "Panfrost (Mali)",
            "gallium_virgl" to "VirGLRenderer",
        )
    }
}

/** Reads a mod's details from the jar's fabric.mod.json / quilt.mod.json (cached by file + time). */
object ModMeta {
    private data class Key(val path: String, val modified: Long)
    private val cache = ConcurrentHashMap<Key, ModFile>()

    fun read(file: File): ModFile = cache.getOrPut(Key(file.path, file.lastModified())) { parse(file) }

    private fun keys(o: JSONObject?): List<String> = o?.keys()?.asSequence()?.toList().orEmpty()

    private fun parse(file: File): ModFile {
        val enabled = file.name.endsWith(".jar")
        val baseName = file.name.removeSuffix(".disabled").removeSuffix(".jar")
        val fallback = ModFile(file, enabled, baseName, baseName, "", "", emptyList(), emptyList(), emptyList(), emptyList())
        return runCatching {
            ZipFile(file).use { zip ->
                zip.getEntry("fabric.mod.json")?.let { e ->
                    val j = JSONObject(zip.getInputStream(e).bufferedReader().readText())
                    val authors = j.optJSONArray("authors")?.let { a ->
                        (0 until a.length()).map { a.optJSONObject(it)?.optString("name") ?: a.optString(it) }
                    }.orEmpty()
                    val provides = j.optJSONArray("provides")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                    return@use fallback.copy(
                        id = j.optString("id").ifBlank { baseName },
                        name = j.optString("name").ifBlank { j.optString("id").ifBlank { baseName } },
                        version = j.optString("version").takeUnless { it.startsWith("$") }.orEmpty(),
                        description = j.optString("description"),
                        authors = authors.filter { it.isNotBlank() },
                        depends = keys(j.optJSONObject("depends")),
                        breaks = keys(j.optJSONObject("breaks")) + keys(j.optJSONObject("conflicts")),
                        provides = provides,
                    )
                }
                zip.getEntry("quilt.mod.json")?.let { e ->
                    val q = JSONObject(zip.getInputStream(e).bufferedReader().readText()).optJSONObject("quilt_loader")
                    val meta = q?.optJSONObject("metadata")
                    return@use fallback.copy(
                        id = q?.optString("id").orEmpty().ifBlank { baseName },
                        name = meta?.optString("name").orEmpty().ifBlank { baseName },
                        version = q?.optString("version").orEmpty().takeUnless { it.startsWith("$") }.orEmpty(),
                        description = meta?.optString("description").orEmpty(),
                    )
                }
                fallback
            }
        }.getOrDefault(fallback)
    }
}

/** The short grey note after a mod's name in the mod list, as in the mockup. */
object ModNotes {
    fun notes(mods: List<ModFile>): Map<File, String> {
        val byId = HashMap<String, ModFile>()
        mods.forEach { m -> byId[m.id] = m; m.provides.forEach { byId.putIfAbsent(it, m) } }
        val out = HashMap<File, String>()
        for (m in mods) {
            val note = when {
                m.id == BRIDGE_ID -> listOf(m.version, "built in").filter { it.isNotBlank() }.joinToString(" · ")
                m.enabled -> {
                    val clash = m.breaks.mapNotNull { byId[it] }.firstOrNull { it.enabled && it !== m }
                    val needs = m.depends.filter { it !in PLATFORM_IDS && !it.startsWith("fabric-") }.mapNotNull { id -> byId[id] ?: missing(id) }
                    when {
                        clash != null -> "clashes with ${clash.name}"
                        needs.any { it.file.path.isEmpty() || !it.enabled } -> "needs ${needs.first { it.file.path.isEmpty() || !it.enabled }.name} ✗"
                        needs.isNotEmpty() -> "needs ${needs.first().name} ✓"
                        else -> m.version
                    }
                }
                else -> {
                    val clash = m.breaks.mapNotNull { byId[it] }.firstOrNull { it.enabled && it !== m }
                        ?: mods.firstOrNull { o -> o.enabled && o !== m && (m.id in o.breaks) }
                    val neededBy = mods.filter { o -> o !== m && (m.id in o.depends || m.provides.any { it in o.depends }) }
                    when {
                        clash != null -> "clashes with ${clash.name}"
                        neededBy.isNotEmpty() && neededBy.none { it.enabled } -> "only needed by ${neededBy.first().name}"
                        else -> m.version
                    }
                }
            }
            out[m.file] = note
        }
        return out
    }

    private fun missing(id: String) = ModFile(File(""), false, id, id, "", "", emptyList(), emptyList(), emptyList(), emptyList())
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
            // Zalith writes merged version files; the real versions are listed under launchFor
            json.optJSONObject("launchFor")?.optJSONArray("infos")?.let { infos ->
                for (i in 0 until infos.length()) {
                    val info = infos.optJSONObject(i) ?: continue
                    if (info.optString("name") == "Minecraft") minecraft = info.optString("version").ifBlank { minecraft }
                }
            }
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
        val modCount = File(dir, "mods").listFiles().orEmpty().count { it.isFile && it.name.endsWith(".jar") }
        return Pack(dir = dir, name = dir.name, minecraft = minecraft, loader = loader, modCount = modCount)
    }

    /** Turns a mod on or off the way Zalith does: a ".disabled" suffix on the jar. */
    fun setEnabled(mod: ModFile, enabled: Boolean): Boolean {
        if (mod.enabled == enabled) return true
        val parent = mod.file.parentFile ?: return false
        val target = if (enabled) File(parent, mod.file.name.removeSuffix(".disabled"))
        else File(parent, mod.file.name + ".disabled")
        return mod.file.renameTo(target)
    }

    /**
     * Packs on Minecraft 26.3 with Controlify get the controller bridge mod (bundled with
     * ChestDS) so the Thor's controller works in every menu.
     */
    fun ensureBridge(context: Context, pack: Pack, mods: List<ModFile>): Boolean {
        if (!pack.minecraft.startsWith("26.3") || pack.loaderId != "fabric") return false
        if (mods.none { it.id == "controlify" }) return false
        if (mods.any { it.id == BRIDGE_ID }) return false
        return runCatching {
            val target = File(pack.modsDir, BRIDGE_ASSET.substringAfterLast('/'))
            context.assets.open(BRIDGE_ASSET).use { input -> target.outputStream().use { input.copyTo(it) } }
            true
        }.getOrDefault(false)
    }
}
