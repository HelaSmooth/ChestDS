package io.github.chestds.launcher

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class TopScreen { HOME, PACK }
enum class BottomTab(val label: String) { PACKS("Packs"), MODS("Mods"), SETTINGS("Settings") }

/** State shared by the top-screen and bottom-screen activities (same process). */
object AppState {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val packs = MutableStateFlow<List<Pack>>(emptyList())
    val selected = MutableStateFlow(0)
    val top = MutableStateFlow(TopScreen.HOME)
    val bottomTab = MutableStateFlow(BottomTab.PACKS)
    /** Bumped whenever files change, so lists re-read the disk. */
    val revision = MutableStateFlow(0)

    fun refresh() = io.launch {
        val found = PackRepository.scan()
        packs.value = found
        if (selected.value >= found.size) selected.value = 0
        revision.value++
    }

    fun current(): Pack? = packs.value.getOrNull(selected.value)

    fun select(index: Int) {
        val n = packs.value.size
        if (n == 0) return
        selected.value = ((index % n) + n) % n
    }

    fun toggle(mod: ModFile) = io.launch {
        PackRepository.setEnabled(mod, !mod.enabled)
        revision.value++
    }
}
