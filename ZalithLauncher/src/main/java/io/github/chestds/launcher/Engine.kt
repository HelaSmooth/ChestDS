package io.github.chestds.launcher

import android.content.Context
import android.net.Uri
import com.movtery.zalithlauncher.components.InstallableItem
import com.movtery.zalithlauncher.components.Components
import com.movtery.zalithlauncher.components.UnpackComponentsTask
import com.movtery.zalithlauncher.components.jre.Jre
import com.movtery.zalithlauncher.components.jre.UnpackJnaTask
import com.movtery.zalithlauncher.components.jre.UnpackJreTask
import com.movtery.zalithlauncher.coroutine.TaskStage
import com.movtery.zalithlauncher.coroutine.TitledTask
import com.movtery.zalithlauncher.game.addons.modloader.fabriclike.fabric.FabricAPIVersions
import com.movtery.zalithlauncher.game.addons.modloader.fabriclike.fabric.FabricVersions
import com.movtery.zalithlauncher.game.addons.modloader.fabriclike.quilt.QuiltVersions
import com.movtery.zalithlauncher.game.addons.modloader.forgelike.forge.ForgeVersions
import com.movtery.zalithlauncher.game.addons.modloader.forgelike.neoforge.NeoForgeVersions
import com.movtery.zalithlauncher.game.download.game.GameDownloadInfo
import com.movtery.zalithlauncher.game.download.game.GameInstaller
import com.movtery.zalithlauncher.game.download.modpack.install.ModpackImporter
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.version.installed.VersionConfig
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.game.versioninfo.MinecraftVersion
import com.movtery.zalithlauncher.game.versioninfo.MinecraftVersions
import com.movtery.zalithlauncher.setting.GameSettings
import com.movtery.zalithlauncher.ui.toAndroidString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.movtery.zalithlauncher.game.path.GamePathManager
import com.movtery.zalithlauncher.ui.guide.GuideKeys
import com.movtery.zalithlauncher.ui.guide.GuideProgress
import com.movtery.zalithlauncher.utils.checkStoragePermissionsForInit
import com.movtery.zalithlauncher.utils.hasStoragePermission
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Glue between ChestDS and the built-in Zalith engine. */
object Engine {
    private var folderReady = false

    /** Set while ChestDS has a pack in the engine's importer: when it finishes, go back to ChestDS. */
    @Volatile private var importFromChestDS = false

    fun importStarted() { importFromChestDS = true }

    /** Called by the importer when it finishes: true if it should hand back to ChestDS. */
    fun takeImportReturn(): Boolean = importFromChestDS.also { importFromChestDS = false }

    fun returnToChestDS(context: Context) {
        val intent = android.content.Intent(context, MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(intent)
    }

    /** The engine's touch-only first-run tours would block a controller: mark them as seen. */
    fun skipEngineTours() {
        listOf(GuideKeys.Main, GuideKeys.Editor, GuideKeys.JoystickEvents).forEach {
            if (!GuideProgress.isPlayed(it)) GuideProgress.markPlayed(it, it.version)
        }
    }

    /**
     * The engine's importer installs into its current game folder: make that the ChestDS folder,
     * so packs installed from Get packs or a .mrpack show up in ChestDS.
     */
    suspend fun useChestDSFolder(context: Context) {
        if (folderReady) return
        checkStoragePermissionsForInit(context)
        if (!hasStoragePermission) return
        val path = GAME_DIR.absolutePath
        GamePathManager.reloadPath()
        delay(200)
        GamePathManager.waitForRefresh()
        if (!GamePathManager.containsPath(path)) {
            runCatching { GamePathManager.addNewPath("ChestDS", path) }
            withTimeoutOrNull(5000) { while (!GamePathManager.containsPath(path)) delay(100) }
        }
        val id = GamePathManager.gamePathData.value.firstOrNull { it.path == path }?.id ?: return
        runCatching { GamePathManager.saveCurrentPath(id) }.onSuccess { folderReady = true }
    }

    // ---------------- long jobs, shown on ChestDS's own screens ----------------

    /** What the engine is doing right now (setting up, installing a pack), for the progress panel. */
    data class Work(val title: String, val step: String, val progress: Float)

    val work = MutableStateFlow<Work?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cancelWork: (() -> Unit)? = null

    fun cancel() { cancelWork?.invoke() }

    /** Shows the engine's task list (titles + progress) as one ChestDS progress line until [until] ends. */
    private fun watch(context: Context, title: String, tasks: StateFlow<List<TitledTask>>): Job = scope.launch {
        while (isActive) {
            val list = tasks.value
            if (list.isNotEmpty()) {
                val done = list.count { it.task.stage.value == TaskStage.COMPLETED }
                val running = list.firstOrNull { it.task.stage.value == TaskStage.RUNNING }
                val part = running?.task?.progress?.value?.takeIf { it >= 0f } ?: 0f
                work.value = Work(
                    title = title,
                    step = running?.title?.let { runCatching { it.toAndroidString(context) }.getOrNull() } ?: "Preparing…",
                    progress = ((done + part) / list.size).coerceIn(0f, 1f),
                )
            }
            kotlinx.coroutines.delay(250)
        }
    }

    // ---- first-time setup: Java runtimes and game components ----

    val ready = MutableStateFlow(false)
    private var setupJob: Job? = null

    /**
     * Unpacks the engine's Java runtimes and components when they're missing or out of date
     * (first run, or after an app update). Runs by itself; the top screen shows progress.
     */
    fun prepare(context: Context) {
        if (ready.value || setupJob?.isActive == true) return
        setupJob = scope.launch {
            runCatching { com.movtery.zalithlauncher.game.account.AccountsManager.reloadAccounts() }
            val items = buildList {
                Components.entries.forEach { add(it.displayName to UnpackComponentsTask(context, it)) }
                Jre.entries.forEach { jre -> UnpackJreTask(context, jre).takeIf { !it.isCheckFailed() }?.let { add(jre.jreName to it) } }
                add("JNA" to UnpackJnaTask(context))
            }
            val todo = items.filter { (_, t) -> runCatching { t.checkState() }.getOrNull() != InstallableItem.State.FINISHED }
            if (todo.isNotEmpty()) {
                var done = 0
                work.value = Work("Setting up ChestDS", "Unpacking Java and game files…", 0f)
                todo.map { (name, task) ->
                    launch {
                        runCatching { task.run() }.onFailure { e ->
                            work.value = Work("Setup failed", "$name: ${e.message ?: e.javaClass.simpleName}", -1f)
                            return@launch
                        }
                        synchronized(this@Engine) { done++ }
                        work.value = Work("Setting up ChestDS", "Unpacked $name", done.toFloat() / todo.size)
                    }
                }.joinAll()
                if (done < todo.size) return@launch
            }
            if (GameSettings.javaRuntime.getValue().isEmpty()) GameSettings.javaRuntime.save(Jre.JRE_8.jreName)
            RuntimesManager.getRuntimes(forceLoad = true)
            work.value = null
            ready.value = true
        }
    }

    // ---- installing a modpack (.mrpack / CurseForge zip) ----

    /** Installs a modpack file into the ChestDS folder under its own name. Returns the new pack's folder name. */
    suspend fun importPack(context: Context, uri: Uri, title: String): String {
        useChestDSFolder(context)
        return suspendCancellableCoroutine { cont ->
            var watcher: Job? = null
            val importer = ModpackImporter(
                context = context,
                uri = uri,
                scope = scope,
                waitForVersionName = { name -> freeName(name) },
                waitForConfirmMobileData = { true },
            )
            fun end() { watcher?.cancel(); work.value = null; cancelWork = null }
            cancelWork = { importer.cancel(); end(); if (cont.isActive) cont.resumeWithException(java.util.concurrent.CancellationException("Cancelled")) }
            watcher = watch(context, "Installing $title", importer.taskFlow)
            importer.startImport(
                onFinished = { v -> end(); VersionsManager.refresh("ChestDS.import", v); if (cont.isActive) cont.resume(v) },
                onCancelled = { end(); if (cont.isActive) cont.resumeWithException(java.util.concurrent.CancellationException("Cancelled")) },
                onError = { e -> end(); if (cont.isActive) cont.resumeWithException(e) },
            )
        }
    }

    /** [name], or "name 2", "name 3"… if a pack already uses it. */
    fun freeName(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().ifBlank { "New pack" }
        var candidate = clean
        var n = 2
        while (File(GAME_DIR, "versions/$candidate").exists()) candidate = "$clean ${n++}"
        return candidate
    }

    // ---- creating a pack: Minecraft version + loader ----

    enum class Loader(val label: String) { FABRIC("Fabric"), QUILT("Quilt"), NEOFORGE("NeoForge"), FORGE("Forge"), NONE("No mods (vanilla)") }

    /** Minecraft releases, newest first. */
    suspend fun minecraftVersions(): List<String> {
        MinecraftVersions.refreshVersions()
        return MinecraftVersions.allVersions.value.filter { it.type == MinecraftVersion.Type.Release }.map { it.version.id }
    }

    /** Which loaders have a build for [mc]. */
    suspend fun loadersFor(mc: String): List<Loader> = buildList {
        if (runCatching { FabricVersions.fetchFabricLoaderList(mc) }.getOrNull()?.isNotEmpty() == true) add(Loader.FABRIC)
        if (runCatching { QuiltVersions.fetchQuiltLoaderList(mc) }.getOrNull()?.isNotEmpty() == true) add(Loader.QUILT)
        if (runCatching { NeoForgeVersions.fetchNeoForgeList(gameVersion = mc) }.getOrNull()?.isNotEmpty() == true) add(Loader.NEOFORGE)
        if (runCatching { ForgeVersions.fetchForgeList(mc) }.getOrNull()?.isNotEmpty() == true) add(Loader.FORGE)
        add(Loader.NONE)
    }

    /** Installs Minecraft [mc] with the newest stable [loader] as a new pack. Returns its folder name. */
    suspend fun createPack(context: Context, mc: String, loader: Loader, name: String): String {
        useChestDSFolder(context)
        val pack = freeName(name)
        val info = when (loader) {
            Loader.FABRIC -> {
                val list = FabricVersions.fetchFabricLoaderList(mc).orEmpty()
                GameDownloadInfo(
                    gameVersion = mc, customVersionName = pack,
                    fabric = list.firstOrNull { it.stable } ?: list.firstOrNull() ?: error("no Fabric for $mc"),
                    fabricAPI = runCatching { FabricAPIVersions.fetchVersionList(mc)?.firstOrNull() }.getOrNull(),
                )
            }
            Loader.QUILT -> GameDownloadInfo(gameVersion = mc, customVersionName = pack,
                quilt = QuiltVersions.fetchQuiltLoaderList(mc)?.firstOrNull() ?: error("no Quilt for $mc"))
            Loader.NEOFORGE -> GameDownloadInfo(gameVersion = mc, customVersionName = pack,
                neoforge = NeoForgeVersions.fetchNeoForgeList(gameVersion = mc)?.let { l -> l.firstOrNull { !it.isBeta } ?: l.firstOrNull() } ?: error("no NeoForge for $mc"))
            Loader.FORGE -> GameDownloadInfo(gameVersion = mc, customVersionName = pack,
                forge = ForgeVersions.fetchForgeList(mc)?.let { l -> l.firstOrNull { it.isRecommended } ?: l.firstOrNull() } ?: error("no Forge for $mc"))
            Loader.NONE -> GameDownloadInfo(gameVersion = mc, customVersionName = pack)
        }
        return suspendCancellableCoroutine { cont ->
            var watcher: Job? = null
            val installer = GameInstaller(context, info, scope, targetGameFolder = GAME_DIR)
            fun end() { watcher?.cancel(); work.value = null; cancelWork = null }
            cancelWork = { installer.cancelInstall(); end(); if (cont.isActive) cont.resumeWithException(java.util.concurrent.CancellationException("Cancelled")) }
            watcher = watch(context, "Creating $pack", installer.tasksFlow)
            installer.installGame(
                onInstalled = { v ->
                    end()
                    runCatching { VersionConfig.createIsolation(File(GAME_DIR, "versions/$v")).save() }
                    VersionsManager.refresh("ChestDS.create", v)
                    if (cont.isActive) cont.resume(v)
                },
                onError = { e -> end(); if (cont.isActive) cont.resumeWithException(e) },
                onGameAlreadyInstalled = { end(); if (cont.isActive) cont.resumeWithException(IllegalStateException("$pack already exists")) },
            )
        }
    }
}
