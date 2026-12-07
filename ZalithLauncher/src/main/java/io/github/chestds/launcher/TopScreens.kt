package io.github.chestds.launcher

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.view.InputDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val TOP_WIDTH = 960f

@Composable
fun TopRoot(hasAccess: Boolean, onGrantAccess: () -> Unit) {
    val mode by AppState.mode.collectAsState()
    val loaded by AppState.loaded.collectAsState()
    val packs by AppState.packs.collectAsState()
    val ready by Engine.ready.collectAsState()
    val work by Engine.work.collectAsState()
    DesignCanvas(TOP_WIDTH) {
        when {
            !hasAccess -> Message(
                title = "ChestDS needs file access",
                body = "Your packs live in ${GAME_DIR.path}. Allow \"All files access\" for ChestDS to continue.",
                action = "Allow access" to onGrantAccess,
            )
            work != null -> WorkScreen(work!!, cancellable = ready)
            !ready -> WorkScreen(Engine.Work("Setting up ChestDS", "Checking Java and game files…", -1f), cancellable = false)
            loaded && packs.isEmpty() -> Message(
                title = "No packs found",
                body = "Add one on the bottom screen: from Modrinth, a .mrpack file, or an empty pack.",
            )
            mode == Mode.HOME -> HomeTop()
            else -> PackTop()
        }
    }
}

@Composable
private fun TopBar(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) { left(); right() }
}

/** "Wi-Fi · 58% · 4:26 PM" */
@Composable
private fun Status() {
    val context = LocalContext.current
    val time = clockText()
    val battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val caps = cm.getNetworkCapabilities(cm.activeNetwork)
    val net = when {
        caps == null -> "Offline"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Online"
    }
    T("$net · $battery% · $time", size = 13.sp, color = Ds.Muted)
}

/** The connected gamepad's name, e.g. "Odin Controller". */
private fun controllerName(): String? = InputDevice.getDeviceIds().asSequence()
    .mapNotNull { InputDevice.getDevice(it) }
    .firstOrNull { d -> !d.isVirtual && (d.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD }
    ?.name

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeTop() {
    val packs by AppState.packs.collectAsState()
    val index by AppState.packIndex.collectAsState()
    val worlds by AppState.worlds.collectAsState()
    val mods by AppState.mods.collectAsState()
    val pack = packs.getOrNull(index) ?: return
    val on = mods.filter { it.enabled }
    val lastWorld = worlds.firstOrNull()
    val renderer by produceState("", pack.dir) { value = withContext(Dispatchers.IO) { pack.renderer() } }
    val controlify = on.any { it.id == "controlify" }
    val controller = controllerName()
    val context = androidx.compose.ui.platform.LocalContext.current
    val memory by produceState<PackFixes.Memory?>(null, pack.dir) {
        value = withContext(Dispatchers.IO) { PackFixes.memory(context.applicationContext, pack.dir) }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            left = { T("CHESTDS", size = 13.sp, color = Ds.Accent, weight = 700, display = true) },
            right = { Status() },
        )
        Row(
            Modifier.weight(1f).padding(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            FileArt(
                pack.art(),
                Modifier.width(360.dp).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Ds.Raised),
            )
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                T("SELECTED PACK", size = 13.sp, color = Ds.Muted)
                T(pack.name, size = 44.sp, weight = 700, display = true, maxLines = 2)
                T(
                    "Minecraft ${pack.minecraft} · ${pack.loader}" + if (pack.loaderId != null) " · ${on.size} mods" else "",
                    size = 15.sp, color = Ds.Soft,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxLines = 2) {
                    on.take(5).forEach { Chip(it.name) }
                    if (on.size > 5) Chip("+${on.size - 5} more", color = Ds.Muted)
                }
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    memory?.takeIf { it.needed > PackFixes.WARN_ABOVE_MB }?.let { m ->
                        T(
                            "⚠ This pack needs ${gb(m.needed)} of memory. The Thor can give it ${gb(m.given)}, " +
                                "so it may load slowly or crash.",
                            size = 13.sp, color = Ds.Amber, weight = 600, maxLines = 2,
                        )
                    }
                    T(
                        if (lastWorld != null) "Last world: ${lastWorld.name} · played ${ago(lastWorld.lastPlayed)}" else "Last world: none yet",
                        size = 13.sp, color = Ds.Muted,
                    )
                    T(
                        "Renderer: $renderer · Controller: " +
                            (controller ?: "none connected") + if (controller != null && controlify) " (Controlify)" else "",
                        size = 13.sp, color = Ds.Muted,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton("Play", "A") { AppState.play() }
                    SecondaryButton("Worlds and mods", "X") { AppState.openPack() }
                    SecondaryButton("Delete pack", null) { AppState.askDelete(pack) }
                }
            }
        }
    }
}

@Composable
private fun PackTop() {
    val pack = AppState.pack() ?: return
    val worlds by AppState.worlds.collectAsState()
    val sel by AppState.worldIndex.collectAsState()
    val focus by AppState.packFocus.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(sel) { list.animateScrollToItem(maxOf(0, sel - 2)) }
    val world = worlds.getOrNull(sel)
    val active = focus == PackFocus.WORLDS

    Column(Modifier.fillMaxSize()) {
        TopBar(
            left = {
                Row {
                    T(pack.name, size = 13.sp, color = Ds.Accent, weight = 600)
                    T(" · Worlds", size = 13.sp, color = Ds.Muted)
                }
            },
            right = { Hints("B" to "Back") },
        )
        Row(
            Modifier.weight(1f).padding(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            LazyColumn(Modifier.width(380.dp).fillMaxHeight(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(worlds) { i, w ->
                    val selected = i == sel
                    val shape = RoundedCornerShape(12.dp)
                    val info by produceState<WorldInfo?>(null, w.dir, w.lastPlayed) { value = withContext(Dispatchers.IO) { WorldReader.read(w) } }
                    Row(
                        Modifier.fillMaxWidth().clip(shape)
                            .background(if (selected) Ds.Raised else Ds.Panel2)
                            .border(
                                if (selected && active) 3.dp else 2.dp,
                                if (selected && active) Ds.Accent else if (selected) Ds.Line2 else Ds.Line,
                                shape,
                            )
                            .clickable {
                                if (selected && active) AppState.play()
                                AppState.packFocus.value = PackFocus.WORLDS
                                AppState.worldIndex.value = i
                            }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FileArt(w.icon, Modifier.size(96.dp, 60.dp).clip(RoundedCornerShape(8.dp)).background(Ds.Line), pixelated = true)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            T(info?.displayName ?: w.name, weight = 600)
                            T("${info?.mode ?: "…"} · played ${ago(w.lastPlayed)}", size = 12.sp, color = Ds.Muted)
                        }
                    }
                }
                item {
                    val selected = sel == worlds.size
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.fillMaxWidth().clip(shape)
                            .dashedBorder(2.dp, if (selected && active) Ds.Accent else Ds.Line2, 12.dp)
                            .clickable { AppState.packFocus.value = PackFocus.WORLDS; AppState.worldIndex.value = worlds.size; AppState.play() }
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlusIcon(18.dp)
                        T("New world", color = Ds.Soft)
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Ds.Panel2).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                FileArt(
                    pack.art() ?: world?.icon,
                    Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(10.dp)).background(Ds.Raised),
                )
                if (world == null) {
                    T("New world", size = 26.sp, display = true, weight = 700)
                    T("Press Play and create it in Minecraft. It will show up here.", size = 13.sp, color = Ds.Muted, maxLines = 3)
                    Spacer(Modifier.weight(1f))
                    Row { MockButton("A  Play", primary = true) { AppState.play() } }
                } else {
                    val info by produceState<WorldInfo?>(null, world.dir, world.lastPlayed) { value = withContext(Dispatchers.IO) { WorldReader.read(world) } }
                    T(info?.displayName ?: world.name, size = 26.sp, display = true, weight = 700)
                    val facts = listOfNotNull(
                        info?.mode,
                        info?.seed?.let { "Seed $it" },
                        info?.position?.let { "Last at $it" },
                    ).joinToString(" · ")
                    T(
                        (if (facts.isNotEmpty()) "$facts. " else "") + "Backups are taken before every mod change.",
                        size = 13.sp, color = Ds.Muted, maxLines = 4,
                    )
                    Spacer(Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MockButton("A  Play", primary = true) { AppState.play() }
                        MockButton("Y  Back up") { AppState.backUp(world) }
                        MockButton("Copy to another pack") { AppState.openSheet(Sheet.CopyWorld(world)) }
                    }
                }
            }
        }
    }
}

/** The pack screen's 46-high buttons, labelled with their key like the mockup ("A  Play"). */
@Composable
fun MockButton(label: String, primary: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.height(46.dp).clip(shape)
            .then(if (primary) Modifier.background(Ds.Accent) else Modifier.border(2.dp, Ds.Line2, shape))
            .clickable(onClick = onClick)
            .padding(horizontal = if (primary) 22.dp else 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        T(label, size = 14.sp, color = if (primary) Ds.OnAccent else Ds.Text, weight = if (primary) 600 else 400)
    }
}

@Composable
fun WorkScreen(work: Engine.Work, cancellable: Boolean) {
    Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(620.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ChestArt(Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)))
            T(work.title, size = 30.sp, display = true, weight = 700)
            T(work.step, size = 15.sp, color = Ds.Soft, maxLines = 3)
            ProgressBar(work.progress, Modifier.fillMaxWidth())
            if (cancellable) Hints("B" to "Cancel")
        }
    }
}

/** ChestDS's progress bar; a negative [progress] means "working, amount unknown" (a sliding block). */
@Composable
fun ProgressBar(progress: Float, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(4.dp)
    Box(modifier.height(8.dp).clip(shape).background(Ds.Line)) {
        if (progress >= 0f) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Ds.Accent))
        } else {
            val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "work")
            val x by t.animateFloat(
                0f, 1f,
                androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween<Float>(1200)),
                label = "slide",
            )
            BoxWithConstraints(Modifier.fillMaxSize()) {
                Box(Modifier.offset(x = maxWidth * x * 0.75f).width(maxWidth * 0.25f).fillMaxHeight().background(Ds.Accent))
            }
        }
    }
}

@Composable
fun Message(title: String, body: String, action: Pair<String, () -> Unit>? = null) {
    Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(620.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ChestArt(Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)))
            T(title, size = 30.sp, display = true, weight = 700)
            T(body, size = 15.sp, color = Ds.Soft, maxLines = 5)
            if (action != null) PrimaryButton(action.first, "A", onClick = action.second)
        }
    }
}

/** e.g. 5000 → "5 GB", 4096 → "4 GB", 3584 → "3.5 GB" (to the nearest half GB). */
private fun gb(mb: Int): String {
    val halves = Math.round(mb / 512.0)
    return if (halves % 2 == 0L) "${halves / 2} GB" else "${halves / 2}.5 GB"
}
