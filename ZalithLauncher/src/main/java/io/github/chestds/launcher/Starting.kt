package io.github.chestds.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Shown over the game window until Minecraft draws its first frame (in the game's own process). */
@Composable
fun GameStarting(packName: String, packDir: File) {
    // the same artwork the pack has in ChestDS
    val art = remember(packDir) { Pack(dir = packDir, name = packName, minecraft = "", loader = "Vanilla").art() }
    DesignCanvas(TOP_WIDTH) {
        Box(Modifier.fillMaxSize().background(Ds.Panel).padding(48.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(640.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val artMod = Modifier.size(160.dp).clip(RoundedCornerShape(16.dp))
                if (art != null) FileArt(art, artMod, maxSide = 480) else ChestArt(artMod)
                T("Starting $packName", size = 28.sp, display = true, weight = 700, maxLines = 2)
                T("Minecraft is loading", size = 15.sp, color = Ds.Soft)
                ProgressBar(-1f, Modifier.fillMaxWidth())
            }
        }
    }
}
