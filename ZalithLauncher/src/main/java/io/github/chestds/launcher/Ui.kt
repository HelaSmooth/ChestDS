package io.github.chestds.launcher

import com.movtery.zalithlauncher.R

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawBehind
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

/** Picture from the web (Modrinth icons), cached on disk. */
@Composable
fun UrlArt(url: String?, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, url) {
        value = url?.let { u ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(context.cacheDir, "icons/" + u.hashCode().toUInt().toString(16))
                    if (!f.isFile) {
                        f.parentFile?.mkdirs()
                        java.net.URL(u).openStream().use { input -> f.outputStream().use { input.copyTo(it) } }
                    }
                    BitmapFactory.decodeFile(f.path)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val b = bitmap
    if (b != null) Image(b, null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium, modifier = modifier)
    else Box(modifier.background(Ds.Line))
}

/** The mockup's dashed outline for "New pack" / "New world". */
fun Modifier.dashedBorder(width: Dp, color: Color, radius: Dp): Modifier = this.drawBehind {
    val stroke = width.toPx()
    drawRoundRect(
        color = color,
        topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()),
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = stroke,
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(stroke * 3, stroke * 2)),
        ),
    )
}

/** The mockup's "+" (24-unit grid, round caps). */
@Composable
fun PlusIcon(size: Dp, color: Color = Ds.Accent) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val u = this.size.width / 24f
        val s = androidx.compose.ui.graphics.drawscope.Stroke(width = 2 * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(12 * u, 5 * u), androidx.compose.ui.geometry.Offset(12 * u, 19 * u), s.width, s.cap)
        drawLine(color, androidx.compose.ui.geometry.Offset(5 * u, 12 * u), androidx.compose.ui.geometry.Offset(19 * u, 12 * u), s.width, s.cap)
    }
}

/** Keeps the keyboard from taking over the whole bottom screen, so the field and results stay visible. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private val NoFullscreenKeyboard = androidx.compose.ui.platform.PlatformTextInputInterceptor { request, next ->
    next.startInputMethod(object : androidx.compose.ui.platform.PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection {
            val connection = request.createInputConnection(outAttributes)
            outAttributes.imeOptions = outAttributes.imeOptions or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            return connection
        }
    })
}

/** The mockup's search box: magnifier + borderless text field on a raised pill. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SearchField(value: String, placeholder: String, width: Dp, onChange: (String) -> Unit, onSubmit: (String) -> Unit = {}) {
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(8.dp)).background(Ds.Raised).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
            val u = this.size.width / 24f
            drawCircle(Ds.Muted, radius = 7 * u, center = androidx.compose.ui.geometry.Offset(11 * u, 11 * u), style = androidx.compose.ui.graphics.drawscope.Stroke(2 * u))
            drawLine(Ds.Muted, androidx.compose.ui.geometry.Offset(20 * u, 20 * u), androidx.compose.ui.geometry.Offset(16.5f * u, 16.5f * u), 2 * u)
        }
        Box(Modifier.width(width), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) T(placeholder, size = 13.sp, color = Ds.Muted)
            androidx.compose.ui.platform.InterceptPlatformTextInput(NoFullscreenKeyboard) { androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Ds.Body, fontSize = 13.sp, color = Ds.Text),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Ds.Accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit(value) }),
                modifier = Modifier.fillMaxWidth(),
            ) }
        }
    }
}
