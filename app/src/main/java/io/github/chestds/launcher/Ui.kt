package io.github.chestds.launcher

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lays the screen out in the mockup's own units: the top screen is 960 wide and the
 * bottom 620, whatever the panel's real density, so the approved layouts carry over 1:1.
 */
@Composable
fun DesignCanvas(designWidth: Float, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Ds.Panel)) {
        val px = constraints.maxWidth.toFloat()
        val density = Density(px / designWidth, 1f)
        CompositionLocalProvider(LocalDensity provides density) { content() }
    }
}

@Composable
fun T(
    text: String,
    size: TextUnit = 15.sp,
    color: Color = Ds.Text,
    weight: Int = 400,
    display: Boolean = false,
    maxLines: Int = 1,
    modifier: Modifier = Modifier,
) = Text(
    text = text,
    modifier = modifier,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    style = TextStyle(
        fontFamily = if (display) Ds.Display else Ds.Body,
        fontSize = size,
        fontWeight = FontWeight(weight),
        color = color,
        lineHeight = size * 1.15f,
    ),
)

/** A controller button glyph (A, B, X, Y). */
@Composable
fun Glyph(label: String, bg: Color = Ds.Line2, fg: Color = Ds.Text, size: Dp = 22.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        T(label, size = 12.sp, color = fg, weight = 600)
    }
}

@Composable
fun KeyTag(label: String) {
    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Ds.Line2).padding(horizontal = 6.dp, vertical = 2.dp)) {
        T(label, size = 11.sp)
    }
}

@Composable
fun PrimaryButton(label: String, glyph: String?, height: Dp = 52.dp, onClick: () -> Unit) {
    Row(
        Modifier.height(height).clip(RoundedCornerShape(10.dp)).background(Ds.Accent).clickable(onClick = onClick)
            .padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (glyph != null) Glyph(glyph, bg = Ds.OnAccent, fg = Ds.Accent, size = 24.dp)
        T(label, size = 18.sp, color = Ds.OnAccent, weight = 600)
    }
}

@Composable
fun SecondaryButton(label: String, glyph: String?, height: Dp = 52.dp, onClick: () -> Unit) {
    Row(
        Modifier.height(height).clip(RoundedCornerShape(10.dp)).border(2.dp, Ds.Line2, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (glyph != null) Glyph(glyph)
        T(label, size = 15.sp)
    }
}

@Composable
fun Chip(text: String, color: Color = Ds.Soft) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(Ds.Raised).padding(horizontal = 10.dp, vertical = 5.dp)) {
        T(text, size = 12.sp, color = color)
    }
}

/** The chest artwork, used where a pack or world has no picture yet. */
@Composable
fun ChestArt(modifier: Modifier = Modifier) {
    Image(
        bitmap = ImageBitmap.imageResource(R.drawable.ic_chestds),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.None,
        modifier = modifier,
    )
}

/** Loads a picture from the game folder off the main thread; chest art until then or if missing. */
@Composable
fun FileArt(file: File?, modifier: Modifier = Modifier, pixelated: Boolean = false, maxSide: Int = 960) {
    val bitmap by produceState<ImageBitmap?>(null, file?.path, file?.lastModified()) {
        value = file?.let { f ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                    BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val b = bitmap
    if (b != null) {
        Image(
            b, null, contentScale = ContentScale.Crop,
            filterQuality = if (pixelated) FilterQuality.None else FilterQuality.Medium,
            modifier = modifier,
        )
    } else {
        ChestArt(modifier)
    }
}

@Composable
fun Hints(vararg pairs: Pair<String, String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        pairs.forEach { (key, what) ->
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                T(key, size = 12.sp, weight = 700)
                T(what, size = 12.sp, color = Ds.Muted)
            }
        }
    }
}

/** "4:26 PM", refreshed each minute. */
@Composable
fun clockText(): String {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            now = System.currentTimeMillis()
        }
    }
    return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(now))
}

fun ago(time: Long): String {
    if (time <= 0) return "never"
    val m = (System.currentTimeMillis() - time) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 60 * 24 -> "${m / 60} h ago"
        m < 60 * 24 * 2 -> "yesterday"
        else -> "${m / (60 * 24)} days ago"
    }
}
