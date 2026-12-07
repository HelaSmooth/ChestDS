package io.github.chestds.launcher

import android.content.Context
import com.movtery.zalithlauncher.game.account.AccountsManager
import com.movtery.zalithlauncher.game.renderer.Renderers
import com.movtery.zalithlauncher.setting.GameSettings
import com.movtery.zalithlauncher.setting.RendererSettings
import com.movtery.zalithlauncher.utils.platform.getMaxMemoryForSettings

/** The engine settings ChestDS shows in its own Settings tab. */
object Settings {
    private const val MEMORY_STEP = 512

    fun rendererName(): String {
        Renderers.init()
        val id = RendererSettings.renderer.getValue()
        return Renderers.getRenderers().firstOrNull { it.getUniqueIdentifier() == id }?.getRendererName()
            ?: Renderers.getRenderers().firstOrNull()?.getRendererName() ?: "Default"
    }

    /** Next or previous renderer for every pack that doesn't pick its own. */
    fun cycleRenderer(dir: Int) {
        Renderers.init()
        val all = Renderers.getRenderers()
        if (all.isEmpty()) return
        val i = all.indexOfFirst { it.getUniqueIdentifier() == RendererSettings.renderer.getValue() }.coerceAtLeast(0)
        RendererSettings.renderer.save(all[(i + dir + all.size) % all.size].getUniqueIdentifier())
    }

    /** "Automatic" or e.g. "4.0 GB". */
    fun memoryText(): String {
        val mb = GameSettings.ramAllocation.getValue() ?: return "Automatic"
        return "%.1f GB".format(mb / 1024.0)
    }

    /** Memory for the game in 512 MB steps; below the smallest step is "Automatic". */
    fun stepMemory(context: Context, dir: Int) {
        val max = getMaxMemoryForSettings(context)
        val now = GameSettings.ramAllocation.getValue()
        val next = when {
            now == null && dir > 0 -> 2048
            now == null -> return
            else -> now + dir * MEMORY_STEP
        }
        if (next < 1024) GameSettings.ramAllocation.save(null) else GameSettings.ramAllocation.save(next.coerceAtMost(max))
    }

    fun playerName(): String = AccountsManager.currentAccountFlow.value?.username ?: "Not set (made on first Play)"
}
