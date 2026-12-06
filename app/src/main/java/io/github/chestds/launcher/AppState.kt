package io.github.chestds.launcher

import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class Mode { HOME, PACK }
enum class HomeTab(val label: String) { PACKS("Packs"), SETTINGS("Settings") }
/** In a pack, which list the D-pad moves in: worlds (top screen) or mods (bottom screen). */
enum class PackFocus { WORLDS, MODS }

sealed interface Command {
    data object Play : Command
    data object Quit : Command
}

/** Everything both screens show. Both activities live in one process and read this. */
object AppState {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val packs = MutableStateFlow<List<Pack>>(emptyList())
    val packIndex = MutableStateFlow(0)
    val worlds = MutableStateFlow<List<World>>(emptyList())
    val mods = MutableStateFlow<List<ModFile>>(emptyList())
    val loaded = MutableStateFlow(false)

    val mode = MutableStateFlow(Mode.HOME)
    val homeTab = MutableStateFlow(HomeTab.PACKS)
    val packFocus = MutableStateFlow(PackFocus.WORLDS)
    val worldIndex = MutableStateFlow(0)
    val modIndex = MutableStateFlow(0)

    /** One-shot requests for the top activity (it owns launching other apps). */
    val commands = MutableSharedFlow<Command>(extraBufferCapacity = 4)

    fun pack(): Pack? = packs.value.getOrNull(packIndex.value)

    fun refresh() = io.launch {
        val found = PackRepository.scan()
        packs.value = found
        if (packIndex.value >= found.size) packIndex.value = 0
        loadPack()
        loaded.value = true
    }

    private fun loadPack() {
        val p = pack()
        worlds.value = p?.worlds().orEmpty()
        mods.value = p?.mods().orEmpty()
        worldIndex.value = worldIndex.value.coerceIn(0, maxOf(0, worlds.value.size - 1))
        modIndex.value = modIndex.value.coerceIn(0, maxOf(0, mods.value.size - 1))
    }

    fun selectPack(i: Int) {
        if (packs.value.isEmpty()) return
        packIndex.value = i.coerceIn(0, packs.value.size - 1)
        worldIndex.value = 0
        modIndex.value = 0
        io.launch { loadPack() }
    }

    fun openPack(i: Int = packIndex.value) {
        if (packs.value.isEmpty()) return
        if (i != packIndex.value) selectPack(i)
        packFocus.value = PackFocus.WORLDS
        mode.value = Mode.PACK
    }

    fun toggleMod(i: Int = modIndex.value) {
        val mod = mods.value.getOrNull(i) ?: return
        modIndex.value = i
        io.launch {
            PackRepository.setEnabled(mod, !mod.enabled)
            val name = mod.name
            mods.value = pack()?.mods().orEmpty()
            // keep the cursor on the same mod after re-sorting
            mods.value.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.let { modIndex.value = it }
        }
    }

    fun play() {
        commands.tryEmit(Command.Play)
    }

    /** Controller input from whichever screen has focus. Returns true if used. */
    fun onKey(code: Int): Boolean {
        val gridCols = 3
        when (mode.value) {
            Mode.HOME -> when (code) {
                KeyEvent.KEYCODE_BUTTON_L1 -> homeTab.value = HomeTab.entries[(homeTab.value.ordinal + HomeTab.entries.size - 1) % HomeTab.entries.size]
                KeyEvent.KEYCODE_BUTTON_R1 -> homeTab.value = HomeTab.entries[(homeTab.value.ordinal + 1) % HomeTab.entries.size]
                KeyEvent.KEYCODE_DPAD_LEFT -> selectPack(packIndex.value - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> selectPack(packIndex.value + 1)
                KeyEvent.KEYCODE_DPAD_UP -> selectPack(packIndex.value - gridCols)
                KeyEvent.KEYCODE_DPAD_DOWN -> selectPack(packIndex.value + gridCols)
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER -> play()
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> openPack()
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> commands.tryEmit(Command.Quit)
                else -> return false
            }
            Mode.PACK -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> packFocus.value = PackFocus.WORLDS
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> packFocus.value = PackFocus.MODS
                KeyEvent.KEYCODE_DPAD_UP -> step(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER ->
                    if (packFocus.value == PackFocus.MODS) toggleMod() else play()
                KeyEvent.KEYCODE_BUTTON_START -> play()
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> mode.value = Mode.HOME
                else -> return false
            }
        }
        return true
    }

    private fun step(d: Int) {
        if (packFocus.value == PackFocus.WORLDS) {
            val n = worlds.value.size
            if (n > 0) worldIndex.value = (worldIndex.value + d).coerceIn(0, n - 1)
        } else {
            val n = mods.value.size
            if (n > 0) modIndex.value = (modIndex.value + d).coerceIn(0, n - 1)
        }
    }
}
