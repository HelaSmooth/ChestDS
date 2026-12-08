package io.github.chestds.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** What the companion screens share: the open tab, the item open in Recipes, typing. */
object CompanionUi {
    val tab = MutableStateFlow(CompanionTab.MAP)
    /** The item whose recipes are open, or null for the item list. */
    val recipeItem = MutableStateFlow<String?>(null)
    /** Whether that item opened on its Uses (it has uses but no recipes). */
    val recipeUses = MutableStateFlow(false)

    /**
     * Opens [id]'s recipes: on Recipes, or on Uses when it has only uses; not at all when it has
     * neither. [then] runs once it's open.
     */
    fun openRecipes(id: String, then: () -> Unit = {}) {
        GameLink.recipes(id, false) { made ->
            if (made.isNotEmpty()) { recipeUses.value = false; recipeItem.value = id; then(); return@recipes }
            GameLink.recipes(id, true) { used ->
                if (used.isNotEmpty()) { recipeUses.value = true; recipeItem.value = id; then() }
            }
        }
    }
    /** The game text box whose keyboard was closed with Done (it stays closed until another box is picked). */
    val doneWithText = MutableStateFlow(0)
    /** The text box ChestDS's own keyboard is typing into, or null when it's closed. */
    val keys = MutableStateFlow<KeyTarget?>(null)

    fun open(tab: CompanionTab) {
        this.tab.value = tab
        GameLink.tab = tab
        keys.value = null
    }
}

/** A text box the keyboard types into: its text, and what Done (or Send) does. */
class KeyTarget(val get: () -> String, val set: (String) -> Unit, val done: () -> Unit, val doneLabel: String, val max: Int)

private val Dark = Color(0xFF1B1B1B)

/** The bottom screen while a world is open: Map, Inventory, Recipes, Chat in the game's own look. */
@Composable
fun CompanionRoot() {
    val tab by CompanionUi.tab.collectAsState()
    Box(Modifier.fillMaxSize().background(Dark)) {
        val gap = if (tab == CompanionTab.INVENTORY) 8.dp else 10.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            CompanionTabs(tab)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    CompanionTab.MAP -> MapTab()
                    CompanionTab.INVENTORY -> InventoryTab()
                    CompanionTab.RECIPES -> RecipesTab()
                    CompanionTab.CHAT -> ChatTab()
                }
            }
        }
        val keys by CompanionUi.keys.collectAsState()
        keys?.let { McKeyboard(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun CompanionTabs(current: CompanionTab) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CompanionTab.entries.forEach { t ->
            val on = t == current
            Row(
                Modifier.weight(1f).height(36.dp).mcButton(on).tap { CompanionUi.open(t) },
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ItemIcon(t.icon, 20.dp)
                McText(t.label, color = if (on) Mc.Yellow else Color.White)
            }
        }
    }
}

/** A line of text in a grey panel (dark grey, no shadow), 20dp tall like the mockup's line height. */
@Composable
private fun PanelLine(text: String, modifier: Modifier = Modifier, color: Color = Mc.PanelText) {
    Box(modifier.height(20.dp), contentAlignment = Alignment.CenterStart) { McText(text, color = color, shadow = false) }
}

// ======================= Map =======================

/** A saved spot. [color] is one of the game's 16 dye colours (its banner marks it on the map). */
data class Waypoint(val id: Long, val name: String, val x: Int, val y: Int, val z: Int, val color: String = "red")

val WAYPOINT_COLORS = listOf(
    "white", "light_gray", "gray", "black", "brown", "red", "orange", "yellow",
    "lime", "green", "cyan", "light_blue", "blue", "purple", "magenta", "pink",
)

/** Waypoints per world and dimension, in /sdcard/ChestDS/waypoints.json. */
object Waypoints {
    private val file get() = File(CHESTDS_DIR, "waypoints.json")
    val list = mutableStateListOf<Waypoint>()
    private var key = ""

    fun use(world: String, dimension: String) {
        val k = "$world|$dimension"
        if (k == key) return
        key = k
        list.clear()
        val all = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        val arr = all.optJSONArray(k) ?: return
        for (i in 0 until arr.length()) arr.getJSONObject(i).let {
            list += Waypoint(it.optLong("id", System.nanoTime() + i), it.getString("name"), it.getInt("x"), it.getInt("y"), it.getInt("z"), it.optString("color", "red"))
        }
    }

    fun add(x: Int, y: Int, z: Int): Waypoint {
        var n = list.size + 1
        while (list.any { it.name == "Waypoint $n" }) n++
        val w = Waypoint(System.currentTimeMillis(), "Waypoint $n", x, y, z, WAYPOINT_COLORS[(5 + list.size * 3) % WAYPOINT_COLORS.size])
        list += w
        save()
        return w
    }

    private var deathSeen: String? = null

    /**
     * The game's last death spot: a new one (not the one already recorded for this world) becomes a
     * "Death" waypoint in the dimension the player died in. Removing it doesn't bring it back.
     */
    fun death(world: String, dimension: String, x: Int, y: Int, z: Int) {
        val spot = "$dimension $x $y $z"
        if (deathSeen == "$world|$spot") return
        deathSeen = "$world|$spot"
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching {
                val all = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
                val deaths = all.optJSONObject("deaths") ?: JSONObject()
                if (deaths.optString(world) == spot) return@post
                deaths.put(world, spot)
                all.put("deaths", deaths)
                val k = "$world|$dimension"
                val arr = all.optJSONArray(k) ?: JSONArray()
                var n = 1
                val names = (0 until arr.length()).map { arr.getJSONObject(it).optString("name") }
                while ("Death $n" in names) n++
                val w = Waypoint(System.currentTimeMillis(), "Death $n", x, y, z, "black")
                arr.put(JSONObject().put("id", w.id).put("name", w.name).put("x", x).put("y", y).put("z", z).put("color", w.color))
                all.put(k, arr)
                file.parentFile?.mkdirs()
                file.writeText(all.toString(1))
                if (k == key) list += w
            }
        }
    }

    fun update(w: Waypoint) {
        val i = list.indexOfFirst { it.id == w.id }
        if (i >= 0) { list[i] = w; save() }
    }

    fun remove(w: Waypoint) { list.removeAll { it.id == w.id }; save() }

    private fun save() {
        runCatching {
            val all = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
            all.put(key, JSONArray(list.map {
                JSONObject().put("id", it.id).put("name", it.name).put("x", it.x).put("y", it.y).put("z", it.z).put("color", it.color)
            }))
            file.parentFile?.mkdirs()
            file.writeText(all.toString(1))
        }
    }
}

/** A waypoint's map marker: the game's banner marker in its colour. */
private fun bannerFor(color: String) = GameAssets.texture("map/decorations/${color}_banner")

private val ZOOMS = listOf(220, 110, 55)

@Composable
private fun MapTab() {
    val st by GameLink.state.collectAsState()
    val s = st ?: return
    LaunchedEffect(s.world, s.dimension) { Waypoints.use(s.world, s.dimension) }
    var zoom by remember { mutableIntStateOf(ZOOMS.indexOf(GameLink.mapRadius).coerceAtLeast(0)) }
    var centre by remember { mutableStateOf(GameLink.mapCentre) }
    var editing by remember { mutableStateOf<Long?>(null) }
    var listOpen by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MapView(s, ZOOMS[zoom], centre, onMove = { centre = it; GameLink.mapCentre = it })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.fillMaxWidth().mcPanel().padding(10.dp)) {
                    PanelLine("Position")
                    PanelLine("X ${s.x}")
                    PanelLine("Y ${s.y}")
                    PanelLine("Z ${s.z}")
                    BoxWithConstraints(Modifier.padding(top = 4.dp).fillMaxWidth()) {
                        McWrapped(s.biomeName, maxWidth, Mc.PanelText, shadow = false, line = 20.dp)
                    }
                }
                McButton("Waypoints (${Waypoints.list.size})", Modifier.fillMaxWidth().height(36.dp)) { listOpen = true }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    McButton("−", Modifier.weight(1f).height(36.dp)) { if (zoom > 0) { zoom--; GameLink.mapRadius = ZOOMS[zoom] } }
                    McButton("+", Modifier.weight(1f).height(36.dp)) { if (zoom < ZOOMS.lastIndex) { zoom++; GameLink.mapRadius = ZOOMS[zoom] } }
                }
                McButton("Centre", Modifier.fillMaxWidth().height(36.dp)) { centre = null; GameLink.mapCentre = null }
            }
        }
        if (listOpen) WaypointList(s, onOpen = { editing = it }, onAdd = { editing = Waypoints.add(s.x, s.y, s.z).id }, onClose = { listOpen = false })
        Waypoints.list.firstOrNull { it.id == editing }?.let { w ->
            WaypointEditor(w, onClose = { editing = null }, onShow = {
                centre = w.x to w.z; GameLink.mapCentre = centre; editing = null; listOpen = false
            })
        }
    }
}

/** Every waypoint of this world and dimension, in a scrolling game-style panel over the map. */
@Composable
private fun WaypointList(s: GameState, onOpen: (Long) -> Unit, onAdd: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().mcPanel().tap { }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        McText("Waypoints", color = Mc.PanelText, shadow = false)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (Waypoints.list.isEmpty()) PanelLine("No waypoints yet", color = Mc.Faint)
            Waypoints.list.forEach { w ->
                val far = kotlin.math.sqrt(((w.x - s.x).toDouble() * (w.x - s.x) + (w.z - s.z).toDouble() * (w.z - s.z))).roundToInt()
                Row(
                    Modifier.fillMaxWidth().height(40.dp).mcButton().tap { onOpen(w.id) }.padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Pixel(bannerFor(w.color), 24.dp)
                    McText(w.name)
                    Spacer(Modifier.weight(1f))
                    McText("${w.x}, ${w.y}, ${w.z}", color = Color(0xFFD0D0D0))
                    McText("${far}m", color = Mc.Yellow)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            McButton("+ Add", Modifier.weight(1f).height(36.dp)) { onAdd() }
            McButton("Done", Modifier.weight(1f).height(36.dp)) { onClose() }
        }
    }
}

@Composable
private fun MapView(s: GameState, radius: Int, centre: Pair<Int, Int>?, onMove: (Pair<Int, Int>) -> Unit) {
    val version by GameLink.mapVersion.collectAsState()
    val player = remember { GameAssets.texture("map/decorations/player") }
    val font by GameAssets.font.collectAsState()
    var drag by remember { mutableStateOf(Offset.Zero) }
    // the player's exact position, 20 times a second, eased between updates so the map glides
    val pp by GameLink.pos.collectAsState()
    val px by animateFloatAsState((pp?.x ?: (s.x + 0.5)).toFloat(), tween(70, easing = LinearEasing), label = "x")
    val pz by animateFloatAsState((pp?.z ?: (s.z + 0.5)).toFloat(), tween(70, easing = LinearEasing), label = "z")
    val yaw = pp?.yaw ?: s.yaw
    val cx = centre?.first?.plus(0.5f) ?: px
    val cz = centre?.second?.plus(0.5f) ?: pz
    val now = rememberUpdatedState(Triple(cx, cz, radius))
    val onMoveNow = rememberUpdatedState(onMove)
    Canvas(
        // keyed on nothing: the player walking (a new centre) mustn't cut a drag short
        Modifier.size(440.dp).clipToBounds().pointerInput(Unit) {
            fun finish() {
                val (x, z, r) = now.value
                val perBlock = size.width / (r * 2f)
                if (drag != Offset.Zero) onMoveNow.value((x - drag.x / perBlock).roundToInt() to (z - drag.y / perBlock).roundToInt())
                drag = Offset.Zero
            }
            detectDragGestures(
                onDragEnd = { finish() },
                onDragCancel = { finish() },
                onDrag = { change, amount -> change.consume(); drag += amount },
            )
        },
    ) {
        val perBlock = size.width / (radius * 2f)
        // world (x, z) to the canvas
        fun at(x: Float, z: Float) = Offset((x - (cx - radius)) * perBlock + drag.x, (z - (cz - radius)) * perBlock + drag.y)
        @Suppress("UNUSED_EXPRESSION") version
        val r = radius / 16 + 2
        val ccx = Math.floorDiv(cx.toInt(), 16); val ccz = Math.floorDiv(cz.toInt(), 16)
        for (dz in -r..r) for (dx in -r..r) {
            val x = ccx + dx; val z = ccz + dz
            val c = GameLink.chunks[GameLink.chunkKey(x, z)] ?: continue
            val o = at(x * 16f, z * 16f)
            val o2 = at(x * 16f + 16f, z * 16f + 16f)
            drawImage(c.image, IntOffset.Zero, IntSize(16, 16), IntOffset(o.x.roundToInt(), o.y.roundToInt()),
                IntSize(o2.x.roundToInt() - o.x.roundToInt(), o2.y.roundToInt() - o.y.roundToInt()), filterQuality = FilterQuality.None)
        }
        val mk = 24.dp.toPx()
        Waypoints.list.forEach { w ->
            var p = at(w.x + 0.5f, w.z + 0.5f)
            // off the map: pinned to its edge, in the waypoint's direction
            val half = mk / 2
            val c = Offset(size.width / 2, size.height / 2)
            val v = p - c
            val roomX = size.width / 2 - half; val roomY = size.height / 2 - half
            val k = minOf(if (v.x != 0f) roomX / kotlin.math.abs(v.x) else Float.MAX_VALUE, if (v.y != 0f) roomY / kotlin.math.abs(v.y) else Float.MAX_VALUE)
            if (k < 1f) p = c + v * k
            bannerFor(w.color)?.let { drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()), IntSize(mk.roundToInt(), mk.roundToInt()), filterQuality = FilterQuality.None) }
            font?.let { f ->
                val u = 1.dp.toPx() * 1.5f
                val tw = f.width(w.name) * u
                // the name above the marker, or below it at the top edge; kept on the map
                val lx = (p.x - tw / 2).coerceIn(u, size.width - tw - u)
                val ly = if (p.y - half - 10 * u < 0f) p.y + half else p.y - half - 10 * u
                drawRect(Color.Black.copy(alpha = 0.5f), Offset(lx - u, ly), Size(tw + 2 * u, 10 * u))
                f.draw(this, w.name, lx, ly + u, u, Color.White, shadow = false)
            }
        }
        val p = at(px, pz)
        player?.let { img ->
            rotate(yaw + 180f, p) {
                drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset((p.x - mk / 2).roundToInt(), (p.y - mk / 2).roundToInt()), IntSize(mk.roundToInt(), mk.roundToInt()), filterQuality = FilterQuality.None)
            }
        }
    }
}

/**
 * The player's figure in the inventory's black box (texture pixels 26,8 to 75,78), drawn from their
 * skin facing forward: head, body, arms and legs with the skin's outer layer on top.
 */
@Composable
private fun PlayerFigure(name: String, armor: Map<String, List<ArmorLayer>>) {
    val skins by GameLink.skins.collectAsState()
    val armorTex by GameLink.armorTextures.collectAsState()
    val skin = skins[name] ?: return
    val img = remember(skin) { skin.image.asImageBitmap() }
    val legacy = skin.image.height < 64 // old 64x32 skins: no outer layer but the hat, left limbs mirror the right
    val u = skin.image.width / 64 // HD skins
    Canvas(Modifier.offset(65.dp, 20.dp).size(122.5.dp, 175.dp)) {
        val px = 5.dp.toPx() // one skin pixel
        val arm = if (skin.slim) 3 else 4
        val w = (arm * 2 + 8) * px
        val left = (size.width - w) / 2
        val top = (size.height - 32 * px) / 2
        fun part(sx: Int, sy: Int, sw: Int, sh: Int, x: Int, y: Int, mirror: Boolean = false) {
            val dx = left + x * px; val dy = top + y * px
            val dst = IntSize((sw * px).roundToInt(), (sh * px).roundToInt())
            val at = IntOffset(dx.roundToInt(), dy.roundToInt())
            if (mirror) scale(-1f, 1f, Offset(dx + sw * px / 2, dy)) {
                drawImage(img, IntOffset(sx * u, sy * u), IntSize(sw * u, sh * u), at, dst, filterQuality = FilterQuality.None)
            } else drawImage(img, IntOffset(sx * u, sy * u), IntSize(sw * u, sh * u), at, dst, filterQuality = FilterQuality.None)
        }
        // facing us: the player's right side is on our left
        part(8, 8, 8, 8, arm, 0)                               // head
        part(20, 20, 8, 12, arm, 8)                            // body
        part(44, 20, arm, 12, 0, 8)                            // right arm
        part(4, 20, 4, 12, arm, 20)                            // right leg
        if (legacy) {
            part(44, 20, arm, 12, arm + 8, 8, mirror = true)   // left arm
            part(4, 20, 4, 12, arm + 4, 20, mirror = true)     // left leg
        } else {
            part(36, 52, arm, 12, arm + 8, 8)                  // left arm
            part(20, 52, 4, 12, arm + 4, 20)                   // left leg
            part(20, 36, 8, 12, arm, 8)                        // jacket
            part(44, 36, arm, 12, 0, 8)                        // right sleeve
            part(52, 52, arm, 12, arm + 8, 8)                  // left sleeve
            part(4, 36, 4, 12, arm, 20)                        // right trouser leg
            part(4, 52, 4, 12, arm + 4, 20)                    // left trouser leg
        }
        part(40, 8, 8, 8, arm, 0)                              // hat
        // worn armour on top, in the game's armour texture layout (64x32, left limbs mirrored)
        fun armor(slot: String, draw: (ImageBitmap, ColorFilter?) -> Unit) {
            armor[slot]?.forEach { l ->
                val t = armorTex[l.tex] ?: return@forEach
                draw(t, if (l.color == -1) null else ColorFilter.tint(Color(l.color), BlendMode.Modulate))
            }
        }
        fun piece(t: ImageBitmap, f: ColorFilter?, sx: Int, sy: Int, sw: Int, sh: Int, x: Int, y: Int, dw: Int = sw, mirror: Boolean = false) {
            val au = t.width / 64
            val dx = left + x * px; val dy = top + y * px
            val at = IntOffset(dx.roundToInt(), dy.roundToInt())
            val dst = IntSize((dw * px).roundToInt(), (sh * px).roundToInt())
            val src = IntOffset(sx * au, sy * au); val size = IntSize(sw * au, sh * au)
            if (mirror) scale(-1f, 1f, Offset(dx + dw * px / 2, dy)) {
                drawImage(t, src, size, at, dst, colorFilter = f, filterQuality = FilterQuality.None)
            } else drawImage(t, src, size, at, dst, colorFilter = f, filterQuality = FilterQuality.None)
        }
        armor("feet") { t, f ->
            piece(t, f, 4, 20, 4, 12, arm, 20); piece(t, f, 4, 20, 4, 12, arm + 4, 20, mirror = true)
        }
        armor("legs") { t, f ->
            piece(t, f, 20, 20, 8, 12, arm, 8)
            piece(t, f, 4, 20, 4, 12, arm, 20); piece(t, f, 4, 20, 4, 12, arm + 4, 20, mirror = true)
        }
        armor("chest") { t, f ->
            piece(t, f, 20, 20, 8, 12, arm, 8)
            piece(t, f, 44, 20, 4, 12, 0, 8, dw = arm); piece(t, f, 44, 20, 4, 12, arm + 8, 8, dw = arm, mirror = true)
        }
        armor("head") { t, f ->
            piece(t, f, 8, 8, 8, 8, arm, 0); piece(t, f, 40, 8, 8, 8, arm, 0)
        }
    }
}

/** Name, colour and removal for one waypoint, in a game-style panel over the map. */
@Composable
private fun WaypointEditor(w: Waypoint, onClose: () -> Unit, onShow: () -> Unit) {
    var name by remember(w.id) { mutableStateOf(w.name) }
    fun save() { if (name.isNotBlank() && name != w.name) Waypoints.update(w.copy(name = name.trim())) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).tap { save(); CompanionUi.keys.value = null; onClose() }, contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(372.dp).mcPanel().tap { }.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            McText("Waypoint", color = Mc.PanelText, shadow = false)
            McInput(name, { name = it }, "Name",
                Modifier.fillMaxWidth().height(34.dp).background(Color.Black).border(2.dp, Color(0xFFA0A0A0)), Color(0xFFE0E0E0),
                onDone = { save() }, max = 32)
            McText("X ${w.x}  Y ${w.y}  Z ${w.z}", color = Mc.PanelText, shadow = false)
            Column {
                WAYPOINT_COLORS.chunked(8).forEach { row ->
                    Row {
                        row.forEach { c ->
                            Box(
                                Modifier.size(42.dp).mcSlot().tap { save(); Waypoints.update(w.copy(name = name.trim().ifEmpty { w.name }, color = c)) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Pixel(bannerFor(c), 32.dp)
                                if (c == w.color) Box(Modifier.size(42.dp).border(2.dp, Color.White))
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                McButton("Show", Modifier.weight(1f).height(36.dp)) { save(); CompanionUi.keys.value = null; onShow() }
                McButton("Remove", Modifier.weight(1f).height(36.dp)) { Waypoints.remove(w); CompanionUi.keys.value = null; onClose() }
                McButton("Done", Modifier.weight(1f).height(36.dp)) { save(); CompanionUi.keys.value = null; onClose() }
            }
        }
    }
}

// ======================= Inventory =======================

/** Inventory index to its spot on the game's inventory picture (in the picture's own pixels). */
private fun slotSpot(i: Int): Pair<Int, Int> = when {
    i < 9 -> 8 + i * 18 to 142
    i < 36 -> 8 + ((i - 9) % 9) * 18 to 84 + ((i - 9) / 9) * 18
    i < 40 -> 8 to 8 + (39 - i) * 18 // 39 head at the top ... 36 feet at the bottom
    i == 40 -> 77 to 62
    i <= 44 -> 98 + ((i - 41) % 2) * 18 to 18 + ((i - 41) / 2) * 18 // the 2x2 crafting grid
    else -> 154 to 28 // its result
}

/** The crafting result's index (41-44 are the grid). */
private const val RESULT_SLOT = 45

private val EMPTY_SLOT_PICTURE = mapOf(39 to "helmet", 38 to "chestplate", 37 to "leggings", 36 to "boots", 40 to "shield")

@Composable
private fun InventoryTab() {
    val st by GameLink.state.collectAsState()
    val s = st ?: return
    var sel by remember { mutableIntStateOf(s.selected) }
    val bg = remember { GameAssets.texture("gui/container/inventory") }
    val scale = 2.5f
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            // drag an item onto another slot to move it there (or swap, or stack); tap to select.
            // Hold still on a stack first (as in Pocket Edition) to pick up part of it: one item, then a
            // green bar fills to the whole stack; drag that onto a slot, or rest on several to share it out.
            var dragFrom by remember { mutableIntStateOf(-1) }
            var splitCount by remember { mutableIntStateOf(0) }
            val visited = remember { androidx.compose.runtime.mutableStateListOf<Int>() }
            var dragAt by remember { mutableStateOf(Offset.Zero) }
            val slotsNow = rememberUpdatedState(s.slots)
            Box(
                Modifier.size(440.dp, 415.dp).pointerInput(Unit) {
                    val unit = 2.5f * density
                    fun slotAt(o: Offset): Int = (0..RESULT_SLOT).firstOrNull { i ->
                        val (gx, gy) = slotSpot(i)
                        val x0 = (gx - 1) * unit; val y0 = (gy - 1) * unit
                        o.x >= x0 && o.x < x0 + 18 * unit && o.y >= y0 && o.y < y0 + 18 * unit
                    } ?: -1
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        val from = slotAt(start)
                        val item = if (from >= 0) slotsNow.value[from] else null
                        if (item == null) {
                            // dragging across the figure turns it
                            if (from < 0 && start.x >= 26 * unit && start.x < 75 * unit && start.y >= 8 * unit && start.y < 78 * unit) {
                                drag(down.id) { ch: androidx.compose.ui.input.pointer.PointerInputChange ->
                                    val dx = ch.position.x - ch.previousPosition.x
                                    GameLink.figureTurn = (GameLink.figureTurn - dx / (60 * unit)).coerceIn(-1f, 1f)
                                    ch.consume()
                                }
                            }
                            return@awaitEachGesture
                        }
                        val slop = viewConfiguration.touchSlop
                        val t0 = down.uptimeMillis
                        var mode = 0 // 0 not yet, 1 whole stack, 2 part of it
                        var moved = false
                        var pos = start
                        var growFrom = 0L
                        var over = from; var overSince = t0
                        while (true) {
                            val ev = withTimeoutOrNull(16L) { awaitPointerEvent() }
                            val ch = ev?.changes?.firstOrNull { it.id == down.id }
                            val now = ch?.uptimeMillis ?: android.os.SystemClock.uptimeMillis()
                            if (ch != null) {
                                pos = ch.position
                                if (!moved && (pos - start).getDistance() > slop) moved = true
                                if (mode == 0 && moved) { mode = 1; dragFrom = from }
                                if (mode != 0) ch.consume()
                                if (!ch.pressed) break
                            }
                            if (mode == 0 && from != RESULT_SLOT && item.count > 1 && now - t0 >= 300) {
                                mode = 2; dragFrom = from; splitCount = 1; growFrom = now + 300
                            }
                            if (mode == 2 && !moved && now > growFrom) {
                                splitCount = (1 + ((item.count - 1) * ((now - growFrom) / 1200f)).toInt()).coerceAtMost(item.count)
                            }
                            if (mode == 2 && moved) {
                                val o = slotAt(pos)
                                if (o != over) { over = o; overSince = now }
                                else if (o >= 0 && o != from && o != RESULT_SLOT && o !in visited && now - overSince >= 120) visited.add(o)
                            }
                            dragAt = pos
                        }
                        val to = slotAt(pos)
                        if (mode == 1 && to >= 0 && to != from && to != RESULT_SLOT) { GameLink.move(from, to); sel = to }
                        if (mode == 2) {
                            if (to >= 0 && to != from && to != RESULT_SLOT && to !in visited) visited.add(to)
                            if (visited.isNotEmpty()) { GameLink.spread(from, visited.toList(), splitCount); sel = visited.last() }
                        }
                        dragFrom = -1; splitCount = 0; visited.clear()
                    }
                },
            ) {
                bg?.let { img ->
                    Canvas(Modifier.fillMaxSize()) {
                        drawImage(img, IntOffset.Zero, IntSize(176, 166), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                    }
                }
                val fig by GameLink.figure.collectAsState()
                fig?.let { img ->
                    // the game's own figure, filling the inventory's black box (texture pixels 26,8 to 75,78)
                    Canvas(Modifier.offset(65.dp, 20.dp).size(122.5.dp, 175.dp)) {
                        drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                    }
                } ?: PlayerFigure(s.player, s.armor)
                for (i in 0..RESULT_SLOT) {
                    val (gx, gy) = slotSpot(i)
                    val whole = s.slots[i]
                    val item = whole.takeIf { i != dragFrom || (whole != null && splitCount in 1 until whole.count) }
                    val shown = if (i == dragFrom && splitCount > 0) (whole?.count ?: 0) - splitCount else item?.count ?: 0
                    Box(
                        Modifier.offset((gx * scale).dp, (gy * scale).dp).size(40.dp).tap {
                            // tapping the result crafts all you can into the inventory, as shift-click does
                            if (i == RESULT_SLOT) { if (item != null) GameLink.craft() }
                            else if (item != null) { sel = i; if (i < 9) GameLink.selectHotbar(i) }
                        },
                    ) {
                        if (item != null) ItemIcon(item.id, 40.dp)
                        else EMPTY_SLOT_PICTURE[i]?.let { Pixel(GameAssets.texture("gui/sprites/container/slot/$it"), 40.dp, alpha = 0.55f) }
                        if (item != null && i == sel) Box(Modifier.size(40.dp).background(Color.White.copy(alpha = 0.45f)))
                        if (item != null && shown > 1) {
                            val text = shown.toString()
                            McText(text, Modifier.offset(42.dp - mcWidth(text) - 2.dp, 26.dp))
                        }
                        if (i == dragFrom && splitCount > 0 && whole != null) {
                            // how much is picked up, as Pocket Edition's green bar
                            Box(Modifier.offset(5.dp, 32.5.dp).size(32.5.dp, 5.dp).background(Color.Black))
                            Box(Modifier.offset(5.dp, 32.5.dp).size(32.5.dp * (splitCount.toFloat() / whole.count), 2.5.dp).background(Color(0xFF55FF55)))
                        }
                        if (i in visited) Box(Modifier.size(40.dp).background(Color.White.copy(alpha = 0.45f)))
                    }
                }
                // the item being dragged follows the finger, as the game's cursor carries it
                s.slots[dragFrom]?.let { item ->
                    val d = androidx.compose.ui.platform.LocalDensity.current
                    val n = if (splitCount > 0) splitCount else item.count
                    Box(Modifier.offset(with(d) { dragAt.x.toDp() } - 20.dp, with(d) { dragAt.y.toDp() } - 20.dp).size(40.dp)) {
                        ItemIcon(item.id, 40.dp)
                        if (n > 1) McText(n.toString(), Modifier.offset(42.dp - mcWidth(n.toString()) - 2.dp, 26.dp))
                    }
                }
            }
        }
        val chosen = s.slots[sel]
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = 4.dp)) { McText(chosen?.name.orEmpty()) }
            McButton("Recipe", Modifier.height(36.dp).width(mcWidth("Recipe") + 32.dp)) {
                chosen?.let { c -> CompanionUi.openRecipes(c.id) { CompanionUi.open(CompanionTab.RECIPES) } }
            }
            McButton("Sort", Modifier.height(36.dp).width(mcWidth("Sort") + 32.dp)) { GameLink.sort() }
            McButton("Drop", Modifier.height(36.dp).width(mcWidth("Drop") + 32.dp)) { if (chosen != null) GameLink.drop(sel) }
        }
    }
}

// ======================= Recipes =======================

private object RecipeBook {
    val bookmarks = mutableStateListOf<String>()
    private val file get() = File(CHESTDS_DIR, "bookmarks.json")
    private var loaded = false

    fun load() {
        if (loaded) return
        loaded = true
        runCatching { JSONArray(file.readText()).let { a -> for (i in 0 until a.length()) bookmarks += a.getString(i) } }
    }

    fun toggle(id: String) {
        if (!bookmarks.remove(id)) bookmarks += id
        runCatching { file.parentFile?.mkdirs(); file.writeText(JSONArray(bookmarks.toList()).toString()) }
    }
}

@Composable
private fun RecipesTab() {
    val open by CompanionUi.recipeItem.collectAsState()
    LaunchedEffect(Unit) { RecipeBook.load() }
    val item = open
    if (item == null) ItemList() else RecipeGuide(item)
}

@Composable
private fun ItemList() {
    val items by GameLink.items.collectAsState()
    var page by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    val shown = remember(items, search) {
        if (search.isBlank()) items else items.filter { it.name.contains(search.trim(), ignoreCase = true) || it.id.contains(search.trim(), ignoreCase = true) }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val rows = maxOf(1, ((maxHeight - 40.dp) / 48.dp).toInt())
            val perPage = rows * 12
            val pages = maxOf(1, (shown.size + perPage - 1) / perPage)
            val p = page.coerceIn(0, pages - 1)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    McButton("<", Modifier.size(40.dp, 32.dp), loBottom = 2.dp) { page = (p - 1 + pages) % pages }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { McText("${p + 1}/$pages") }
                    McButton(">", Modifier.size(40.dp, 32.dp), loBottom = 2.dp) { page = (p + 1) % pages }
                }
                val slice = shown.drop(p * perPage).take(perPage)
                Column {
                    slice.chunked(12).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { it -> ItemCell(it.id, Modifier.weight(1f).height(48.dp)) }
                            repeat(12 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            McText("Bookmarks", color = Color(0xFFE0E0E0))
            Row(Modifier.height(48.dp)) {
                RecipeBook.bookmarks.forEach { id -> ItemCell(id, Modifier.size(48.dp)) }
            }
            McInput(search, { search = it; page = 0 }, "Search…", Modifier.fillMaxWidth().height(34.dp).background(Color.Black).border(2.dp, Color(0xFFA0A0A0)), Color(0xFFE0E0E0))
        }
    }
}

/** An item in a list: tap opens its recipes, hold to bookmark it. */
@Composable
private fun ItemCell(id: String, modifier: Modifier) {
    Box(
        modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = { RecipeBook.toggle(id) },
            onClick = { CompanionUi.openRecipes(id) },
        ),
        contentAlignment = Alignment.Center,
    ) { ItemIcon(id, 40.dp) }
}

private fun categoryOf(r: RecipeEntry): String = when (r.kind) {
    "shaped", "shapeless" -> "Crafting"
    "smelting" -> when (r.station) {
        "minecraft:blast_furnace" -> "Blasting"
        "minecraft:smoker" -> "Smoking"
        "minecraft:campfire", "minecraft:soul_campfire" -> "Campfire Cooking"
        else -> "Smelting"
    }
    "stonecutting" -> "Stonecutting"
    "smithing" -> "Smithing"
    else -> r.kind.replaceFirstChar { it.uppercase() }
}

private fun stationOf(r: RecipeEntry): String = r.station.ifEmpty {
    when (r.kind) {
        "smelting" -> "minecraft:furnace"
        "stonecutting" -> "minecraft:stonecutter"
        "smithing" -> "minecraft:smithing_table"
        else -> "minecraft:crafting_table"
    }
}

@Composable
private fun RecipeGuide(item: String) {
    val items by GameLink.items.collectAsState()
    val name = remember(items, item) { items.firstOrNull { it.id == item }?.name ?: item.substringAfter(':').replace('_', ' ').replaceFirstChar { it.uppercase() } }
    var uses by remember(item) { mutableStateOf(CompanionUi.recipeUses.value) }
    var found by remember(item, uses) { mutableStateOf<List<RecipeEntry>?>(null) }
    LaunchedEffect(item, uses) { GameLink.recipes(item, uses) { found = it } }
    val list = found.orEmpty()
    val cats = remember(list) { list.groupBy { categoryOf(it) } }
    var cat by remember(item, uses) { mutableIntStateOf(0) }
    var page by remember(item, uses, cat) { mutableIntStateOf(0) }
    val catNames = cats.keys.toList()
    val catName = catNames.getOrNull(cat.coerceAtMost(catNames.lastIndex.coerceAtLeast(0)))
    val inCat = catName?.let { cats[it] }.orEmpty()
    val cur = inCat.getOrNull(((page % maxOf(1, inCat.size)) + inCat.size) % maxOf(1, inCat.size))
    // ingredient choices take turns, once a second, as in JEI
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val focus = if (uses) item else null
    var placeError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(placeError) { if (placeError != null) { delay(3000); placeError = null } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            McButton("< Back", Modifier.height(36.dp).width(mcWidth("< Back") + 28.dp)) { CompanionUi.recipeItem.value = null }
            ItemIcon(item, 32.dp)
            Box(Modifier.weight(1f)) { McText(name) }
            McButton("Recipes", Modifier.height(36.dp).width(mcWidth("Recipes") + 28.dp), on = !uses) { uses = false }
            McButton("Uses", Modifier.height(36.dp).width(mcWidth("Uses") + 28.dp), on = uses) { uses = true }
        }
        Column {
            Row(Modifier.padding(start = 10.dp).offset(y = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                catNames.forEachIndexed { i, c ->
                    val on = c == catName
                    Box(
                        Modifier.size(52.dp, 44.dp).tabBox(on).tap { cat = i; page = 0 },
                        contentAlignment = Alignment.Center,
                    ) { ItemIcon(cats[c]?.firstOrNull()?.let(::stationOf), 32.dp) }
                }
                if (catNames.isEmpty()) Box(Modifier.size(52.dp, 44.dp).tabBox(true))
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().mcPanel().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { McText(catName ?: if (uses) "Uses" else "Crafting", color = Mc.PanelText, shadow = false) }
                    McButton("<", Modifier.size(36.dp, 30.dp), loBottom = 2.dp) { page-- }
                    Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                        McText(if (inCat.isEmpty()) "0/0" else "${((page % inCat.size) + inCat.size) % inCat.size + 1}/${inCat.size}", color = Mc.PanelText, shadow = false)
                    }
                    McButton(">", Modifier.size(36.dp, 30.dp), loBottom = 2.dp) { page++ }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    if (cur == null) {
                        if (found != null) McText(if (uses) "Not used in any recipe here." else "No recipe. Found in the world.", color = Mc.Faint, shadow = false)
                    } else {
                        when (cur.kind) {
                            "smelting" -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                RecipeSlot(cur.inputs.firstOrNull().orEmpty(), tick, focus)
                                Flame()
                                RecipeSlot(cur.fuel, tick, focus)
                            }
                            "shaped", "shapeless" -> Column {
                                val cells = if (cur.kind == "shaped") cur.inputs else (cur.inputs + List(9) { emptyList() }).take(9)
                                cells.chunked(3).forEach { row -> Row { row.forEach { RecipeSlot(it, tick, focus) } } }
                            }
                            else -> Row { cur.inputs.forEach { RecipeSlot(it, tick, focus) } }
                        }
                        Arrow()
                        Box(Modifier.size(72.dp).mcSlot().tap { CompanionUi.openRecipes(cur.out) }, contentAlignment = Alignment.Center) {
                            ItemIcon(cur.out, 40.dp)
                            if (cur.count > 1) McText(cur.count.toString(), Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 6.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    val label = placeError ?: when (cur?.kind) { "shaped" -> "Shaped"; "shapeless" -> "Shapeless"; else -> "" }
                    McText(label, color = Mc.Faint, shadow = false)
                    // the font's "+" sits a font pixel high and half a pixel left of its box: centred by eye
                    Box(
                        Modifier.size(36.dp, 30.dp).mcButton(loBottom = 2.dp).tap {
                            cur?.let { r -> GameLink.place(r.recipe) { err -> placeError = err } }
                        },
                        contentAlignment = Alignment.Center,
                    ) { McText("+", Modifier.offset(1.dp, 2.dp)) }
                }
            }
        }
    }
}

/** The category tab on top of the recipe panel: open at the bottom so it joins the panel. */
private fun Modifier.tabBox(on: Boolean): Modifier = drawBehind {
    val b = 2.dp.toPx(); val w = size.width; val h = size.height
    drawRect(Color.Black)
    drawRect(if (on) Mc.Panel else Color(0xFFA9A9A9), Offset(b, b), Size(w - 2 * b, h - b))
    drawRect(Color.White, Offset(b, b), Size(w - 2 * b, b))
    drawRect(Color.White, Offset(b, b), Size(b, h - b))
}

@Composable
private fun RecipeSlot(choices: List<String>, tick: Int, focus: String? = null) {
    // the item being looked up stays put where it fits, as in JEI; other choices take turns
    val id = if (choices.isEmpty()) null else if (focus != null && focus in choices) focus else choices[tick % choices.size]
    Box(
        Modifier.size(52.dp).mcSlot().tap { id?.let { CompanionUi.openRecipes(it) } },
        contentAlignment = Alignment.Center,
    ) { if (id != null) ItemIcon(id, 40.dp) }
}

/** The mockup's flame: 14x14 pixel art at 2x. */
@Composable
private fun Flame() {
    Canvas(Modifier.size(28.dp)) {
        val u = size.width / 14f
        fun px(x: Int, y: Int, w: Int, h: Int, c: Color) = drawRect(c, Offset(x * u, y * u), Size(w * u, h * u))
        val o = Color(0xFFE07A1F); val y = Color(0xFFFFD75A)
        px(6, 0, 2, 2, o); px(5, 2, 4, 2, o); px(3, 4, 8, 2, o); px(2, 6, 10, 6, o); px(3, 12, 8, 1, o); px(4, 13, 6, 1, o)
        px(6, 6, 2, 2, y); px(5, 8, 4, 3, y)
    }
}

/** The mockup's arrow: 22x15 pixel art at 3x. */
@Composable
private fun Arrow() {
    Canvas(Modifier.size(66.dp, 45.dp)) {
        val u = size.width / 22f
        val c = Mc.SlotBg
        fun px(x: Int, y: Int, w: Int, h: Int) = drawRect(c, Offset(x * u, y * u), Size(w * u, h * u))
        px(0, 5, 14, 5)
        // the head: a triangle from x 14 to 22, rows 0..15
        for (i in 0 until 8) { px(14 + i, i, 1, 15 - 2 * i) }
    }
}

// ======================= Chat =======================

@Composable
private fun ChatTab() {
    val lines by GameLink.chat.collectAsState()
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.lastIndex) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.BottomStart) {
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom), modifier = Modifier.fillMaxSize()) {
                items(lines, key = { it.seq }) { line -> ChatRow(line) }
            }
        }
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val send = { if (text.isNotBlank()) { GameLink.say(text.trim()); text = "" } }
            McInput(text, { text = it }, "Type a message…",
                Modifier.weight(1f).fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).border(2.dp, Color(0xFFA0A0A0)),
                Color.White, onDone = send, doneLabel = "Send", max = 256)
            McButton("Send", Modifier.fillMaxHeight().width(mcWidth("Send") + 36.dp)) { send() }
        }
    }
}

@Composable
private fun ChatRow(line: ChatLine) {
    Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (line.sender != null) {
            val faces by GameLink.faces.collectAsState()
            Pixel(faces[line.sender] ?: GameLink.faceFor(line.sender), 32.dp)
        }
        BoxWithConstraints(Modifier.weight(1f)) { WrappedParts(line.parts, maxWidth) }
    }
}

/** Text wrapped at word boundaries to [width], each line [line] tall. */
@Composable
private fun McWrapped(text: String, width: Dp, color: Color, shadow: Boolean, line: Dp) {
    WrappedParts(listOf(ChatPart(text, (color.value shr 32).toInt() and 0xFFFFFF)), width, shadow, line)
}

/** Coloured chat text, wrapped at word boundaries to [width]. */
@Composable
private fun WrappedParts(parts: List<ChatPart>, width: Dp, shadow: Boolean = true, line: Dp? = null) {
    val font by GameAssets.font.collectAsState()
    val f = font
    val px = 2f
    val rows = remember(parts, width, f) {
        val out = ArrayList<MutableList<ChatPart>>().apply { add(ArrayList()) }
        var x = 0f
        val max = width.value / px
        parts.forEach { part ->
            Regex("\\S+|\\s+").findAll(part.text).forEach { m ->
                val word = m.value
                val w = f?.width(word) ?: (word.length * 6f)
                if (x + w > max && x > 0 && word.isNotBlank()) { out.add(ArrayList()); x = 0f }
                if (x == 0f && word.isBlank()) return@forEach
                out.last().add(ChatPart(word, part.color)); x += w
            }
        }
        out
    }
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        rows.forEach { row ->
            Row(if (line != null) Modifier.height(line) else Modifier, verticalAlignment = Alignment.CenterVertically) {
                row.forEach { McText(it.text, color = Color(0xFF000000.toInt() or it.color), shadow = shadow) }
            }
        }
    }
}

/**
 * A text box in the game's font. Tapping it opens ChestDS's own keyboard on this screen (the
 * system keyboard would need this screen to take focus, and with it the controller, from the game).
 */
@Composable
private fun McInput(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier, color: Color,
    onDone: () -> Unit = {}, doneLabel: String = "Done", max: Int = 100,
) {
    val open by CompanionUi.keys.collectAsState()
    val valueNow = rememberUpdatedState(value)
    val changeNow = rememberUpdatedState(onChange)
    val doneNow = rememberUpdatedState(onDone)
    val me = remember { KeyTarget({ valueNow.value }, { changeNow.value(it) }, { doneNow.value() }, doneLabel, max) }
    val active = open === me
    DisposableEffect(Unit) { onDispose { if (CompanionUi.keys.value === me) CompanionUi.keys.value = null } }
    var caret by remember { mutableStateOf(true) }
    LaunchedEffect(active) { while (active) { delay(300); caret = !caret } }
    Box(modifier.clipToBounds().padding(horizontal = 8.dp).tap { CompanionUi.keys.value = me }, contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty() && !active) McText(hint, color = Color(0xFF808080), shadow = false)
        else McText(value + if (active && caret) "_" else "", color = color)
    }
}

/**
 * ChestDS's keyboard for the text box selected in the game (a world's name, an anvil, a search
 * box), over whatever the bottom screen shows. Each key puts the text into the game straight away.
 */
@Composable
fun GameTextKeyboard() {
    val edit by GameLink.edit.collectAsState()
    val done by CompanionUi.doneWithText.collectAsState()
    val e = edit ?: return
    if (e.id == done) return
    var text by remember(e.id) { mutableStateOf(e.value) }
    val target = remember(e.id) {
        KeyTarget({ text }, { text = it; GameLink.setText(e.id, it) }, { CompanionUi.doneWithText.value = e.id }, "Done", e.max)
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).tap { CompanionUi.doneWithText.value = e.id }) {
        if (e.label.isNotBlank()) McText(e.label, Modifier.align(Alignment.TopCenter).padding(top = 24.dp), px = 3.dp)
        McKeyboard(target, Modifier.align(Alignment.BottomCenter))
    }
}

private val KEY_ROWS = listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")
private val SYMBOL_ROWS = listOf("1234567890", "@#\$%&*-+()", "!\"':;/?_=", "~<>[]{}")

/** A keyboard of game-style buttons along the bottom of the screen, with the text above it. */
@Composable
private fun McKeyboard(t: KeyTarget, modifier: Modifier) {
    var shift by remember(t) { mutableStateOf(t.get().isEmpty()) }
    var symbols by remember(t) { mutableStateOf(false) }
    var caret by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(300); caret = !caret } }
    val scope = rememberCoroutineScope()
    fun type(c: String) {
        val now = t.get()
        if (now.length < t.max) t.set(now + c)
        shift = false
    }
    fun back() { t.get().let { if (it.isNotEmpty()) t.set(it.dropLast(1)) } }
    val rows = if (symbols) SYMBOL_ROWS else KEY_ROWS
    val keyH = 40.dp
    Column(
        modifier.fillMaxWidth().background(Color(0xF0101010)).tap { }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(34.dp).background(Color.Black).border(2.dp, Color(0xFFA0A0A0)).clipToBounds().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            McText(t.get() + if (caret) "_" else "")
        }
        rows.forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().height(keyH), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (r == 3) McButton(if (symbols) "" else "Shift", Modifier.weight(1.6f).fillMaxHeight(), on = shift && !symbols) { if (!symbols) shift = !shift }
                if (r == 2) Spacer(Modifier.weight(0.5f))
                row.forEach { ch ->
                    val c = if (shift && !symbols) ch.uppercase() else ch.toString()
                    McButton(c, Modifier.weight(1f).fillMaxHeight()) { type(c) }
                }
                if (r == 2) Spacer(Modifier.weight(0.5f))
                if (r == 3) Box(
                    Modifier.weight(1.6f).fillMaxHeight().mcButton().pointerInput(t) {
                        // hold to keep deleting
                        awaitEachGesture {
                            awaitFirstDown()
                            val job = scope.launch { back(); delay(400); while (true) { back(); delay(60) } }
                            waitForUpOrCancellation()
                            job.cancel()
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) { McText("Del") }
            }
        }
        Row(Modifier.fillMaxWidth().height(keyH), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            McButton(if (symbols) "ABC" else "?123", Modifier.weight(1.6f).fillMaxHeight()) { symbols = !symbols }
            McButton(",", Modifier.weight(1f).fillMaxHeight()) { type(",") }
            McButton("", Modifier.weight(5f).fillMaxHeight()) { type(" ") }
            McButton(".", Modifier.weight(1f).fillMaxHeight()) { type(".") }
            McButton(t.doneLabel, Modifier.weight(2.2f).fillMaxHeight(), on = true) { CompanionUi.keys.value = null; t.done() }
        }
    }
}
