package io.github.chestds.launcher

import org.json.JSONArray
import java.io.File
import java.util.Properties

/** What the pack screen's bottom list shows: L1/R1 switch between them. */
enum class Content(val label: String, val modrinthType: String, val folder: String, val noun: String) {
    MODS("Mods", "mod", "mods", "mods"),
    RESOURCES("Resource packs", "resourcepack", "resourcepacks", "resource packs"),
    SHADERS("Shaders", "shader", "shaderpacks", "shaders"),
}

/** A resource pack or shader pack in a pack's folder (a .zip or a folder). */
data class PackFile(val file: File, val name: String, val enabled: Boolean)

/**
 * Resource packs and shaders of one pack. The game reads them from the pack's own folder
 * (versions/<pack>/resourcepacks, versions/<pack>/shaderpacks).
 * - Resource packs are on when options.txt lists them in resourcePacks.
 * - One shader is on at a time: Iris's config (config/iris.properties; Oculus on Forge).
 */
object Extras {
    fun list(pack: Pack, kind: Content): List<PackFile> {
        val dir = File(pack.dir, kind.folder)
        val files = dir.listFiles().orEmpty()
            .filter { (it.isFile && it.name.endsWith(".zip", ignoreCase = true)) || (it.isDirectory && !it.name.startsWith(".")) }
        return when (kind) {
            Content.RESOURCES -> {
                val on = resourcePacks(pack)
                files.map { PackFile(it, it.name.removeSuffix(".zip"), "file/${it.name}" in on) }
            }
            Content.SHADERS -> {
                val current = shader(pack)
                files.map { PackFile(it, it.name.removeSuffix(".zip"), it.name == current) }
            }
            Content.MODS -> emptyList()
        }.sortedWith(compareBy({ !it.enabled }, { it.name.lowercase() }))
    }

    // ---- resource packs: options.txt ----

    private fun options(pack: Pack) = File(pack.dir, "options.txt")

    private fun resourcePacks(pack: Pack): List<String> {
        val line = options(pack).takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("resourcePacks:") } ?: return emptyList()
        return runCatching { JSONArray(line.substringAfter(':')).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
    }

    /** Turns a resource pack on (top of the list, above the game's own) or off. */
    fun setResourcePack(pack: Pack, file: PackFile, on: Boolean) {
        val id = "file/${file.file.name}"
        val list = resourcePacks(pack).ifEmpty { listOf("vanilla") }.filter { it != id }.toMutableList()
        if (on) list += id // later entries are drawn on top
        val value = "resourcePacks:" + JSONArray(list).toString().replace("\\/", "/")
        val f = options(pack)
        val lines = if (f.isFile) f.readLines().toMutableList() else mutableListOf()
        val i = lines.indexOfFirst { it.startsWith("resourcePacks:") }
        if (i >= 0) lines[i] = value else lines += value
        // a pack the game once flagged as incompatible stays off unless it's cleared from this list too
        val j = lines.indexOfFirst { it.startsWith("incompatibleResourcePacks:") }
        if (j >= 0) {
            val bad = runCatching { JSONArray(lines[j].substringAfter(':')).let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrDefault(emptyList())
            if (on) lines[j] = "incompatibleResourcePacks:" + JSONArray(bad.filter { it != id }).toString().replace("\\/", "/")
        }
        f.writeText(lines.joinToString("\n") + "\n")
    }

    // ---- shaders: Iris / Oculus config ----

    private fun shaderConfig(pack: Pack): File {
        val oculus = File(pack.dir, "config/oculus.properties")
        return if (pack.loaderId == "forge" || oculus.isFile) oculus else File(pack.dir, "config/iris.properties")
    }

    private fun readConfig(pack: Pack): Properties = Properties().apply {
        shaderConfig(pack).takeIf { it.isFile }?.inputStream()?.use { load(it) }
    }

    /** File name of the shader in use, or null when shaders are off. */
    fun shader(pack: Pack): String? {
        val p = readConfig(pack)
        if (p.getProperty("enableShaders", "false") != "true") return null
        return p.getProperty("shaderPack")?.ifBlank { null }
    }

    /** Uses [file] as the shader, or turns shaders off with null. */
    fun setShader(pack: Pack, file: PackFile?) {
        val f = shaderConfig(pack)
        val p = readConfig(pack)
        if (file != null) p.setProperty("shaderPack", file.file.name)
        p.setProperty("enableShaders", (file != null).toString())
        f.parentFile?.mkdirs()
        f.outputStream().use { p.store(it, "This file stores configuration options for Iris") }
    }

    /** The shader mod a pack needs: Iris (Fabric, Quilt, NeoForge) or Oculus (Forge); null for vanilla. */
    fun shaderMod(pack: Pack): String? = when (pack.loaderId) {
        "fabric", "quilt", "neoforge" -> "iris"
        "forge" -> "oculus"
        else -> null
    }
}
