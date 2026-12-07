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
    data class DeletePack(val pack: Pack) : Sheet
    /** Modrinth browser for the pack tab that is open (mods, resource packs or shaders). */
    data object AddMods : Sheet
    /** New pack > Create your own: pick a Minecraft version, then a loader. */
    data object CreatePack : Sheet
}

sealed interface Command {
    /** Start [pack] (version folder name); [world] = save folder to open directly. */
    data class Play(val pack: String?, val world: String?) : Command
    data object Quit : Command
    data object PickMrpack : Command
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
    /** Which list the pack screen's bottom half shows. */
    val content = MutableStateFlow(Content.MODS)
    /** Resource packs or shaders of the pack, for the Resource packs / Shaders tabs. */
    val extras = MutableStateFlow<List<PackFile>>(emptyList())
    val extraIndex = MutableStateFlow(0)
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
    /** Settings tab: which row the D-pad is on. */
    val settingIndex = MutableStateFlow(0)

    /** Create your own pack: Minecraft releases, then the loaders that have a build for the chosen one. */
    val createVersions = MutableStateFlow<List<String>>(emptyList())
    val createVersion = MutableStateFlow<String?>(null)
    val createLoaders = MutableStateFlow<List<Engine.Loader>>(emptyList())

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
        reloadExtras()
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

    private fun reloadExtras(keepOn: File? = null) {
        val p = pack()
        val kind = content.value
        extras.value = if (p == null || kind == Content.MODS) emptyList() else Extras.list(p, kind)
        if (keepOn != null) extras.value.indexOfFirst { it.file == keepOn }.takeIf { it >= 0 }?.let { extraIndex.value = it }
        extraIndex.value = extraIndex.value.coerceIn(0, maxOf(0, extras.value.size - 1))
    }

    /** L1/R1 in a pack: Mods, Resource packs, Shaders. */
    fun showContent(kind: Content) {
        if (content.value == kind) return
        content.value = kind
        extraIndex.value = 0
        modResults.value = emptyList()
        addQuery.value = ""
        io.launch { reloadExtras() }
    }

    /** A on a resource pack: on/off. A on a shader: use it, or turn shaders off if it's the one in use. */
    fun toggleExtra(item: PackFile) {
        val p = pack() ?: return
        io.launch {
            runCatching {
                when (content.value) {
                    Content.RESOURCES -> {
                        Extras.setResourcePack(p, item, !item.enabled)
                        say("${item.name} turned ${if (item.enabled) "off" else "on"}")
                    }
                    Content.SHADERS -> if (item.enabled) {
                        Extras.setShader(p, null)
                        say("Shaders turned off")
                    } else {
                        ensureShaderMod(p)
                        Extras.setShader(p, item)
                        say("Using ${item.name}")
                    }
                    Content.MODS -> Unit
                }
            }.onFailure { say("Couldn't change ${item.name}: ${it.message}") }
            reloadExtras(keepOn = item.file)
        }
    }

    /** Shaders need Iris (or Oculus on Forge): installs it, with what it needs, if the pack lacks it. */
    private fun ensureShaderMod(p: Pack) {
        val id = Extras.shaderMod(p) ?: error("vanilla packs can't run shaders; add Fabric or another loader")
        val have = p.mods().flatMap { listOf(it.id) + it.provides }
        if (id in have) return
        say("Adding ${id.replaceFirstChar { it.uppercase() }} so shaders work…")
        installChain(p, id, null)
        reloadMods()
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

    /** The Modrinth browser for the open tab. */
    fun openAdd() {
        openSheet(Sheet.AddMods)
        if (modResults.value.isEmpty()) searchMods("")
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

    // ---- deleting a pack ----

    enum class DeleteChoice(val label: String) { KEEP("Keep it"), BACK_UP("Back up its worlds, then delete"), DELETE("Delete without a backup") }

    /** Keep first, so a stray A press deletes nothing; back up only when there are worlds. */
    fun deleteChoices(p: Pack): List<DeleteChoice> =
        if (p.worlds().isEmpty()) listOf(DeleteChoice.KEEP, DeleteChoice.DELETE)
        else listOf(DeleteChoice.KEEP, DeleteChoice.BACK_UP, DeleteChoice.DELETE)

    fun askDelete(p: Pack) = openSheet(Sheet.DeletePack(p))

    fun chooseDelete(p: Pack, choice: DeleteChoice) {
        closeSheet()
        if (choice == DeleteChoice.KEEP) return
        if (gameRunning()) { say("Quit the game first"); return }
        say(if (choice == DeleteChoice.BACK_UP) "Backing up ${p.name}'s worlds…" else "Deleting ${p.name}…")
        io.launch {
            runCatching {
                if (choice == DeleteChoice.BACK_UP) p.worlds().forEach { Backups.backUp(p, it) }
                // the pack's own folder only (mods, worlds, settings); shared game files stay for other packs
                check(p.dir.parentFile?.name == "versions") { "not a pack folder" }
                if (!p.dir.deleteRecursively()) error("some files could not be deleted")
            }.onSuccess {
                say("Deleted ${p.name}" + if (choice == DeleteChoice.BACK_UP) " · worlds backed up in ChestDS/backups" else "")
            }.onFailure { say("Delete failed: ${it.message}") }
            if (mode.value == Mode.PACK) mode.value = Mode.HOME
            val wasShown = pack()?.dir == p.dir
            refresh().join()
            if (wasShown && packs.value.isNotEmpty()) selectPack(0)
        }
    }

    private fun gameRunning(): Boolean {
        val am = app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        return am.runningAppProcesses.orEmpty().any { it.processName == app.packageName + ":game" }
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
            val kind = content.value
            val loader = when (kind) { Content.MODS -> p.loaderId; Content.SHADERS -> "iris"; Content.RESOURCES -> null }
            runCatching { Modrinth.search(query, kind.modrinthType, p.minecraft, loader) }
                .onSuccess { modResults.value = it; sheetIndex.value = 0 }
                .onFailure { say("Modrinth search failed: ${it.message}") }
            busy.value = false
        }
    }

    /** Installs what the open tab lists: a mod (and any required mods), a resource pack or a shader. */
    fun installMod(project: Modrinth.Project) {
        val p = pack() ?: return
        if (isInstalled(project)) return say("${project.title} is already in this pack")
        val kind = content.value
        say("Installing ${project.title}…")
        io.launch {
            runCatching {
                if (kind == Content.MODS) return@runCatching installChain(p, project.id, project)
                val loader = if (kind == Content.SHADERS) "iris" else null
                val v = Modrinth.versions(project.id, p.minecraft, loader).firstOrNull()
                    ?: Modrinth.versions(project.id, null, loader).firstOrNull()
                    ?: error("no download")
                val target = File(File(p.dir, kind.folder), v.fileName)
                Modrinth.download(v.fileUrl, target)
                if (kind == Content.SHADERS) {
                    ensureShaderMod(p)
                    if (Extras.shader(p) == null) Extras.setShader(p, PackFile(target, target.name, false))
                }
                if (kind == Content.RESOURCES) Extras.setResourcePack(p, PackFile(target, target.name, false), true)
                1
            }.onSuccess { n ->
                if (kind == Content.MODS) reloadMods() else reloadExtras()
                say("Installed ${project.title}" + if (n > 1) " and ${n - 1} required mod${if (n > 2) "s" else ""}" else "")
            }.onFailure { say("Couldn't install ${project.title}: ${it.message}") }
        }
    }

    /** Downloads a mod and every required mod the pack doesn't have yet. Returns how many were added. */
    private fun installChain(p: Pack, rootId: String, @Suppress("UNUSED_PARAMETER") root: Modrinth.Project?): Int =
        ModInstall.installChain(p, rootId).size

    /** Modrinth slugs usually match the mod id (fabric-api, sodium), sometimes with _ for -. */
    fun isInstalled(project: Modrinth.Project): Boolean {
        if (content.value != Content.MODS) {
            fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
            val t = norm(project.title).ifBlank { return false }
            return extras.value.any { t in norm(it.name) || norm(project.slug) in norm(it.name) }
        }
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

    /** Downloads a modpack from Modrinth and installs it as a new pack. */
    fun installPack(project: Modrinth.Project) {
        if (Engine.work.value != null) return say("Wait for the current install to finish")
        say("Downloading ${project.title}…")
        io.launch {
            runCatching {
                val v = Modrinth.versions(project.id, null, null).firstOrNull() ?: error("no downloads")
                val file = File(DOWNLOAD_DIR, v.fileName.ifBlank { "${project.slug}.mrpack" })
                Engine.work.value = Engine.Work("Installing ${project.title}", "Downloading the pack…", -1f)
                Modrinth.download(v.fileUrl, file)
                file
            }.onSuccess { importPack(android.net.Uri.fromFile(it), project.title, project.iconUrl, deleteAfter = it) }
                .onFailure { Engine.work.value = null; say("Download failed: ${it.message}") }
        }
    }

    /** Installs a modpack file (.mrpack or CurseForge zip) as a new pack, then shows it. */
    fun importPack(uri: android.net.Uri, title: String, iconUrl: String? = null, deleteAfter: File? = null) = io.launch {
        runCatching { Engine.importPack(app, uri, title) }
            .onSuccess { name ->
                iconUrl?.let { url -> runCatching { Modrinth.download(url, File(GAME_DIR, "versions/$name/$PACK_ICON")) } }
                // CurseForge-only mods the pack lists: fetched now, so the first Play doesn't wait for them
                val packDir = File(GAME_DIR, "versions/$name")
                if (CurseForgeFiles.missing(packDir).isNotEmpty()) {
                    val failed = CurseForgeFiles.fetch(packDir) { file, i, n ->
                        Engine.work.value = Engine.Work("Installing $title", "Downloading from CurseForge ($i of $n): $file", (i - 1f) / n)
                    }
                    Engine.work.value = null
                    if (failed.isNotEmpty()) say("${failed.size} CurseForge file${if (failed.size == 1) "" else "s"} didn't download; Play will try again")
                }
                addControlify(packDir, "Installing $title")
                showNewPack(name)
                say("$title is ready")
            }
            .onFailure { e ->
                say(if (e is java.util.concurrent.CancellationException) "Install cancelled" else "Couldn't install $title: ${e.message ?: e.javaClass.simpleName}")
            }
        deleteAfter?.delete()
    }

    /** Controlify for a new pack (see [ControlifyAuto]), shown as a step of [title]'s install. */
    private fun addControlify(packDir: File, title: String) {
        val pack = runCatching { PackRepository.readPack(packDir) }.getOrNull() ?: return
        if (!ControlifyAuto.needed(pack)) return
        Engine.work.value = Engine.Work(title, "Adding Controlify for the controller", -1f)
        ControlifyAuto.ensure(pack)
        Engine.work.value = null
    }

    /** After installing or creating a pack: select it on both screens. */
    private suspend fun showNewPack(name: String) {
        refresh().join()
        val i = packs.value.indexOfFirst { it.dir.name == name }
        if (i >= 0) {
            homeTab.value = HomeTab.PACKS
            selectPack(i)
        }
    }

    // ---- create your own pack ----

    fun startCreate() {
        createVersion.value = null
        openSheet(Sheet.CreatePack)
        if (createVersions.value.isEmpty()) io.launch {
            busy.value = true
            runCatching { Engine.minecraftVersions() }
                .onSuccess { createVersions.value = it }
                .onFailure { say("Couldn't get the Minecraft versions: ${it.message}"); closeSheet() }
            busy.value = false
        }
    }

    private fun pickCreateVersion(mc: String) {
        createVersion.value = mc
        createLoaders.value = emptyList()
        sheetIndex.value = 0
        io.launch {
            busy.value = true
            createLoaders.value = Engine.loadersFor(mc)
            busy.value = false
        }
    }

    private fun createPack(mc: String, loader: Engine.Loader) {
        closeSheet()
        if (Engine.work.value != null) return say("Wait for the current install to finish")
        val name = if (loader == Engine.Loader.NONE) "Minecraft $mc" else "${loader.label} $mc"
        io.launch {
            runCatching { Engine.createPack(app, mc, loader, name).also { addControlify(File(GAME_DIR, "versions/$it"), "Creating $it") } }
                .onSuccess { created ->
                    showNewPack(created)
                    // straight into the new pack, ready to add mods, resource packs and shaders
                    openPack()
                    content.value = Content.MODS
                    packFocus.value = PackFocus.MODS
                    say("$created is ready. Press Select to add mods.")
                }
                .onFailure { e ->
                    say(if (e is java.util.concurrent.CancellationException) "Cancelled" else "Couldn't create the pack: ${e.message ?: e.javaClass.simpleName}")
                }
        }
    }

    // ---- settings ----

    /** Settings rows that change something: 0 = renderer, 1 = memory. */
    const val SETTING_ROWS = 2

    fun changeSetting(row: Int, dir: Int) {
        when (row) {
            0 -> Settings.cycleRenderer(dir)
            1 -> Settings.stepMemory(app, dir)
        }
        settingsVersion.value++
    }

    /** Bumped when a setting changes, so the settings panel redraws. */
    val settingsVersion = MutableStateFlow(0)

    // ---- controller ----

    /** Controller input from whichever screen has focus. Returns true if used. */
    fun onKey(code: Int): Boolean {
        if (Engine.work.value != null && (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK)) { Engine.cancel(); return true }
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
                    KeyEvent.KEYCODE_BUTTON_SELECT -> packs.value.getOrNull(gridIndex.value)?.let { askDelete(it) }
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
                KeyEvent.KEYCODE_DPAD_UP -> settingIndex.value = (settingIndex.value - 1).coerceIn(0, SETTING_ROWS - 1)
                KeyEvent.KEYCODE_DPAD_DOWN -> settingIndex.value = (settingIndex.value + 1).coerceIn(0, SETTING_ROWS - 1)
                KeyEvent.KEYCODE_DPAD_LEFT -> changeSetting(settingIndex.value, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_A -> changeSetting(settingIndex.value, 1)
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
        val kind = content.value
        val tabs = Content.entries
        when (code) {
            KeyEvent.KEYCODE_BUTTON_L1 -> { showContent(tabs[(kind.ordinal + tabs.size - 1) % tabs.size]); packFocus.value = PackFocus.MODS }
            KeyEvent.KEYCODE_BUTTON_R1 -> { showContent(tabs[(kind.ordinal + 1) % tabs.size]); packFocus.value = PackFocus.MODS }
            KeyEvent.KEYCODE_BUTTON_SELECT -> openAdd()
            KeyEvent.KEYCODE_DPAD_LEFT -> packFocus.value = PackFocus.WORLDS
            KeyEvent.KEYCODE_DPAD_RIGHT -> packFocus.value = PackFocus.MODS
            KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            KeyEvent.KEYCODE_BUTTON_START -> play()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> { mode.value = Mode.HOME; modQuery.value = "" }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> when (focus) {
                PackFocus.WORLDS -> play()
                PackFocus.MODS -> if (kind == Content.MODS) visibleMods().getOrNull(modIndex.value)?.let(::toggleMod)
                    else extras.value.getOrNull(extraIndex.value)?.let(::toggleExtra)
            }
            KeyEvent.KEYCODE_BUTTON_Y -> when (focus) {
                PackFocus.WORLDS -> worlds.value.getOrNull(worldIndex.value)?.let(::backUp)
                PackFocus.MODS -> if (kind == Content.MODS) checkUpdates()
            }
            KeyEvent.KEYCODE_BUTTON_X -> when (focus) {
                PackFocus.WORLDS -> worlds.value.getOrNull(worldIndex.value)?.let { openSheet(Sheet.CopyWorld(it)) }
                PackFocus.MODS -> if (kind == Content.MODS) visibleMods().getOrNull(modIndex.value)?.let { openSheet(Sheet.ModDetails(it)) }
            }
            else -> return false
        }
        return true
    }

    private fun step(d: Int) {
        if (packFocus.value == PackFocus.WORLDS) {
            worldIndex.value = (worldIndex.value + d).coerceIn(0, worlds.value.size)
        } else if (content.value == Content.MODS) {
            val n = visibleMods().size
            if (n > 0) modIndex.value = (modIndex.value + d).coerceIn(0, n - 1)
        } else {
            val n = extras.value.size
            if (n > 0) extraIndex.value = (extraIndex.value + d).coerceIn(0, n - 1)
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
            Sheet.CreatePack -> if (createVersion.value == null) createVersions.value.size else createLoaders.value.size
            is Sheet.DeletePack -> deleteChoices(s.pack).size
            else -> 0
        }
        when (code) {
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK ->
                if (s == Sheet.CreatePack && createVersion.value != null) { createVersion.value = null; sheetIndex.value = 0 } else closeSheet()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> if (count > 0) sheetIndex.value = (sheetIndex.value - 8).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> if (count > 0) sheetIndex.value = (sheetIndex.value + 8).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_DPAD_UP -> if (count > 0) sheetIndex.value = (sheetIndex.value - 1).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (count > 0) sheetIndex.value = (sheetIndex.value + 1).coerceIn(0, count - 1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER -> when (s) {
                Sheet.NewPack -> chooseNewPack(sheetIndex.value)
                is Sheet.CopyWorld -> copyTargets().getOrNull(sheetIndex.value)?.let { copyWorld(s.world, it) }
                Sheet.AddMods -> modResults.value.getOrNull(sheetIndex.value)?.let(::installMod)
                Sheet.CreatePack -> {
                    val mc = createVersion.value
                    if (mc == null) createVersions.value.getOrNull(sheetIndex.value)?.let(::pickCreateVersion)
                    else createLoaders.value.getOrNull(sheetIndex.value)?.let { createPack(mc, it) }
                }
                is Sheet.DeletePack -> deleteChoices(s.pack).getOrNull(sheetIndex.value)?.let { chooseDelete(s.pack, it) }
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

    /** New pack: 0 = from Modrinth, 1 = a .mrpack file, 2 = create your own. */
    fun chooseNewPack(i: Int) {
        closeSheet()
        when (i) {
            0 -> { homeTab.value = HomeTab.GET_PACKS; if (packResults.value.isEmpty()) searchPacks("") }
            1 -> commands.tryEmit(Command.PickMrpack)
            else -> startCreate()
        }
    }
}
