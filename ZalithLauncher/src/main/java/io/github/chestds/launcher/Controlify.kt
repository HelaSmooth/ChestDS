package io.github.chestds.launcher

import java.io.File

/** Installs a mod from Modrinth with the mods it requires, skipping any the pack already has. */
object ModInstall {
    /** Returns the jars that were added. */
    @Synchronized
    fun installChain(pack: Pack, rootId: String, skipRootVersions: Set<String> = emptySet()): List<File> {
        val have = pack.mods().flatMap { modIds(it.file) }.toMutableSet()
        // Modrinth tags most Quilt-compatible mods as Fabric
        val loader = if (pack.loaderId == "quilt") "fabric" else pack.loaderId
        val queue = ArrayDeque(listOf(rootId))
        val seen = HashSet<String>()
        val added = mutableListOf<File>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!seen.add(id)) continue
            val v = Modrinth.versions(id, pack.minecraft, loader).firstOrNull { id != rootId || it.id !in skipRootVersions }
                ?: if (id == rootId) error("no version for Minecraft ${pack.minecraft}") else continue
            // staged outside mods/, so a half-checked jar is never loaded
            val part = File(File(pack.dir, "ZalithLauncher/staging"), v.fileName)
            part.delete()
            Modrinth.download(v.fileUrl, part)
            // the jar's own mod id decides whether the pack has it already (slugs often differ)
            // its own id decides; the libraries it bundles may well be in the pack already
            val ids = modIds(part)
            if (ids.firstOrNull() in have || File(pack.modsDir, v.fileName).exists() || File(pack.modsDir, v.fileName + ".disabled").exists()) {
                part.delete(); continue
            }
            val jar = File(pack.modsDir, v.fileName)
            if (!part.renameTo(jar)) { part.copyTo(jar, overwrite = true); part.delete() }
            have += ids
            added += jar
            queue.addAll(v.requiredProjects)
        }
        return added
    }

    private val tomlModId = Regex("""modId\s*=\s*"([^"]+)"""")

    /** Mod ids in a jar: Fabric/Quilt metadata (with what it provides or bundles), else NeoForge/Forge mods.toml. */
    fun modIds(jar: File): List<String> {
        val meta = runCatching { ModMeta.read(jar) }.getOrNull()
        val baseName = jar.name.removeSuffix(".disabled").removeSuffix(".jar")
        if (meta != null && meta.id != baseName) {
            return listOf(meta.id) + meta.provides
        }
        return runCatching {
            java.util.zip.ZipFile(jar).use { zip ->
                val entry = zip.getEntry("META-INF/neoforge.mods.toml") ?: zip.getEntry("META-INF/mods.toml") ?: return@use emptyList()
                tomlModId.findAll(zip.getInputStream(entry).bufferedReader().readText()).map { it.groupValues[1] }.toList()
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Every modded pack gets Controlify, so the Thor's controller works in menus and in game.
 * Skipped for vanilla and Forge (no Controlify there), packs with another controller mod,
 * and for a few days after Modrinth had no Controlify for the pack's Minecraft version.
 *
 * If a Controlify that ChestDS added crashes the pack, it's removed and the next Play tries the
 * next older release, up to [MAX_TRIES] releases; after that Controlify stays off in that pack.
 */
object ControlifyAuto {
    private const val PROJECT = "controlify"
    private val CONTROLLER_MODS = setOf("controlify", "controllable", "midnightcontrols", "lambdacontrols")
    private const val RETRY_MS = 3L * 24 * 60 * 60 * 1000
    const val MAX_TRIES = 4

    private fun marker(pack: Pack) = File(pack.dir, "ZalithLauncher/chestds-no-controlify")
    /** What ChestDS added: "version=<Modrinth version id>", then the jars, one per line. */
    private fun addedList(packDir: File) = File(packDir, "ZalithLauncher/chestds-added-controlify")
    /** Controlify releases (Modrinth version ids) that crashed this pack, one per line. */
    private fun failedList(packDir: File) = File(packDir, "ZalithLauncher/chestds-controlify-failed")

    private fun failed(packDir: File): Set<String> =
        failedList(packDir).takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    fun needed(pack: Pack): Boolean {
        if (pack.loaderId !in setOf("fabric", "quilt", "neoforge")) return false
        // a controller mod the player turned off counts too: they chose that
        if (pack.mods().any { it.id in CONTROLLER_MODS }) return false
        val m = marker(pack)
        return !(m.isFile && System.currentTimeMillis() - m.lastModified() < RETRY_MS)
    }

    /** Installs Controlify (the newest release that hasn't crashed this pack) and what it needs; true when added. */
    @Synchronized
    fun ensure(pack: Pack): Boolean {
        if (!needed(pack)) return false
        return runCatching {
            val skip = failed(pack.dir)
            val added = ModInstall.installChain(pack, PROJECT, skip)
            if (added.isNotEmpty()) {
                val version = added.firstNotNullOfOrNull { jar -> versionIdOf(pack, jar, skip) }.orEmpty()
                addedList(pack.dir).apply { parentFile?.mkdirs() }
                    .writeText((listOf("version=$version") + added.map { it.name }).joinToString("\n"))
            }
            added.isNotEmpty()
        }
            .onFailure { marker(pack).apply { parentFile?.mkdirs() }.writeText(it.message ?: "unavailable") }
            .getOrDefault(false)
    }

    /** The Controlify release a jar came from (by file name), among those not skipped. */
    private fun versionIdOf(pack: Pack, jar: File, skip: Set<String>): String? {
        val loader = if (pack.loaderId == "quilt") "fabric" else pack.loaderId
        return Modrinth.versions(PROJECT, pack.minecraft, loader).firstOrNull { it.id !in skip && it.fileName == jar.name }?.id
    }

    /** What the crash screen should say after [undoAfterCrash]. */
    enum class Undo { NONE, TRY_OLDER, OFF }

    /**
     * After a crash: when the log blames Controlify and ChestDS added it to this pack, take it out.
     * While older releases are left to try, the jars are deleted and the next Play adds an older one;
     * after [MAX_TRIES] they're kept as .disabled, so ChestDS won't add Controlify again.
     */
    fun undoAfterCrash(packDir: File, log: File): Undo {
        val list = addedList(packDir).takeIf { it.isFile } ?: return Undo.NONE
        val text = runCatching { log.readText() }.getOrNull() ?: return Undo.NONE
        val blamed = text.lineSequence().any { line ->
            line.contains("controlify", ignoreCase = true) &&
                listOf("Caused by", "Exception", "Error", "failure").any { line.contains(it, ignoreCase = true) } &&
                !line.trimStart().startsWith("at ") &&
                // Controlify logs this on Android and carries on: not the crash
                !line.contains("Hidapi", ignoreCase = true)
        }
        if (!blamed) return Undo.NONE
        val lines = list.readLines().filter { it.isNotBlank() }
        val version = lines.firstOrNull { it.startsWith("version=") }?.removePrefix("version=").orEmpty()
        val jars = lines.filterNot { it.startsWith("version=") }
        val tried = failed(packDir) + listOfNotNull(version.ifBlank { null })
        failedList(packDir).writeText(tried.joinToString("\n"))
        val giveUp = version.isBlank() || tried.size >= MAX_TRIES
        val mods = File(packDir, "mods")
        jars.forEach { name ->
            val jar = File(mods, name)
            if (!jar.isFile) return@forEach
            if (giveUp) jar.renameTo(File(mods, "$name.disabled")) else jar.delete()
        }
        list.delete()
        return if (giveUp) Undo.OFF else Undo.TRY_OLDER
    }

    /** Remembered at Play, so the crash screen knows which pack it was. */
    val lastPackFile get() = File(CHESTDS_DIR, ".last-pack")
}
