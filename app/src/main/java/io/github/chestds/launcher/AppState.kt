package io.github.chestds.launcher

import android.content.Context
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class Mode { HOME, PACK }
enum class HomeTab(val label: String) { PACKS("Packs"), GET_PACKS("Get packs"), SETTINGS("Settings") }
/** In a pack, which list the D-pad moves in: worlds (top screen) or mods (bottom screen). */
enum class PackFocus { WORLDS, MODS }

/** Panels that open over the bottom screen. */
sealed interface Sheet {
    data object None : Sheet
    data object NewPack : Sheet
    data class CopyWorld(val world: World) : Sheet
    data class ModDetails(val mod: ModFile) : Sheet
    data object AddMods : Sheet
}

sealed interface Command {
    /** Start [pack] (version folder name); [world] = save folder to open directly. */
    data class Play(val pack: String?, val world: String?) : Command
    data object OpenZalith : Command
    data object Quit : Command
    data object PickMrpack : Command
    data class ImportMrpack(val file: File) : Command
}

/** Everything both screens show. Both activities live in one process and read this. */
object AppState {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var app: Context

    val packs = MutableStateFlow<List<Pack>>(emptyList())
    /** The pack shown on the top screen. */
    val packIndex = MutableStateFlow(0)
    /** The card the D-pad is on in the bottom grid; packs.size means "New pack". */
    val gridIndex = MutableStateFlow(0)
    val worlds = MutableStateFlow<List<World>>(emptyList())
    val mods = MutableStateFlow<List<ModFile>>(emptyList())
    val modNotes = MutableStateFlow<Map<File, String>>(emptyMap())
    val loaded = MutableStateFlow(false)

    val mode = MutableStateFlow(Mode.HOME)
    val homeTab = MutableStateFlow(HomeTab.PACKS)
    val packFocus = MutableStateFlow(PackFocus.WORLDS)
    /** worlds.size means "New world". */
    val worldIndex = MutableStateFlow(0)
    val modIndex = MutableStateFlow(0)
    val modQuery = MutableStateFlow("")
    val sheet = MutableStateFlow<Sheet>(Sheet.None)
    val sheetIndex = MutableStateFlow(0)

    /** Updates found by "Check for updates": jar file -> newer Modrinth version. */
    val updates = MutableStateFlow<Map<File, Modrinth.Version>>(emptyMap())
    val checkingUpdates = MutableStateFlow(false)

    val packResults = MutableStateFlow<List<Modrinth.Project>>(emptyList())
    val packQuery = MutableStateFlow("")
    val packResultIndex = MutableStateFlow(0)
    val modResults = MutableStateFlow<List<Modrinth.Project>>(emptyList())
    val addQuery = MutableStateFlow("")
    val busy = MutableStateFlow(false)

    val status = MutableStateFlow<String?>(null)
    private var statusJob: Job? = null
    private val backedUpThisSession = HashSet<String>()
    /** Pack folders that existed when a pack was sent to Zalith's importer. */
    private var importBaseline: Set<String>? = null
    /** Icon of the pack last sent to Zalith from Get packs, saved as its art once it shows up. */
    private var importIcon: String? = null

    /** One-shot requests for the top activity (it owns launching other apps). */
    val commands = MutableSharedFlow<Command>(extraBufferCapacity = 4)

    private var restored = false
    private fun prefs() = app.getSharedPreferences("chestds", android.content.Context.MODE_PRIVATE)

    fun pack(): Pack? = packs.value.getOrNull(packIndex.value)

    fun say(text: String) {
        status.value = text
        statusJob?.cancel()
        statusJob = io.launch { delay(5000); status.value = null }
    }

    fun refresh() = io.launch {
        val found = PackRepository.scan()
        packs.value = found
        if (!restored) {
            restored = true
            val last = prefs().getString("pack", null)
            found.indexOfFirst { it.dir.name == last }.takeIf { it >= 0 }?.let { packIndex.value = it; gridIndex.value = it }
        }
        if (packIndex.value >= found.size) packIndex.value = 0
        importBaseline?.let { before ->
            val added = found.indexOfFirst { it.dir.name !in before }
            if (added >= 0) {
                importBaseline = null
                importIcon?.let { url ->
                    importIcon = null
                    runCatching { Modrinth.download(url, File(found[added].dir, PACK_ICON)) }
                }
                packIndex.value = added
                gridIndex.value = added
                prefs().edit().putString("pack", found[added].dir.name).apply()
                homeTab.value = HomeTab.PACKS
                say("${found[added].name} is ready")
            } else {
                say("New pack not in the ChestDS folder yet. In Zalith, select the game folder ${GAME_DIR.path}, then import again.")
            }
        }
        gridIndex.value = gridIndex.value.coerceIn(0, found.size)
        loadPack()
        loaded.value = true
    }

    private fun loadPack() {
        val p = pack()
        var list = p?.mods().orEmpty()
        if (p != null && PackRepository.ensureBridge(app, p, list)) list = p.mods()
        worlds.value = p?.worlds().orEmpty()
        mods.value = list
        modNotes.value = ModNotes.notes(list)
        updates.value = emptyMap()
        worldIndex.value = worldIndex.value.coerceIn(0, worlds.value.size)
        modIndex.value = modIndex.value.coerceIn(0, maxOf(0, list.size - 1))
    }

    private fun reloadMods(keepOn: ModFile? = null) {
        val list = pack()?.mods().orEmpty()
        mods.value = list
        modNotes.value = ModNotes.notes(list)
        // the selection indexes the visible (searched) list, not the whole one
        val shown = visibleMods()
        if (keepOn != null) shown.indexOfFirst { it.file.name.removeSuffix(".disabled") == keepOn.file.name.removeSuffix(".disabled") }.takeIf { it >= 0 }?.let { modIndex.value = it }
        modIndex.value = modIndex.value.coerceIn(0, maxOf(0, shown.size - 1))
    }

    /** The mod as it is on disk now (turning it on/off renames its file). */
    fun current(mod: ModFile): ModFile {
        val base = mod.file.name.removeSuffix(".disabled")
        return mods.value.firstOrNull { it.file.name.removeSuffix(".disabled") == base } ?: mod
    }

    fun visibleMods(): List<ModFile> {
        val q = modQuery.value.trim().lowercase()
        return if (q.isEmpty()) mods.value else mods.value.filter { q in it.name.lowercase() || q in it.id.lowercase() }
    }

    fun selectPack(i: Int) {
        if (packs.value.isEmpty()) return
        val idx = i.coerceIn(0, packs.value.size - 1)
        packIndex.value = idx
        gridIndex.value = idx
        prefs().edit().putString("pack", packs.value[idx].dir.name).apply()
        worldIndex.value = 0
        modIndex.value = 0
        modQuery.value = ""
        io.launch { loadPack() }
    }

    fun openPack(i: Int = packIndex.value) {
        if (packs.value.isEmpty() || i >= packs.value.size) return
        if (i != packIndex.value) selectPack(i)
        packFocus.value = PackFocus.WORLDS
        mode.value = Mode.PACK
    }

    fun openSheet(s: Sheet) { sheetIndex.value = 0; sheet.value = s }
    fun closeSheet() { sheet.value = Sheet.None }

    /** Plays the selected pack; inside a pack, straight into the selected world. */
    fun play() {
        val world = if (mode.value == Mode.PACK) worlds.value.getOrNull(worldIndex.value) else null
        commands.tryEmit(Command.Play(pack()?.dir?.name, world?.dir?.name))
    }

    // ---- worlds ----

    fun backUp(world: World) {
        val p = pack() ?: return
        say("Backing up ${world.name}…")
        io.launch {
            runCatching { Backups.backUp(p, world) }
                .onSuccess { say("Backed up ${world.name}") }
                .onFailure { say("Backup failed: ${it.message}") }
        }
    }

    fun copyWorld(world: World, to: Pack) {
        closeSheet()
        say("Copying ${world.name} to ${to.name}…")
        io.launch {
            runCatching { Backups.copyWorld(world, to) }
                .onSuccess { say("Copied ${world.name} to ${to.name}") }
                .onFailure { say("Copy failed: ${it.message}") }
        }
    }

    // ---- mods ----

    fun toggleMod(mod: ModFile) {
        val p = pack() ?: return
        io.launch {
            if (backedUpThisSession.add(p.dir.path) && worlds.value.isNotEmpty()) {
                say("Backing up worlds before changing mods…")
                worlds.value.forEach { w -> runCatching { Backups.backUp(p, w) } }
            }
            PackRepository.setEnabled(mod, !mod.enabled)
            reloadMods(keepOn = mod)
            say("${mod.name} turned ${if (mod.enabled) "off" else "on"}")
        }
    }

    fun checkUpdates() {
        val p = pack() ?: return
        val loader = p.loaderId ?: return say("Vanilla packs have no mods to update")
        if (checkingUpdates.value) return
        checkingUpdates.value = true
        say("Checking for updates…")
        io.launch {
            runCatching {
                val byHash = mods.value.associateBy { Modrinth.sha1(it.file) }
                val latest = Modrinth.latest(byHash.keys.toList(), p.minecraft, loader)
                // Modrinth answers with the newest version, which is the installed one when it's up to date
                latest.filter { (hash, v) -> v.fileName.isNotBlank() && hash !in v.fileHashes }
                    .mapNotNull { (hash, v) -> byHash[hash]?.let { it.file to v } }
                    .toMap()
            }.onSuccess {
                updates.value = it
                say(if (it.isEmpty()) "All mods are up to date" else "${it.size} update${if (it.size == 1) "" else "s"} available")
            }.onFailure { say("Couldn't check for updates: ${it.message}") }
            checkingUpdates.value = false
        }
    }

    fun updateMod(mod: ModFile) {
        val v = updates.value[mod.file] ?: return
        say("Updating ${mod.name}…")
        io.launch {
            runCatching {
                val target = File(mod.file.parentFile, v.fileName + if (mod.enabled) "" else ".disabled")
                Modrinth.download(v.fileUrl, target)
                if (target != mod.file) mod.file.delete()
            }.onSuccess {
                updates.value = updates.value - mod.file
                reloadMods(keepOn = mod)
                closeSheet()
                say("${mod.name} updated to ${v.number}")
            }.onFailure { say("Update failed: ${it.message}") }
        }
    }

    private var searchJob: Job? = null

    /** Searches run while typing, a moment after the last key. */
    fun searchMods(query: String, wait: Long = 0) {
        val p = pack() ?: return
        addQuery.value = query
        searchJob?.cancel()
        searchJob = io.launch {
            delay(wait)
            busy.value = true
            runCatching { Modrinth.search(query, "mod", p.minecraft, p.loaderId) }
                .onSuccess { modResults.value = it; sheetIndex.value = 0 }
                .onFailure { say("Modrinth search failed: ${it.message}") }
            busy.value = false
        }
    }

    /** Installs a mod and any required mods that aren't in the pack yet. */
    fun installMod(project: Modrinth.Project) {
        val p = pack() ?: return
        if (isInstalled(project)) return say("${project.title} is already in this pack")
        say("Installing ${project.title}…")
        io.launch {
            runCatching {
                val installedIds = mods.value.map { it.id }.toMutableSet()
                val queue = ArrayDeque(listOf(project.id))
                val seen = HashSet<String>()
                var count = 0
                while (queue.isNotEmpty()) {
                    val id = queue.removeFirst()
                    if (!seen.add(id)) continue
                    val v = Modrinth.versions(id, p.minecraft, p.loaderId).firstOrNull()
                        ?: if (id == project.id) error("no version for Minecraft ${p.minecraft}") else continue
                    val details = if (id == project.id) project else Modrinth.projectDetails(id)
                    if (id != project.id && (details.slug in installedIds || details.slug.replace('-', '_') in installedIds)) continue
                    Modrinth.download(v.fileUrl, File(p.modsDir, v.fileName))
                    installedIds += details.slug
                    count++
                    queue.addAll(v.requiredProjects)
                }
                count
            }.onSuccess { n ->
                reloadMods()
                say("Installed ${project.title}" + if (n > 1) " and ${n - 1} required mod${if (n > 2) "s" else ""}" else "")
            }.onFailure { say("Couldn't install ${project.title}: ${it.message}") }
        }
    }

    /** Modrinth slugs usually match the mod id (fabric-api, sodium), sometimes with _ for -. */
    fun isInstalled(project: Modrinth.Project): Boolean {
        val ids = mods.value.flatMap { listOf(it.id) + it.provides }.toSet()
        return project.slug in ids || project.slug.replace('-', '_') in ids ||
            mods.value.any { it.name.equals(project.title, ignoreCase = true) }
    }

    // ---- packs ----

    fun searchPacks(query: String, wait: Long = 0) {
        packQuery.value = query
        searchJob?.cancel()
        searchJob = io.launch {
            delay(wait)
            busy.value = true
            runCatching { Modrinth.search(query, "modpack") }
                .onSuccess { packResults.value = it; packResultIndex.value = 0 }
                .onFailure { say("Modrinth search failed: ${it.message}") }
            busy.value = false
        }
    }

    /** Remember which packs exist, so the next refresh can tell whether Zalith's import landed here. */
    fun markImport() { importBaseline = packs.value.map { it.dir.name }.toSet(); importIcon = null }

    /** Downloads a modpack's .mrpack and hands it to Zalith's importer. */
    fun installPack(project: Modrinth.Project) {
        say("Downloading ${project.title}…")
        io.launch {
            runCatching {
                val v = Modrinth.versions(project.id, null, null).firstOrNull() ?: error("no downloads")
                val file = File(DOWNLOAD_DIR, v.fileName.ifBlank { "${project.slug}.mrpack" })
                Modrinth.download(v.fileUrl, file)
                file
            }.onSuccess { markImport(); importIcon = project.iconUrl; commands.tryEmit(Command.ImportMrpack(it)); say("Opening ${project.title} in Zalith to install") }
                .onFailure { say("Download failed: ${it.message}") }
        }
    }

    // ---- controller ----

    /** Controller input from whichever screen has focus. Returns true if used. */
    fun onKey(code: Int): Boolean {
        val s = sheet.value
        if (s != Sheet.None) return onSheetKey(s, code)
        return when (mode.value) {
            Mode.HOME -> onHomeKey(code)
            Mode.PACK -> onPackKey(code)
        }
    }

    private fun onHomeKey(code: Int): Boolean {
        val tabs = HomeTab.entries
        when (code) {
            KeyEvent.KEYCODE_BUTTON_L1 -> { homeTab.value = tabs[(homeTab.value.ordinal + tabs.size - 1) % tabs.size]; return true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { homeTab.value = tabs[(homeTab.value.ordinal + 1) % tabs.size]; return true }
            KeyEvent.KEYCODE_BUTTON_START -> { play(); return true }
        }
        when (homeTab.value) {
            HomeTab.PACKS -> {
                val n = packs.value.size + 1 // + New pack
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> gridIndex.value = (gridIndex.value - 1).coerceIn(0, n - 1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> gridIndex.value = (gridIndex.value + 1).coerceIn(0, n - 1)
                    KeyEvent.KEYCODE_DPAD_UP -> gridIndex.value = (gridIndex.value - 3).coerceIn(0, n - 1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> gridIndex.value = (gridIndex.value + 3).coerceIn(0, n - 1)
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> pressCard(gridIndex.value)
                    KeyEvent.KEYCODE_BUTTON_Y -> if (gridIndex.value < packs.value.size) openPack(gridIndex.value)
                    KeyEvent.KEYCODE_BUTTON_X -> openPack()
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> commands.tryEmit(Command.Quit)
                    else -> return false
                }
            }
            HomeTab.GET_PACKS -> {
                val n = packResults.value.size
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> packResultIndex.value = (packResultIndex.value - 1).coerceIn(0, maxOf(0, n - 1))
                    KeyEvent.KEYCODE_DPAD_RIGHT -> packResultIndex.value = (packResultIndex.value + 1).coerceIn(0, maxOf(0, n - 1))
                    KeyEvent.KEYCODE_DPAD_UP -> packResultIndex.value = (packResultIndex.value - 3).coerceIn(0, maxOf(0, n - 1))
                    KeyEvent.KEYCODE_DPAD_DOWN -> packResultIndex.value = (packResultIndex.value + 3).coerceIn(0, maxOf(0, n - 1))
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> packResults.value.getOrNull(packResultIndex.value)?.let(::installPack)
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> homeTab.value = HomeTab.PACKS
                    else -> return false
                }
            }
            HomeTab.SETTINGS -> when (code) {
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> homeTab.value = HomeTab.PACKS
                else -> return false
            }
        }
        return true
    }

    /** A on a pack card: first press selects it, pressing the selected pack plays it. */
    fun pressCard(i: Int) {
        when {
            i >= packs.value.size -> openSheet(Sheet.NewPack)
            i != packIndex.value -> selectPack(i)
            else -> play()
        }
    }

    private fun onPackKey(code: Int): Boolean {
        val focus = packFocus.value
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> packFocus.value = PackFocus.WORLDS
            KeyEvent.KEYCODE_DPAD_RIGHT -> packFocus.value = PackFocus.MODS
            KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            KeyEvent.KEYCODE_BUTTON_START -> play()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> { mode.value = Mode.HOME; modQuery.value = "" }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> when (focus) {
                PackFocus.WORLDS -> play()
                PackFocus.MODS -> visibleMods().getOrNull(modIndex.value)?.let(::toggleMod)
            }
            KeyEvent.KEYCODE_BUTTON_Y -> when (focus) {
                PackFocus.WORLDS -> worlds.value.getOrNull(worldIndex.value)?.let(::backUp)
                PackFocus.MODS -> checkUpdates()
            }
            KeyEvent.KEYCODE_BUTTON_X -> when (focus) {
                PackFocus.WORLDS -> worlds.value.getOrNull(worldIndex.value)?.let { openSheet(Sheet.CopyWorld(it)) }
                PackFocus.MODS -> visibleMods().getOrNull(modIndex.value)?.let { openSheet(Sheet.ModDetails(it)) }
            }
            else -> return false
        }
        return true
    }

    private fun step(d: Int) {
        if (packFocus.value == PackFocus.WORLDS) {
            worldIndex.value = (worldIndex.value + d).coerceIn(0, worlds.value.size)
        } else {
            val n = visibleMods().size
            if (n > 0) modIndex.value = (modIndex.value + d).coerceIn(0, n - 1)
        }
    }

    /** Packs that can open this pack's worlds: Minecraft never loads a world saved by a newer version. */
    fun copyTargets(): List<Pack> {
        val from = pack() ?: return emptyList()
        return packs.value.filter { it.dir != from.dir && compareVersions(it.minecraft, from.minecraft) >= 0 }
    }

    /** "1.20.1" < "1.21" < "26.3"; non-numeric parts count as 0. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    private fun onSheetKey(s: Sheet, code: Int): Boolean {
        val count = when (s) {
            Sheet.NewPack -> 3
            is Sheet.CopyWorld -> copyTargets().size
            Sheet.AddMods -> modResults.value.size
            else -> 0
        }
        when (code) {
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> closeSheet()
            KeyEvent.KEYCODE_DPAD_UP -> if (count > 0) sheetIndex.value = (sheetIndex.value - 1).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (count > 0) sheetIndex.value = (sheetIndex.value + 1).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> when (s) {
                Sheet.NewPack -> chooseNewPack(sheetIndex.value)
                is Sheet.CopyWorld -> copyTargets().getOrNull(sheetIndex.value)?.let { copyWorld(s.world, it) }
                Sheet.AddMods -> modResults.value.getOrNull(sheetIndex.value)?.let(::installMod)
                is Sheet.ModDetails -> {
                    val m = current(s.mod)
                    if (updates.value.containsKey(m.file)) updateMod(m) else { toggleMod(m); closeSheet() }
                }
                Sheet.None -> Unit
            }
            else -> return true
        }
        return true
    }

    /** New pack: 0 = from Modrinth, 1 = a .mrpack file, 2 = empty (set up in Zalith). */
    fun chooseNewPack(i: Int) {
        closeSheet()
        when (i) {
            0 -> { homeTab.value = HomeTab.GET_PACKS; if (packResults.value.isEmpty()) searchPacks("") }
            1 -> { markImport(); commands.tryEmit(Command.PickMrpack) }
            else -> commands.tryEmit(Command.OpenZalith)
        }
    }
}
