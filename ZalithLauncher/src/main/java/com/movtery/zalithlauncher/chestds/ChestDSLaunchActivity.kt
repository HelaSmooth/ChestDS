/*
 * ChestDS additions to Zalith Launcher 2
 * Copyright (C) 2026 ChestDS contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.chestds

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.movtery.zalithlauncher.game.account.Account
import com.movtery.zalithlauncher.game.account.AccountType
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.launch.GameLaunchFlow
import com.movtery.zalithlauncher.game.multirt.RuntimesManager
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.game.plugin.PluginLoader
import com.movtery.zalithlauncher.notification.NotificationManager
import com.movtery.zalithlauncher.game.version.installed.VersionsManager
import com.movtery.zalithlauncher.ui.toAndroidString
import com.movtery.zalithlauncher.setting.ControlSettings
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.setting.enums.GamepadInputMode
import com.movtery.zalithlauncher.ui.base.BaseAppCompatActivity
import com.movtery.zalithlauncher.ui.screens.content.elements.QuickPlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.io.File

/**
 * Started by ChestDS's Play button: runs one pack from the ChestDS game folder, without Zalith's UI.
 *
 * Extras: [EXTRA_PACK] version folder name (required), [EXTRA_WORLD] save folder to open directly,
 * [EXTRA_GAME_DIR] game folder (default /sdcard/ChestDS/.minecraft).
 */
class ChestDSLaunchActivity : BaseAppCompatActivity() {
    private var message by mutableStateOf("Starting…")
    private var failed by mutableStateOf(false)
    /** Before the engine starts: ChestDS's own step (e.g. downloading CurseForge files) and its progress. */
    private var preStep by mutableStateOf<String?>(null)
    private var preProgress by mutableStateOf(-1f)
    private var flow: GameLaunchFlow? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // the same startup Zalith's main screen does, which this screen replaces
        Renderers.init()
        PluginLoader.loadAllPlugins(this, false)
        refreshData()
        NotificationManager.initManager(this)
        applyChestDSDefaults()
        val packName = intent.getStringExtra(EXTRA_PACK)
        val art = packName?.let { File(io.github.chestds.launcher.GAME_DIR, "versions/$it") }
            ?.let { dir -> io.github.chestds.launcher.PackRepository.scan().firstOrNull { it.dir == dir }?.art() }
        hideBars()
        setContent {
            val tasks = flow?.tasksFlow?.collectAsState()?.value.orEmpty()
            val running = tasks.firstOrNull { it.task.stage.collectAsState().value == com.movtery.zalithlauncher.coroutine.TaskStage.RUNNING }
            val done = tasks.count { it.task.stage.collectAsState().value == com.movtery.zalithlauncher.coroutine.TaskStage.COMPLETED }
            val part = running?.task?.progress?.collectAsState()?.value?.takeIf { it >= 0f } ?: 0f
            ChestDSStartScreen(
                art = art,
                title = message,
                step = when {
                    failed -> null
                    preStep != null -> preStep
                    running != null -> running.title.toAndroidString(this@ChestDSLaunchActivity)
                    else -> "Getting ready…"
                },
                progress = if (preStep != null) preProgress else if (tasks.isEmpty()) -1f else (done + part) / tasks.size,
                failed = failed,
            )
        }
        start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (flow == null && !starting) start(intent)
    }

    /** True from Play until the game starts or fails: a second Play meanwhile is ignored. */
    private var starting = false

    private fun start(intent: Intent) {
        if (starting) return
        starting = true
        val pack = intent.getStringExtra(EXTRA_PACK) ?: return fail("No pack was given")
        val world = intent.getStringExtra(EXTRA_WORLD)
        val gameDir = intent.getStringExtra(EXTRA_GAME_DIR)
            ?: File(Environment.getExternalStorageDirectory(), "ChestDS/.minecraft").absolutePath

        // First run: ChestDS unpacks the Java runtimes before Play is offered.
        if (RuntimesManager.getRuntimes().isEmpty()) return fail("ChestDS is still setting up. Try again in a moment.")

        message = "Starting $pack"
        lifecycleScope.launch {
            val account = withContext(Dispatchers.IO) { ensureAccount(gameDir, pack) }
                ?: return@launch fail("No player profile yet")
            // CurseForge-only files the pack lists (Missing Mods Checker): without them the game waits forever
            val packDir = File(gameDir, "versions/$pack")
            if (io.github.chestds.launcher.CurseForgeFiles.missing(packDir).isNotEmpty()) {
                val failedFiles = withContext(Dispatchers.IO) {
                    io.github.chestds.launcher.CurseForgeFiles.fetch(packDir) { name, i, n ->
                        runOnUiThread { preStep = "Downloading from CurseForge ($i of $n): $name"; preProgress = (i - 1f) / n }
                    }
                }
                preStep = null
                if (failedFiles.isNotEmpty()) return@launch fail(
                    "Couldn't download ${failedFiles.size} file${if (failedFiles.size == 1) "" else "s"} this pack needs from CurseForge: " +
                        failedFiles.take(3).joinToString(", ") + if (failedFiles.size > 3) "…" else ""
                )
            }
            runCatching { io.github.chestds.launcher.ControlifyAuto.lastPackFile.writeText(packDir.path) }
            // every modded pack plays with Controlify (packs installed before ChestDS added it get it here)
            withContext(Dispatchers.IO) {
                val p = runCatching { io.github.chestds.launcher.PackRepository.readPack(packDir) }.getOrNull()
                if (p != null && io.github.chestds.launcher.ControlifyAuto.needed(p)) {
                    runOnUiThread { preStep = "Adding Controlify for the controller"; preProgress = -1f }
                    io.github.chestds.launcher.ControlifyAuto.ensure(p)
                    // Minecraft 26.3 also needs ChestDS's controller bridge next to Controlify
                    io.github.chestds.launcher.PackRepository.ensureBridge(applicationContext, p, p.mods())
                    runOnUiThread { preStep = null }
                }
            }
            withContext(Dispatchers.IO) {
                // the bottom screen's companion: the mod in the game, and no stale connection from the last game
                io.github.chestds.launcher.GameLink.forgetOldGame(applicationContext)
                runCatching { io.github.chestds.launcher.PackRepository.readPack(packDir) }.getOrNull()
                    ?.let { io.github.chestds.launcher.PackRepository.ensureCompanion(applicationContext, it) }
                io.github.chestds.launcher.PackFixes.beforeLaunch(applicationContext, packDir)
            }
            val version = withContext(Dispatchers.IO) { VersionsManager.loadVersion(gameDir, pack) }
                ?.takeIf { it.isValid() }
                ?: return@launch fail("$pack isn't installed in $gameDir")
            version.offlineAccountLogin = false
            version.quickPlaySingle = world?.let { QuickPlay.Save(it) }
            message = "Starting $pack"
            flow = GameLaunchFlow(lifecycleScope).also {
                it.launch(
                    context = this@ChestDSLaunchActivity,
                    version = version,
                    exitActivity = { finish() },
                    onError = { e -> fail(e.title.toAndroidString(this@ChestDSLaunchActivity) + ": " + e.message.toAndroidString(this@ChestDSLaunchActivity)) },
                    onReloginRequired = { fail("${it.username} needs to sign in again") },
                    onRefreshFailed = { a, _ -> fail("Couldn't check ${a.username}'s sign-in") },
                    onRendererDeclined = { fail("Renderer not supported for this version") },
                    onComplete = { flow = null },
                )
            }
        }
    }

    /**
     * The current account, or an offline profile for the player this game folder last saw,
     * so their existing worlds load with their own inventory and position.
     */
    private suspend fun ensureAccount(gameDir: String, pack: String): Account? {
        AccountsManager.reloadAccounts()
        withTimeoutOrNull(3000) {
            while (AccountsManager.currentAccountFlow.value == null) delay(100)
        }
        AccountsManager.currentAccountFlow.value?.let { return it }

        val cache = listOf(File(gameDir, "versions/$pack/usercache.json"), File(gameDir, "usercache.json"))
            .firstOrNull { it.isFile } ?: return null
        val entry = runCatching { JSONArray(cache.readText()).optJSONObject(0) }.getOrNull() ?: return null
        val name = entry.optString("name").ifBlank { return null }
        val uuid = entry.optString("uuid").ifBlank { return null }
        val account = Account(username = name, profileId = uuid.replace("-", ""), accountType = AccountType.LOCAL.tag)
        AccountsManager.suspendSaveAccount(account)
        AccountsManager.setCurrentAccount(account)
        return AccountsManager.currentAccountFlow.value
    }

    /**
     * Once per install: the settings the Thor + Controlify setup needs, instead of Zalith's defaults.
     * - MobileGlues: Krypton Wrapper can fail on 26.x ("No supported graphics backend").
     * - SDL Direct: Mapped mode turns the controller into fake keys on top of Controlify's input.
     * - No auto keyboard: it steals D-pad releases at text boxes, so a direction sticks.
     */
    private fun applyChestDSDefaults() {
        val prefs = getSharedPreferences("chestds", MODE_PRIVATE)
        val had = prefs.getInt("defaults", 0)
        if (had >= DEFAULTS_VERSION) return
        if (had < 1) RendererSettings.renderer.save(MOBILEGLUES_ID)
        ControlSettings.gamepadControl.save(true)
        ControlSettings.gamepadInputMode.save(GamepadInputMode.SdlDirect)
        ControlSettings.sdlAutoShowIme.save(false)
        // nothing of the engine's own UI over the game: no menu bubble/FPS, no log, no gamepad-mode prompt,
        // and Minecraft's title screen says ChestDS rather than the engine's name
        com.movtery.zalithlauncher.setting.GameUiSettings.showMenuBall.save(false)
        com.movtery.zalithlauncher.setting.GameUiSettings.showFPS.save(false)
        com.movtery.zalithlauncher.setting.GameSettings.showLogAutomatic.save(false)
        com.movtery.zalithlauncher.setting.GameSettings.versionCustomInfo.save("ChestDS")
        com.movtery.zalithlauncher.ui.control.gamepad.GamepadPrefs.inputModePrompted = true
        prefs.edit().putInt("defaults", DEFAULTS_VERSION).apply()
    }

    private fun hideBars() {
        val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    private fun fail(text: String) {
        runOnUiThread {
            starting = false
            message = text
            failed = true
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (failed && event.action == android.view.KeyEvent.ACTION_UP &&
            event.keyCode in setOf(android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK)
        ) {
            finish(); return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        const val ACTION_PLAY = "io.github.chestds.action.PLAY"
        const val EXTRA_PACK = "pack"
        const val EXTRA_WORLD = "world"
        const val EXTRA_GAME_DIR = "gameDir"
        private const val DEFAULTS_VERSION = 2
        private const val MOBILEGLUES_ID = "acaf8100-bbaf-4d68-b30d-38bf42fcd640"
    }
}

/** ChestDS's "Starting…" screen: the pack's art, what the engine is doing, a progress bar. */
@androidx.compose.runtime.Composable
private fun ChestDSStartScreen(art: File?, title: String, step: String?, progress: Float, failed: Boolean) {
    io.github.chestds.launcher.DesignCanvas(io.github.chestds.launcher.TOP_WIDTH) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            Column(
                Modifier.width(640.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                val artMod = Modifier.size(160.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                if (art != null) io.github.chestds.launcher.FileArt(art, artMod, maxSide = 480) else io.github.chestds.launcher.ChestArt(artMod)
                io.github.chestds.launcher.T(title, size = 28.sp, display = true, weight = 700, maxLines = 2,
                    color = if (failed) io.github.chestds.launcher.Ds.Amber else io.github.chestds.launcher.Ds.Text)
                if (step != null) io.github.chestds.launcher.T(step, size = 15.sp, color = io.github.chestds.launcher.Ds.Soft, maxLines = 2)
                if (!failed) io.github.chestds.launcher.ProgressBar(progress, Modifier.fillMaxWidth())
                else io.github.chestds.launcher.Hints("B" to "Back")
            }
        }
    }
}
