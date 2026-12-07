package io.github.chestds.launcher

import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Packs from Modrinth can't include mods that are only on CurseForge. Some (Better MC and other
 * packs using "Missing Mods Checker") list them in config/missing_mods_checker.json and, on a PC,
 * open a desktop window to download them. That window can't appear on Android and the game waits
 * for it forever, so ChestDS downloads the listed files itself before the game starts.
 */
object CurseForgeFiles {
    data class Needed(val name: String, val fileName: String, val fileId: Long, val pageUrl: String, val target: File)

    private fun listFile(pack: File) = File(pack, "config/missing_mods_checker.json")

    /** Files the pack lists that aren't in its folders yet. */
    fun missing(pack: File): List<Needed> {
        val list = listFile(pack).takeIf { it.isFile } ?: return emptyList()
        val arr = runCatching { JSONArray(list.readText()) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val fileName = o.optString("pattern").ifBlank { return@mapNotNull null }
            val url = o.optString("url")
            val id = url.substringAfterLast('/').toLongOrNull() ?: return@mapNotNull null
            val dest = o.optString("destination").ifBlank { "mods" }
            val dir = File(pack, dest)
            // a file the player turned off still counts as there
            if (File(dir, fileName).exists() || File(dir, "$fileName.disabled").exists()) return@mapNotNull null
            Needed(o.optString("displayName").ifBlank { fileName }, fileName, id, url, File(dir, fileName))
        }
    }

    /**
     * Downloads every missing file; [onStep] reports "name" and its number. Returns the names that
     * couldn't be downloaded (empty when everything is there now).
     */
    fun fetch(pack: File, onStep: (name: String, index: Int, total: Int) -> Unit = { _, _, _ -> }): List<String> {
        val todo = missing(pack)
        val failed = mutableListOf<String>()
        todo.forEachIndexed { i, f ->
            onStep(f.name, i + 1, todo.size)
            val ok = cdnUrls(f).any { url -> runCatching { download(url, f.target) }.isSuccess }
            if (!ok) failed += f.name
        }
        return failed
    }

    /** CurseForge's public file servers: files/<id / 1000>/<id % 1000>/<file name>. */
    private fun cdnUrls(f: Needed): List<String> {
        val name = URLEncoder.encode(f.fileName, "UTF-8").replace("+", "%20")
        val path = "files/${f.fileId / 1000}/${f.fileId % 1000}/$name"
        return listOf("https://mediafilez.forgecdn.net/$path", "https://edge.forgecdn.net/$path")
    }

    private fun download(url: String, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "ChestDS/$CHESTDS_VERSION")
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        if (tmp.length() == 0L) { tmp.delete(); error("empty file") }
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }
}
