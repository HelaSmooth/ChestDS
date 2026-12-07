package io.github.chestds.launcher

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.setting.RendererSettings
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
/** ChestDS's own version (the app's versionName is the engine's). */
const val CHESTDS_VERSION = "0.2.0"

/** Modrinth icon saved for packs installed from Get packs. */
const val PACK_ICON = ".chestds/icon.png"
const val BRIDGE_ID = "controlify_android_bridge"
private const val BRIDGE_ASSET = "builtin/controlify-android-bridge-0.3.0.jar"
const val COMPANION_ID = "chestds_companion"
private const val COMPANION_ASSET = "builtin/chestds-companion.jar"

data class ModFile(
    val file: File,
    val enabled: Boolean,
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val authors: List<String>,
    val depends: List<String>,
    /** Mod id -> version rules this mod refuses to run with (fabric.mod.json "breaks"). */
    val breaks: Map<String, List<String>>,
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
                lastPlayed = WorldReader.lastPlayed(dir),
                icon = File(dir, "icon.png").takeIf { it.isFile },
            )
        }
        .sortedByDescending { it.lastPlayed }

    /** Newest screenshot, used as the pack's artwork; then Zalith's version icon. */
    fun art(): File? = File(dir, "screenshots").listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".png") }
        .maxByOrNull { it.lastModified() }
        ?: File(dir, "ZalithLauncher/VersionIcon.png").takeIf { it.isFile }
        ?: File(dir, PACK_ICON).takeIf { it.isFile }

    /** The renderer set for this pack, or the engine's default, by name (e.g. "MobileGlues"). */
    fun renderer(): String {
        val own = runCatching { JSONObject(File(dir, "ZalithLauncher/version.config").readText()).optString("renderer") }
            .getOrNull().orEmpty()
        val id = own.ifBlank { RendererSettings.renderer.getValue() }
        Renderers.init()
        val name = Renderers.getRenderers().firstOrNull { it.getUniqueIdentifier() == id || it.getRendererId() == id }
            ?.getRendererName() ?: Renderers.getRenderers().firstOrNull()?.getRendererName() ?: "default"
        return if (own.isBlank()) "$name (default)" else name
    }
}

/** Reads a mod's details from the jar's fabric.mod.json / quilt.mod.json (cached by file + time). */
object ModMeta {
    private data class Key(val path: String, val modified: Long)
    private val cache = ConcurrentHashMap<Key, ModFile>()

    fun read(file: File): ModFile = cache.getOrPut(Key(file.path, file.lastModified())) { parse(file) }

    private fun keys(o: JSONObject?): List<String> = o?.keys()?.asSequence()?.toList().orEmpty()

    /** {"iris": "<1.8.0"} or {"iris": ["<1.8", ">2"]} -> id to rules. */
    private fun rules(o: JSONObject?): Map<String, List<String>> = keys(o).associateWith { k ->
        when (val v = o!!.opt(k)) {
            is org.json.JSONArray -> (0 until v.length()).map { v.optString(it) }
            else -> listOf(v?.toString() ?: "*")
        }
    }

    /**
     * Ids of the mods a jar bundles inside itself (fabric.mod.json "jars", usually META-INF/jars).
     * Fabric loads those too, so they count as installed.
     */
    private fun nested(json: JSONObject, depth: Int = 0, entry: (String) -> ByteArray?): List<String> {
        if (depth > 2) return emptyList()
        val jars = json.optJSONArray("jars") ?: return emptyList()
        return (0 until jars.length()).flatMap { i ->
            val bytes = jars.optJSONObject(i)?.optString("file")?.let(entry) ?: return@flatMap emptyList()
            runCatching {
                val files = HashMap<String, ByteArray>()
                java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.name == "fabric.mod.json" || e.name.endsWith(".jar")) files[e.name] = z.readBytes()
                    }
                }
                val inner = JSONObject(String(files["fabric.mod.json"] ?: return@runCatching emptyList<String>()))
                val provides = inner.optJSONArray("provides")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                listOf(inner.optString("id")).filter { it.isNotBlank() } + provides + nested(inner, depth + 1) { files[it] }
            }.getOrDefault(emptyList())
        }
    }

    private fun parse(file: File): ModFile {
        val enabled = file.name.endsWith(".jar")
        val baseName = file.name.removeSuffix(".disabled").removeSuffix(".jar")
        val fallback = ModFile(file, enabled, baseName, baseName, "", "", emptyList(), emptyList(), emptyMap(), emptyList())
        return runCatching {
            ZipFile(file).use { zip ->
                zip.getEntry("fabric.mod.json")?.let { e ->
                    val j = JSONObject(zip.getInputStream(e).bufferedReader().readText())
                    val authors = j.optJSONArray("authors")?.let { a ->
                        (0 until a.length()).map { a.optJSONObject(it)?.optString("name") ?: a.optString(it) }
                    }.orEmpty()
                    val provides = j.optJSONArray("provides")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty() +
                        nested(j) { path -> zip.getEntry(path)?.let { zip.getInputStream(it).readBytes() } }
                    return@use fallback.copy(
                        id = j.optString("id").ifBlank { baseName },
                        name = j.optString("name").ifBlank { j.optString("id").ifBlank { baseName } },
                        version = j.optString("version").takeUnless { it.startsWith("$") }.orEmpty(),
                        description = j.optString("description"),
                        authors = authors.filter { it.isNotBlank() },
                        depends = keys(j.optJSONObject("depends")),
                        breaks = rules(j.optJSONObject("breaks")),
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
        // real ids win over bundled copies, and mods that are on win over ones that are off
        val order = mods.sortedByDescending { it.enabled }
        order.forEach { m -> byId.putIfAbsent(m.id, m) }
        order.forEach { m -> m.provides.forEach { byId.putIfAbsent(it, m) } }
        val out = HashMap<File, String>()
        /** Does [other] (installed) match one of [m]'s "breaks" rules for it? */
        fun clashes(m: ModFile, other: ModFile): Boolean {
            if (other === m || !other.enabled) return false
            val rules = m.breaks[other.id] ?: other.provides.firstNotNullOfOrNull { m.breaks[it] } ?: return false
            return rules.any { VersionRule.matches(it, other.version) }
        }
        for (m in mods) {
            val note = when {
                m.id == BRIDGE_ID || m.id == COMPANION_ID -> listOf(m.version, "built in").filter { it.isNotBlank() }.joinToString(" · ")
                m.enabled -> {
                    val clash = mods.firstOrNull { clashes(m, it) } ?: mods.firstOrNull { o -> o.enabled && clashes(o, m.copy(enabled = true)) }
                    val needs = m.depends.filter { it !in PLATFORM_IDS && !it.startsWith("fabric-") && it !in m.provides }.mapNotNull { id -> byId[id] ?: missing(id) }
                    when {
                        clash != null -> "clashes with ${clash.name}"
                        needs.any { it.file.path.isEmpty() || !it.enabled } -> "needs ${needs.first { it.file.path.isEmpty() || !it.enabled }.name} ✗"
                        needs.isNotEmpty() -> "needs ${needs.first().name} ✓"
                        else -> m.version
                    }
                }
                else -> {
                    val clash = mods.firstOrNull { clashes(m, it) } ?: mods.firstOrNull { o -> o.enabled && clashes(o, m.copy(enabled = true)) }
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

    private fun missing(id: String) = ModFile(File(""), false, id, id, "", "", emptyList(), emptyList(), emptyMap(), emptyList())
}

object PackRepository {
    fun scan(): List<Pack> = File(GAME_DIR, "versions").listFiles().orEmpty()
        .filter { it.isDirectory && File(it, "${it.name}.json").isFile }
        .map(::readPack)
        .sortedByDescending { pack -> pack.worlds().firstOrNull()?.lastPlayed ?: pack.dir.lastModified() }

    fun readPack(dir: File): Pack {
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

    /**
     * Puts ChestDS's companion mod (map, inventory, recipes and chat on the bottom screen) in
     * Fabric 26.3 packs, replacing an older copy. Returns true if the mods folder changed.
     */
    fun ensureCompanion(context: Context, pack: Pack): Boolean {
        if (!pack.minecraft.startsWith("26.3") || pack.loaderId != "fabric") return false
        return runCatching {
            val bundled = context.assets.open(COMPANION_ASSET).use { it.readBytes() }
            val target = File(pack.modsDir, "chestds-companion.jar")
            if (target.isFile && target.readBytes().contentEquals(bundled)) return false
            pack.modsDir.listFiles()?.filter { it.name.startsWith("chestds-companion") && it.name.endsWith(".jar") }?.forEach { it.delete() }
            target.writeBytes(bundled)
            true
        }.getOrDefault(false)
    }
}

/** Fabric version rules: "*", "1.2.3", ">=1.2", "<1.8.0", "~1.2", "^1.2", "1.2.x". */
object VersionRule {
    fun matches(rule: String, version: String): Boolean {
        val r = rule.trim()
        if (r == "*" || r.isEmpty()) return true
        if (version.isBlank()) return false
        // a space-separated rule (">=1.0 <2.0") must match every part
        if (' ' in r) return r.split(' ').filter { it.isNotBlank() }.all { matches(it, version) }
        val op = listOf(">=", "<=", ">", "<", "=", "~", "^").firstOrNull { r.startsWith(it) } ?: ""
        val target = r.removePrefix(op).removeSuffix(".x").removeSuffix(".*")
        val c = compare(version, target)
        return when (op) {
            ">=" -> c >= 0
            "<=" -> c <= 0
            ">" -> c > 0
            "<" -> c < 0
            "~", "^" -> c >= 0 && version.startsWith(target.substringBefore('.'))
            else -> if (r.endsWith(".x") || r.endsWith(".*")) version.startsWith(target) else c == 0
        }
    }

    private fun compare(a: String, b: String): Int {
        val x = a.substringBefore('+').split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.substringBefore('+').split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }
}
