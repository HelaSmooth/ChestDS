package io.github.chestds.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val BOTTOM_WIDTH = 620f

@Composable
fun BottomRoot() {
    val mode by AppState.mode.collectAsState()
    DesignCanvas(BOTTOM_WIDTH) {
        if (mode == Mode.HOME) HomeBottom() else ModsBottom()
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Ds.Line))

@Composable
private fun HintBar(vararg pairs: Pair<String, String>) {
    Column {
        Divider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) {
            Hints(*pairs)
        }
    }
}

@Composable
private fun HomeBottom() {
    val tab by AppState.homeTab.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyTag("L1")
            HomeTab.entries.forEach { t ->
                val on = t == tab
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Ds.Accent else Ds.Panel)
                        .clickable { AppState.homeTab.value = t }.padding(horizontal = 14.dp, vertical = 8.dp),
                ) { T(t.label, size = 14.sp, color = if (on) Ds.OnAccent else Ds.Soft, weight = if (on) 600 else 400) }
            }
            KeyTag("R1")
        }
        Divider()
        Box(Modifier.weight(1f)) {
            when (tab) {
                HomeTab.PACKS -> PackGrid()
                HomeTab.SETTINGS -> SettingsPanel()
            }
        }
        HintBar("A" to "Play", "X" to "Worlds and mods", "L1/R1" to "Tabs")
    }
}

@Composable
private fun PackGrid() {
    val packs by AppState.packs.collectAsState()
    val sel by AppState.packIndex.collectAsState()
    val grid = rememberLazyGridState()
    LaunchedEffect(sel) { if (packs.isNotEmpty()) grid.animateScrollToItem(sel) }
    if (packs.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { T("No packs yet", color = Ds.Muted) }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = grid,
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(packs) { i, p ->
            val selected = i == sel
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.height(172.dp).clip(shape)
                    .background(if (selected) Ds.Raised else Ds.Panel2)
                    .border(if (selected) 3.dp else 2.dp, if (selected) Ds.Accent else Ds.Line, shape)
                    .clickable { if (selected) AppState.openPack(i) else AppState.selectPack(i) }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FileArt(
                    p.latestScreenshot(),
                    Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Ds.Line),
                    maxSide = 480,
                )
                T(p.name, size = 14.sp, weight = 600)
                T("${p.minecraft} · ${p.loader.substringBefore(' ')}", size = 11.sp, color = Ds.Muted)
            }
        }
    }
}

@Composable
private fun SettingsPanel() {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingRow("Game folder", GAME_DIR.path)
        SettingRow("Starts games with", "Zalith Launcher")
        SettingRow("Version", BuildConfig.VERSION_NAME)
        Spacer(Modifier.weight(1f))
        T("Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.", size = 11.sp, color = Ds.Muted, maxLines = 2)
    }
}

@Composable
private fun SettingRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        T(label, size = 12.sp, color = Ds.Muted)
        T(value, size = 15.sp, maxLines = 2)
    }
}

@Composable
private fun ModsBottom() {
    val mods by AppState.mods.collectAsState()
    val sel by AppState.modIndex.collectAsState()
    val focus by AppState.packFocus.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(sel) { if (mods.isNotEmpty()) list.animateScrollToItem(maxOf(0, sel - 3)) }
    val on = mods.count { it.enabled }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("Mods", size = 18.sp, display = true, weight = 700)
            T("$on on · ${mods.size - on} off", size = 13.sp, color = Ds.Muted)
        }
        Divider()
        if (mods.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { T("This pack has no mods", color = Ds.Muted) }
        } else {
            LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                itemsIndexed(mods, key = { _, m -> m.file.name.removeSuffix(".disabled") }) { i, m ->
                    val selected = i == sel
                    val shape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier.fillMaxWidth().clip(shape)
                            .then(if (selected) Modifier.background(Ds.Raised) else Modifier)
                            .then(if (selected && focus == PackFocus.MODS) Modifier.border(2.dp, Ds.Accent, shape) else Modifier)
                            .clickable { AppState.packFocus.value = PackFocus.MODS; AppState.toggleMod(i) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        T(m.name, size = 14.sp, weight = 600, color = if (m.enabled) Ds.Text else Ds.Muted, modifier = Modifier.weight(1f, fill = false))
                        T(m.version, size = 12.sp, color = Ds.Muted, modifier = Modifier.weight(1f))
                        T(if (m.enabled) "On" else "Off", size = 12.sp, color = if (m.enabled) Ds.Accent else Ds.Amber)
                    }
                }
            }
        }
        HintBar(
            *(if (focus == PackFocus.MODS) arrayOf("A" to "Turn on/off", "◀" to "Worlds") else arrayOf("▶" to "Mods", "A" to "Play")),
            "B" to "Back",
        )
    }
}
