package io.github.chestds.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val BOTTOM_WIDTH = 620f

@Composable
fun BottomRoot() {
    val mode by AppState.mode.collectAsState()
    val sheet by AppState.sheet.collectAsState()
    val inWorld by GameLink.state.collectAsState()
    DesignCanvas(BOTTOM_WIDTH) {
        if (inWorld != null) CompanionRoot()
        else {
            if (mode == Mode.HOME) HomeBottom() else ModsBottom()
            if (sheet != Sheet.None) SheetPanel(sheet)
        }
        GameTextKeyboard()
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Ds.Line))

/** Bottom hint bar; a status message (backups, installs) shows on the left when there is one. */
@Composable
private fun HintBar(vararg pairs: Pair<String, String>) {
    val status by AppState.status.collectAsState()
    Column {
        Divider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T(status.orEmpty(), size = 12.sp, color = Ds.Accent, modifier = Modifier.weight(1f))
            Hints(*pairs)
        }
    }
}

// ---------------- home: Packs / Get packs / Settings ----------------

/** L1 [tab] [tab] [tab] R1, the tab row both bottom screens use. */
@Composable
private fun <E> TabRow(tabs: List<E>, current: E, label: (E) -> String, onPick: (E) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyTag("L1")
        tabs.forEach { t ->
            val on = t == current
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Ds.Accent else Ds.Panel)
                    .clickable { onPick(t) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) { T(label(t), size = 14.sp, color = if (on) Ds.OnAccent else Ds.Soft, weight = if (on) 600 else 400) }
        }
        KeyTag("R1")
    }
}

@Composable
private fun HomeBottom() {
    val tab by AppState.homeTab.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TabRow(HomeTab.entries, tab, { it.label }) { t ->
            AppState.homeTab.value = t
            if (t == HomeTab.GET_PACKS && AppState.packResults.value.isEmpty()) AppState.searchPacks("")
        }
        Divider()
        Box(Modifier.weight(1f)) {
            when (tab) {
                HomeTab.PACKS -> PackGrid()
                HomeTab.GET_PACKS -> GetPacks()
                HomeTab.SETTINGS -> SettingsPanel()
            }
        }
        when (tab) {
            HomeTab.PACKS -> HintBar("A" to "Select", "Y" to "Edit pack", "Select" to "Delete pack", "Start" to "Play")
            HomeTab.GET_PACKS -> HintBar("A" to "Install", "B" to "Back")
            HomeTab.SETTINGS -> HintBar("◀ ▶" to "Change", "B" to "Back")
        }
    }
}

@Composable
private fun PackGrid() {
    val packs by AppState.packs.collectAsState()
    val cursor by AppState.gridIndex.collectAsState()
    val shown by AppState.packIndex.collectAsState()
    val grid = rememberLazyGridState()
    LaunchedEffect(cursor) { grid.animateScrollToItem(cursor) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = grid,
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(packs) { i, p ->
            val focused = i == cursor
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.height(172.dp).clip(shape)
                    .background(if (focused) Ds.Raised else Ds.Panel2)
                    .border(
                        if (focused) 3.dp else 2.dp,
                        if (focused) Ds.Accent else if (i == shown) Ds.Line2 else Ds.Line,
                        shape,
                    )
                    .clickable { AppState.gridIndex.value = i; AppState.pressCard(i) }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FileArt(
                    p.art(),
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (focused) Ds.Line else Ds.Raised),
                    maxSide = 480,
                )
                T(p.name, size = 14.sp, weight = 600)
                T(
                    p.minecraft + if (p.loaderId != null) " · ${p.modCount} mods" else " · Vanilla",
                    size = 11.sp, color = Ds.Muted,
                )
            }
        }
        item {
            val focused = cursor == packs.size
            Column(
                Modifier.height(172.dp).clip(RoundedCornerShape(12.dp))
                    .dashedBorder(2.dp, if (focused) Ds.Accent else Ds.Line2, 12.dp)
                    .clickable { AppState.gridIndex.value = packs.size; AppState.openSheet(Sheet.NewPack) }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PlusIcon(32.dp)
                T("New pack", size = 14.sp, weight = 600, color = Ds.Soft)
                androidx.compose.material3.Text(
                    "From Modrinth, a .mrpack, or your own",
                    style = androidx.compose.ui.text.TextStyle(fontFamily = Ds.Body, fontSize = 11.sp, color = Ds.Muted, textAlign = TextAlign.Center),
                )
            }
        }
    }
}

@Composable
private fun GetPacks() {
    val results by AppState.packResults.collectAsState()
    val cursor by AppState.packResultIndex.collectAsState()
    val query by AppState.packQuery.collectAsState()
    val busy by AppState.busy.collectAsState()
    val grid = rememberLazyGridState()
    LaunchedEffect(Unit) { if (AppState.packResults.value.isEmpty()) AppState.searchPacks(AppState.packQuery.value) }
    LaunchedEffect(cursor) { if (results.isNotEmpty()) grid.animateScrollToItem(cursor) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("Modrinth modpacks", size = 18.sp, display = true, weight = 700, modifier = Modifier.weight(1f))
            SearchField(query, "Search packs", 160.dp, onChange = { AppState.searchPacks(it, wait = 500) }, onSubmit = { AppState.searchPacks(it) })
        }
        if (busy && results.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { T("Loading…", color = Ds.Muted) }
            return
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid,
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(results) { i, p ->
                val focused = i == cursor
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.height(172.dp).clip(shape)
                        .background(if (focused) Ds.Raised else Ds.Panel2)
                        .border(if (focused) 3.dp else 2.dp, if (focused) Ds.Accent else Ds.Line, shape)
                        .clickable { if (focused) AppState.installPack(p) else AppState.packResultIndex.value = i }
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UrlArt(p.iconUrl, Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)))
                    T(p.title, size = 14.sp, weight = 600)
                    T("${compact(p.downloads)} downloads", size = 11.sp, color = Ds.Muted)
                }
            }
        }
    }
}

private fun compact(n: Long) = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.0fK".format(n / 1_000.0)
    else -> n.toString()
}

@Composable
private fun SettingsPanel() {
    val sel by AppState.settingIndex.collectAsState()
    val version by AppState.settingsVersion.collectAsState()
    val renderer = remember(version) { Settings.rendererName() }
    val memory = remember(version) { Settings.memoryText() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ChangeRow("Renderer", renderer, sel == 0) { dir -> AppState.settingIndex.value = 0; if (dir != 0) AppState.changeSetting(0, dir) }
        ChangeRow("Memory for the game", memory, sel == 1) { dir -> AppState.settingIndex.value = 1; if (dir != 0) AppState.changeSetting(1, dir) }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SettingRow("Player", Settings.playerName())
            SettingRow("Game folder", GAME_DIR.path)
            SettingRow("ChestDS", "$CHESTDS_VERSION · game engine from Zalith Launcher (GPL-3.0)")
        }
        Spacer(Modifier.weight(1f))
        T("Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.", size = 11.sp, color = Ds.Muted, maxLines = 2)
    }
}

/**
 * A setting the D-pad changes: left/right steps through its values. On the touch screen ◀ steps
 * back and ▶ forward; the rest of the row selects it. [onStep] gets -1, 1, or 0 for select.
 */
@Composable
private fun ChangeRow(label: String, value: String, selected: Boolean, onStep: (Int) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) Ds.Raised else Ds.Panel2)
            .border(if (selected) 2.dp else 1.dp, if (selected) Ds.Accent else Ds.Line, shape)
            .clickable { onStep(0) }
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(label, size = 14.sp, color = Ds.Soft, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        val color = if (selected) Ds.Text else Ds.Soft
        Box(Modifier.size(44.dp).clickable { onStep(-1) }, contentAlignment = Alignment.Center) { T("◀", size = 15.sp, weight = 600, color = color) }
        T(value, size = 15.sp, weight = 600, color = color)
        Box(Modifier.size(44.dp).clickable { onStep(1) }, contentAlignment = Alignment.Center) { T("▶", size = 15.sp, weight = 600, color = color) }
    }
}

@Composable
private fun SettingRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        T(label, size = 12.sp, color = Ds.Muted)
        T(value, size = 15.sp, maxLines = 2)
    }
}

// ---------------- pack: mods ----------------

@Composable
private fun ModsBottom() {
    val all by AppState.mods.collectAsState()
    val query by AppState.modQuery.collectAsState()
    val notes by AppState.modNotes.collectAsState()
    val updates by AppState.updates.collectAsState()
    val sel by AppState.modIndex.collectAsState()
    val focus by AppState.packFocus.collectAsState()
    val mods = remember(all, query) { AppState.visibleMods() }
    val list = rememberLazyListState()
    LaunchedEffect(sel) { if (mods.isNotEmpty()) list.animateScrollToItem(maxOf(0, sel - 3)) }
    val on = all.count { it.enabled }
    val kind by AppState.content.collectAsState()

    Column(Modifier.fillMaxSize()) {
        TabRow(Content.entries, kind, { it.label }) { AppState.showContent(it); AppState.packFocus.value = PackFocus.MODS }
        Divider()
        if (kind != Content.MODS) { ExtrasList(kind); return@Column }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("$on on · ${all.size - on} off", size = 13.sp, color = Ds.Muted, modifier = Modifier.weight(1f))
            SearchField(query, "Search mods", 140.dp, onChange = { AppState.modQuery.value = it; AppState.modIndex.value = 0; AppState.packFocus.value = PackFocus.MODS })
            AddButton()
        }
        if (mods.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                T(if (all.isEmpty()) "This pack has no mods" else "No mods match \"$query\"", color = Ds.Muted)
            }
        } else {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                itemsIndexed(mods, key = { _, m -> m.file.name.removeSuffix(".disabled") }) { i, m ->
                    val selected = i == sel
                    val shape = RoundedCornerShape(8.dp)
                    val update = updates[m.file]
                    Row(
                        Modifier.fillMaxWidth().clip(shape)
                            .then(if (selected) Modifier.background(Ds.Raised) else Modifier)
                            .then(if (selected && focus == PackFocus.MODS) Modifier.border(2.dp, Ds.Accent, shape) else Modifier)
                            .clickable {
                                AppState.packFocus.value = PackFocus.MODS
                                if (selected) AppState.toggleMod(m) else AppState.modIndex.value = i
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            T(m.name, size = 14.sp, weight = 600, color = if (m.enabled) Ds.Text else Ds.Muted, modifier = Modifier.weight(1f, fill = false))
                            if (update != null) T("update to ${update.number}", size = 12.sp, color = Ds.Amber)
                            else T(notes[m.file].orEmpty(), size = 12.sp, color = Ds.Muted)
                        }
                        T(if (m.enabled) "On" else "Off", size = 12.sp, color = if (m.enabled) Ds.Accent else Ds.Amber)
                    }
                }
            }
        }
        HintBar("A" to "Turn on/off", "X" to "Details", "Y" to "Updates", "Select" to "Add")
    }
}

@Composable
private fun AddButton() = Box(
    Modifier.height(36.dp).clip(RoundedCornerShape(8.dp)).background(Ds.Accent)
        .clickable { AppState.openAdd() }
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) { T("+ Modrinth", size = 13.sp, color = Ds.OnAccent, weight = 600) }

/** Resource packs or shaders of the open pack. */
@Composable
private fun ColumnScope.ExtrasList(kind: Content) {
    val items by AppState.extras.collectAsState()
    val sel by AppState.extraIndex.collectAsState()
    val focus by AppState.packFocus.collectAsState()
    val pack = AppState.pack()
    val list = rememberLazyListState()
    LaunchedEffect(sel) { if (items.isNotEmpty()) list.animateScrollToItem(maxOf(0, sel - 3)) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val summary = when (kind) {
            Content.SHADERS -> items.firstOrNull { it.enabled }?.let { "Using ${it.name}" } ?: "Shaders off"
            else -> "${items.count { it.enabled }} on · ${items.count { !it.enabled }} off"
        }
        T(summary, size = 13.sp, color = Ds.Muted, modifier = Modifier.weight(1f))
        AddButton()
    }
    if (items.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            T(
                if (kind == Content.SHADERS && pack != null && Extras.shaderMod(pack) == null) "Vanilla packs can't run shaders"
                else "No ${kind.noun} yet",
                color = Ds.Muted,
            )
        }
    } else {
        LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            itemsIndexed(items, key = { _, f -> f.file.name }) { i, f ->
                val selected = i == sel
                val shape = RoundedCornerShape(8.dp)
                Row(
                    Modifier.fillMaxWidth().clip(shape)
                        .then(if (selected) Modifier.background(Ds.Raised) else Modifier)
                        .then(if (selected && focus == PackFocus.MODS) Modifier.border(2.dp, Ds.Accent, shape) else Modifier)
                        .clickable {
                            AppState.packFocus.value = PackFocus.MODS
                            if (selected) AppState.toggleExtra(f) else AppState.extraIndex.value = i
                        }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    T(f.name, size = 14.sp, weight = 600, color = if (f.enabled) Ds.Text else Ds.Muted, modifier = Modifier.weight(1f))
                    T(
                        if (kind == Content.SHADERS) (if (f.enabled) "In use" else "Off") else (if (f.enabled) "On" else "Off"),
                        size = 12.sp, color = if (f.enabled) Ds.Accent else Ds.Amber,
                    )
                }
            }
        }
    }
    HintBar(if (kind == Content.SHADERS) "A" to "Use / turn off" else "A" to "Turn on/off", "Select" to "Add")
}

// ---------------- panels over the bottom screen ----------------

@Composable
private fun SheetPanel(sheet: Sheet) {
    val index by AppState.sheetIndex.collectAsState()
    Box(
        Modifier.fillMaxSize().background(Ds.Ground.copy(alpha = 0.7f)).clickable(onClick = AppState::closeSheet),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp).clip(RoundedCornerShape(14.dp)).background(Ds.Panel)
                .border(2.dp, Ds.Line, RoundedCornerShape(14.dp)).clickable(enabled = false) {}.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (sheet) {
                Sheet.NewPack -> {
                    T("New pack", size = 20.sp, display = true, weight = 700)
                    listOf("From Modrinth", "A .mrpack file", "Create your own").forEachIndexed { i, label ->
                        Option(label, i == index) { AppState.chooseNewPack(i) }
                    }
                }
                is Sheet.CopyWorld -> {
                    T("Copy ${sheet.world.name} to…", size = 20.sp, display = true, weight = 700)
                    val targets = AppState.copyTargets()
                    if (targets.isEmpty()) T("No other pack runs Minecraft ${AppState.pack()?.minecraft} or newer.", color = Ds.Muted)
                    targets.forEachIndexed { i, p -> Option(p.name, i == index) { AppState.copyWorld(sheet.world, p) } }
                }
                is Sheet.DeletePack -> {
                    val choices = remember(sheet) { AppState.deleteChoices(sheet.pack) }
                    val worlds = remember(sheet) { sheet.pack.worlds().size }
                    T("Delete ${sheet.pack.name}?", size = 20.sp, display = true, weight = 700)
                    T(
                        "This removes the pack from the Thor: its mods, settings and " +
                            (if (worlds == 1) "1 world" else "$worlds worlds") +
                            ". Backups already in ChestDS/backups are kept.",
                        size = 13.sp, color = Ds.Soft, maxLines = 3,
                    )
                    choices.forEachIndexed { i, c -> Option(c.label, i == index) { AppState.chooseDelete(sheet.pack, c) } }
                }
                is Sheet.ModDetails -> ModDetails(sheet.mod)
                Sheet.AddMods -> AddMods(index)
                Sheet.CreatePack -> CreatePack(index)
                Sheet.None -> Unit
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Hints("A" to "Choose", "B" to "Close") }
        }
    }
}

@Composable
private fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) Ds.Raised else Ds.Panel2)
            .border(if (selected) 2.dp else 1.dp, if (selected) Ds.Accent else Ds.Line, shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) { T(label, weight = 600) }
}

@Composable
private fun ModDetails(opened: ModFile) {
    val updates by AppState.updates.collectAsState()
    val all by AppState.mods.collectAsState()
    val mod = remember(all, opened) { AppState.current(opened) }
    val update = updates[mod.file]
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        T(mod.name, size = 20.sp, display = true, weight = 700, modifier = Modifier.weight(1f, fill = false))
        T(mod.version, size = 13.sp, color = Ds.Muted)
    }
    if (mod.description.isNotBlank()) T(mod.description, size = 13.sp, color = Ds.Soft, maxLines = 5)
    if (mod.authors.isNotEmpty()) T("By " + mod.authors.joinToString(", "), size = 12.sp, color = Ds.Muted)
    val needs = mod.depends.filter { it !in setOf("minecraft", "java", "fabricloader") }
    if (needs.isNotEmpty()) T("Needs: " + needs.joinToString(", "), size = 12.sp, color = Ds.Muted, maxLines = 2)
    if (mod.breaks.isNotEmpty()) T("Doesn't work with: " + mod.breaks.entries.joinToString(", ") { (id, r) -> if (r == listOf("*")) id else "$id ${r.joinToString(" or ")}" }, size = 12.sp, color = Ds.Muted, maxLines = 2)
    T(mod.file.name, size = 11.sp, color = Ds.Muted)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val key = if (update == null) "A  " else ""
        MockButton(key + if (mod.enabled) "Turn off" else "Turn on", primary = update == null) { AppState.toggleMod(mod); AppState.closeSheet() }
        if (update != null) MockButton("A  Update to ${update.number}", primary = true) { AppState.updateMod(mod) }
    }
}

@Composable
private fun AddMods(index: Int) {
    val results by AppState.modResults.collectAsState()
    val packMods by AppState.mods.collectAsState()
    val installed = remember(packMods, results) { results.filter(AppState::isInstalled).map { it.id }.toSet() }
    val query by AppState.addQuery.collectAsState()
    val busy by AppState.busy.collectAsState()
    val pack = AppState.pack()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            val kind by AppState.content.collectAsState()
            T("Add ${kind.noun}", size = 20.sp, display = true, weight = 700)
            T(
                "For Minecraft ${pack?.minecraft}" + when (kind) {
                    Content.MODS -> " · ${pack?.loader}"
                    Content.SHADERS -> " · adds Iris if needed"
                    Content.RESOURCES -> ""
                },
                size = 12.sp, color = Ds.Muted,
            )
        }
        SearchField(query, "Search", 140.dp, onChange = { AppState.searchMods(it, wait = 500) }, onSubmit = { AppState.searchMods(it) })
    }
    val list = rememberLazyListState()
    LaunchedEffect(index) { if (results.isNotEmpty()) list.animateScrollToItem(maxOf(0, index - 2)) }
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        if (busy && results.isEmpty()) T("Loading…", color = Ds.Muted, modifier = Modifier.align(Alignment.Center))
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(results) { i, p ->
                val selected = i == index
                val shape = RoundedCornerShape(8.dp)
                Row(
                    Modifier.fillMaxWidth().clip(shape)
                        .background(if (selected) Ds.Raised else Ds.Panel2)
                        .then(if (selected) Modifier.border(2.dp, Ds.Accent, shape) else Modifier)
                        .clickable { if (selected) AppState.installMod(p) else AppState.sheetIndex.value = i }
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    UrlArt(p.iconUrl, Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)))
                    Column(Modifier.weight(1f)) {
                        T(p.title, size = 14.sp, weight = 600)
                        T(p.description, size = 11.sp, color = Ds.Muted)
                    }
                    if (p.id in installed) T("Installed", size = 11.sp, color = Ds.Accent)
                    else T(compact(p.downloads), size = 11.sp, color = Ds.Muted)
                }
            }
        }
    }
}

@Composable
private fun CreatePack(index: Int) {
    val versions by AppState.createVersions.collectAsState()
    val mc by AppState.createVersion.collectAsState()
    val loaders by AppState.createLoaders.collectAsState()
    val busy by AppState.busy.collectAsState()
    T("Create your own", size = 20.sp, display = true, weight = 700)
    T(
        if (mc == null) "Choose a Minecraft version" else "Minecraft $mc: choose a mod loader",
        size = 13.sp, color = Ds.Muted,
    )
    val items: List<String> = if (mc == null) versions else loaders.map { it.label }
    val list = rememberLazyListState()
    LaunchedEffect(index, mc) { if (items.isNotEmpty()) list.animateScrollToItem(maxOf(0, index - 3)) }
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        if (busy && items.isEmpty()) T("Loading…", color = Ds.Muted, modifier = Modifier.align(Alignment.Center))
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(items) { i, label ->
                Option(label, i == index) {
                    if (i == index) AppState.onKey(android.view.KeyEvent.KEYCODE_BUTTON_A) else AppState.sheetIndex.value = i
                }
            }
        }
    }
    if (mc != null) T("Fabric works with the most mods and shaders.", size = 12.sp, color = Ds.Muted)
}
