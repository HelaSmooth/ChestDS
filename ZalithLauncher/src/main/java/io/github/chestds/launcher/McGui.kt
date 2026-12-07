package io.github.chestds.launcher

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/** The game's bitmap font (ascii, accented and non-Latin pages), read from the game jar. */
class McFont private constructor(private val glyphs: Map<Int, Glyph>) {
    class Glyph(val image: ImageBitmap, val x: Int, val y: Int, val w: Int, val h: Int, val ascent: Int, val scale: Float, val advance: Float)

    /** Width in font pixels. */
    fun width(text: String): Float {
        var w = 0f
        text.codePoints().forEach { w += advance(it) }
        return w
    }

    private fun advance(cp: Int) = when (cp) {
        ' '.code -> 4f
        else -> glyphs[cp]?.advance ?: 6f
    }

    /** Draws at (x, y) = top-left, [px] screen pixels per font pixel. */
    fun draw(scope: DrawScope, text: String, x: Float, y: Float, px: Float, color: Color, shadow: Boolean) {
        if (shadow) draw(scope, text, x + px, y + px, px, shadowOf(color), false)
        var cx = x
        val filter = ColorFilter.tint(color, BlendMode.Modulate)
        text.codePoints().forEach { cp ->
            val g = glyphs[cp]
            if (g != null && cp != ' '.code) {
                val top = y + (7 - g.ascent) * px
                scope.drawImage(
                    g.image, IntOffset(g.x, g.y), IntSize(g.w, g.h),
                    IntOffset(cx.roundToInt(), top.roundToInt()),
                    IntSize((g.w * g.scale * px).roundToInt(), (g.h * g.scale * px).roundToInt()),
                    colorFilter = filter, filterQuality = FilterQuality.None,
                )
            }
            cx += advance(cp) * px
        }
    }

    companion object {
        /** The game's shadow colour: each channel at a quarter. */
        fun shadowOf(c: Color): Color = Color(c.red * 0.25f, c.green * 0.25f, c.blue * 0.25f, c.alpha)

        fun load(jar: ZipFile): McFont {
            val glyphs = HashMap<Int, Glyph>()
            val json = jar.getInputStream(jar.getEntry("assets/minecraft/font/include/default.json")).use { JSONObject(it.reader().readText()) }
            val providers = json.getJSONArray("providers")
            for (i in 0 until providers.length()) {
                val p = providers.getJSONObject(i)
                if (p.optString("type") != "bitmap") continue
                val file = p.getString("file").substringAfter(':')
                val bmp = jar.getInputStream(jar.getEntry("assets/minecraft/textures/$file")).use { BitmapFactory.decodeStream(it) } ?: continue
                val image = bmp.asImageBitmap()
                val rows = p.getJSONArray("chars")
                val height = p.optInt("height", 8)
                val ascent = p.getInt("ascent")
                val cols = rows.getString(0).codePointCount(0, rows.getString(0).length)
                val cw = bmp.width / cols
                val ch = bmp.height / rows.length()
                val scale = height.toFloat() / ch
                for (r in 0 until rows.length()) {
                    val cps = rows.getString(r).codePoints().toArray()
                    for (c in cps.indices) {
                        val cp = cps[c]
                        if (cp == 0 || cp == ' '.code || glyphs.containsKey(cp)) continue
                        // the glyph's width: its rightmost column with any ink
                        var w = 0
                        for (x in cw - 1 downTo 0) {
                            var ink = false
                            for (y in 0 until ch) if ((bmp.getPixel(c * cw + x, r * ch + y) ushr 24) != 0) { ink = true; break }
                            if (ink) { w = x + 1; break }
                        }
                        glyphs[cp] = Glyph(image, c * cw, r * ch, cw, ch, ascent, scale, (w * scale + 0.5f).toInt() + 1f)
                    }
                }
            }
            return McFont(glyphs)
        }
    }
}

/** Text in the game's font. [px] = size of one font pixel (2.dp is the mockups' 16px). */
@Composable
fun McText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    shadow: Boolean = true,
    px: Dp = 2.dp,
) {
    val font by GameAssets.font.collectAsState()
    val f = font
    if (f == null) {
        T(text, size = androidx.compose.ui.unit.TextUnit(px.value * 8, androidx.compose.ui.unit.TextUnitType.Sp), color = color, modifier = modifier)
        return
    }
    val w = (f.width(text) + if (shadow) 1 else 0) * px.value
    Canvas(modifier.size(w.dp, px * 9)) {
        f.draw(this, text, 0f, 0f, px.toPx(), color, shadow)
    }
}

/** Width of [text] in dp at [px] per font pixel (0 before the font has loaded). */
@Composable
fun mcWidth(text: String, px: Dp = 2.dp): Dp {
    val font by GameAssets.font.collectAsState()
    return ((font?.width(text) ?: (text.length * 6f)) * px.value).dp
}

// ---- the game's boxes, as the mockups draw them with CSS borders and inset shadows ----

object Mc {
    val ButtonBg = Color(0xFF6F6F6F); val ButtonHi = Color(0xFFA8A8A8); val ButtonLo = Color(0xFF4A4A4A)
    val OnBg = Color(0xFF8E8E8E); val OnHi = Color(0xFFC4C4C4); val OnLo = Color(0xFF5A5A5A)
    val Panel = Color(0xFFC6C6C6); val PanelText = Color(0xFF404040); val Faint = Color(0xFF555555)
    val SlotBg = Color(0xFF8B8B8B); val SlotDark = Color(0xFF373737)
    val Yellow = Color(0xFFFFFFA0)
}

/** A box with a 2dp [border], an inset highlight on the top/left and an inset shade on the right/bottom. */
fun Modifier.mcBox(bg: Color, border: Color, hi: Color, lo: Color, loRight: Dp = 2.dp, loBottom: Dp = 3.dp): Modifier = drawBehind {
    val b = 2.dp.toPx(); val w = size.width; val h = size.height
    drawRect(border)
    drawRect(bg, Offset(b, b), Size(w - 2 * b, h - 2 * b))
    val lr = loRight.toPx(); val lb = loBottom.toPx(); val hi2 = 2.dp.toPx()
    drawRect(lo, Offset(w - b - lr, b), Size(lr, h - 2 * b))
    drawRect(lo, Offset(b, h - b - lb), Size(w - 2 * b, lb))
    drawRect(hi, Offset(b, b), Size(w - 2 * b, hi2))
    drawRect(hi, Offset(b, b), Size(hi2, h - 2 * b))
}

fun Modifier.mcButton(on: Boolean = false, loBottom: Dp = 3.dp) =
    if (on) mcBox(Mc.OnBg, Color.White, Mc.OnHi, Mc.OnLo, loBottom = loBottom)
    else mcBox(Mc.ButtonBg, Color.Black, Mc.ButtonHi, Mc.ButtonLo, loBottom = loBottom)

/** A grey panel with a black border: #C6C6C6, white highlight, #555 shade. */
fun Modifier.mcPanel() = mcBox(Mc.Panel, Color.Black, Color.White, Mc.Faint, loBottom = 2.dp)

/** A sunken item slot: dark top/left edge, white bottom/right. */
fun Modifier.mcSlot() = drawBehind {
    val b = 2.dp.toPx(); val w = size.width; val h = size.height
    drawRect(Mc.SlotBg)
    drawRect(Color.White, Offset(0f, h - b), Size(w, b))
    drawRect(Color.White, Offset(w - b, 0f), Size(b, h))
    drawRect(Mc.SlotDark, Offset(0f, 0f), Size(w, b))
    drawRect(Mc.SlotDark, Offset(0f, 0f), Size(b, h))
}

/** Tap without the ripple (the game's buttons don't have one). */
fun Modifier.tap(onClick: () -> Unit): Modifier = this.then(Modifier.clickable(
    interactionSource = MutableInteractionSource(), indication = null, onClick = onClick,
))

/** A pixel-art picture drawn without smoothing. */
@Composable
fun Pixel(image: ImageBitmap?, size: Dp, modifier: Modifier = Modifier, alpha: Float = 1f) {
    if (image == null) { Box(modifier.size(size)); return }
    Image(
        image, null, modifier.size(size), contentScale = ContentScale.FillBounds,
        filterQuality = FilterQuality.None, alpha = alpha,
    )
}

/** An item's picture, as the game draws it. */
@Composable
fun ItemIcon(id: String?, size: Dp, modifier: Modifier = Modifier, alpha: Float = 1f) {
    val icons by GameLink.icons.collectAsState()
    val img = if (id == null) null else icons[id] ?: GameLink.iconFor(id)
    Pixel(img, size, modifier, alpha)
}

/** A vanilla button with a label. */
@Composable
fun McButton(label: String, modifier: Modifier = Modifier, on: Boolean = false, loBottom: Dp = 3.dp, onClick: () -> Unit) {
    Box(modifier.mcButton(on, loBottom).tap(onClick), contentAlignment = Alignment.Center) {
        McText(label)
    }
}
