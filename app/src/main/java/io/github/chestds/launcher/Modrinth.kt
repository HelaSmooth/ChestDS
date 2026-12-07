package io.github.chestds.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Small client for the public Modrinth API (no account needed). */
object Modrinth {
    private const val API = "https://api.modrinth.com/v2"
    private const val AGENT = "ChestDS/" + BuildConfig.VERSION_NAME

    data class Project(
        val id: String,
        val slug: String,
        val title: String,
        val description: String,
        val iconUrl: String?,
        val downloads: Long,
        val author: String,
    )

    data class Version(
        val id: String,
        val projectId: String,
        val number: String,
        val fileUrl: String,
        val fileName: String,
        val requiredProjects: List<String>,
        /** sha1 of every file in this version, to tell whether a jar already is this version. */
        val fileHashes: Set<String> = emptySet(),
    )

    private fun open(path: String, body: JSONObject? = null): String {
        val conn = URL(API + path).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", AGENT)
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        if (body != null) {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        try {
            if (conn.responseCode !in 200..299) error("Modrinth answered ${conn.responseCode}")
            return conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun project(o: JSONObject) = Project(
        id = o.optString("project_id").ifBlank { o.optString("id") },
        slug = o.optString("slug"),
        title = o.optString("title"),
        description = o.optString("description"),
        iconUrl = o.optString("icon_url").ifBlank { null },
        downloads = o.optLong("downloads"),
        author = o.optString("author"),
    )

    private fun version(o: JSONObject): Version {
        val files = o.optJSONArray("files") ?: JSONArray()
        var file = files.optJSONObject(0)
        for (i in 0 until files.length()) if (files.optJSONObject(i)?.optBoolean("primary") == true) file = files.optJSONObject(i)
        val deps = o.optJSONArray("dependencies") ?: JSONArray()
        val required = (0 until deps.length()).mapNotNull { i ->
            deps.optJSONObject(i)?.takeIf { it.optString("dependency_type") == "required" }?.optString("project_id")?.ifBlank { null }
        }
        return Version(
            id = o.optString("id"),
            projectId = o.optString("project_id"),
            number = o.optString("version_number"),
            fileUrl = file?.optString("url").orEmpty(),
            fileName = file?.optString("filename").orEmpty(),
            requiredProjects = required,
            fileHashes = (0 until files.length()).mapNotNull { i ->
                files.optJSONObject(i)?.optJSONObject("hashes")?.optString("sha1")?.ifBlank { null }
            }.toSet(),
        )
    }

    /** type is "modpack" or "mod". For mods, results are limited to the pack's game version and loader. */
    fun search(query: String, type: String, gameVersion: String? = null, loader: String? = null, limit: Int = 30): List<Project> {
        val facets = JSONArray().put(JSONArray().put("project_type:$type"))
        if (gameVersion != null) facets.put(JSONArray().put("versions:$gameVersion"))
        if (loader != null) facets.put(JSONArray().put("categories:$loader"))
        val path = "/search?limit=$limit&index=${if (query.isBlank()) "downloads" else "relevance"}" +
            "&query=${enc(query)}&facets=${enc(facets.toString())}"
        val hits = JSONObject(open(path)).optJSONArray("hits") ?: JSONArray()
        return (0 until hits.length()).map { project(hits.getJSONObject(it)) }
    }

    fun projectDetails(id: String): Project = project(JSONObject(open("/project/${enc(id)}")))

    fun versions(projectId: String, gameVersion: String?, loader: String?): List<Version> {
        var path = "/project/${enc(projectId)}/version"
        val q = mutableListOf<String>()
        if (loader != null) q += "loaders=${enc(JSONArray().put(loader).toString())}"
        if (gameVersion != null) q += "game_versions=${enc(JSONArray().put(gameVersion).toString())}"
        if (q.isNotEmpty()) path += "?" + q.joinToString("&")
        val arr = JSONArray(open(path))
        return (0 until arr.length()).map { version(arr.getJSONObject(it)) }
    }

    /** Looks installed jars up by hash: which Modrinth version each one is. */
    fun identify(hashes: List<String>): Map<String, Version> {
        if (hashes.isEmpty()) return emptyMap()
        val body = JSONObject().put("hashes", JSONArray(hashes)).put("algorithm", "sha1")
        val res = JSONObject(open("/version_files", body))
        return res.keys().asSequence().associateWith { version(res.getJSONObject(it)) }
    }

    /** Newest compatible version for each installed jar's hash (only entries that differ are updates). */
    fun latest(hashes: List<String>, gameVersion: String, loader: String): Map<String, Version> {
        if (hashes.isEmpty()) return emptyMap()
        val body = JSONObject().put("hashes", JSONArray(hashes)).put("algorithm", "sha1")
            .put("loaders", JSONArray().put(loader)).put("game_versions", JSONArray().put(gameVersion))
        val res = JSONObject(open("/version_files/update", body))
        return res.keys().asSequence().associateWith { version(res.getJSONObject(it)) }
    }

    fun download(url: String, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", AGENT)
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode !in 200..299) error("Download failed (${conn.responseCode})")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }

    fun sha1(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
