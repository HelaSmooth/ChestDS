package io.github.chestds.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.zip.ZipFile

/** One inventory slot as the game reports it. Index: 0-8 hotbar, 9-35 storage, 36-39 armour feet..head, 40 off-hand. */
data class GameSlot(val index: Int, val id: String, val count: Int, val name: String)

data class GameState(
    val x: Int, val y: Int, val z: Int, val yaw: Float,
    val dimension: String, val biomeName: String, val world: String,
    val selected: Int, val slots: Map<Int, GameSlot>,
    /** The player's name (whose figure the Inventory shows). */
    val player: String = "",
    /** Worn armour by slot (head, chest, legs, feet): texture layers as the game draws them. */
    val armor: Map<String, List<ArmorLayer>> = emptyMap(),
)

/** One texture layer of a worn armour piece; [color] is its dye (ARGB) or -1. */
data class ArmorLayer(val tex: String, val color: Int)

/** A player's whole skin, and whether it has the slim (3-pixel) arms. */
class Skin(val image: android.graphics.Bitmap, val slim: Boolean)

/** A run of chat text in one colour (RGB). */
data class ChatPart(val text: String, val color: Int)
data class ChatLine(val seq: Long, val sender: String?, val parts: List<ChatPart>)

data class PlayerPos(val x: Double, val y: Double, val z: Double, val yaw: Float)

/** One 16x16 chunk of map: its picture and when it was fetched. */
class MapChunk(val image: ImageBitmap, val at: Long)

/** The game's focused text box (world name, anvil, search): [id] tells one box from another. */
data class GameEdit(val id: Int, val value: String, val label: String, val max: Int)

data class RecipeEntry(
    val recipe: Int, val kind: String, val width: Int, val inputs: List<List<String>>,
    val fuel: List<String>, val out: String, val count: Int, val station: String,
)

data class ItemInfo(val id: String, val name: String)

/**
 * Talks to the ChestDS Companion mod inside the running game (a loopback socket whose port and
 * token the mod writes to this app's private cache folder) and keeps what the bottom screen shows.
 */
object GameLink {
    private const val INFO_FILE = "chestds-companion.json"
    private const val ICON_SIZE = 80

    val connected = MutableStateFlow(false)
    val state = MutableStateFlow<GameState?>(null)
    val chat = MutableStateFlow<List<ChatLine>>(emptyList())
    val icons = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val faces = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    /** Whole skins by player name, for the player's figure in the Inventory. */
    val skins = MutableStateFlow<Map<String, Skin>>(emptyMap())
    /** Map chunks by [chunkKey], for the world and dimension in [mapFor]. */
    val chunks = java.util.concurrent.ConcurrentHashMap<Long, MapChunk>()
    /** Bumped when [chunks] changes, so the map redraws. */
    val mapVersion = MutableStateFlow(0)
    private var mapFor = ""
    val items = MutableStateFlow<List<ItemInfo>>(emptyList())
    /** The text box selected in the game, on any screen (menus too), or null. */
    val edit = MutableStateFlow<GameEdit?>(null)

    /** Which tab is showing, so only its data is fetched. */
    @Volatile var tab: CompanionTab = CompanionTab.MAP
    @Volatile var mapRadius = 110
    /** Where the map is centred, or null to follow the player. */
    @Volatile var mapCentre: Pair<Int, Int>? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private val wantedIcons = LinkedHashSet<String>()
    private val wantedFaces = LinkedHashSet<String>()
    /** Pictures to fetch when nothing on screen is waiting: the rest of the item list. */
    private val laterIcons = LinkedHashSet<String>()
    private var lastChat = 0L
    private lateinit var cacheDir: File

    /** Where the player is, 20 times a second (the map scrolls with it). */
    val pos = MutableStateFlow<PlayerPos?>(null)

    /** One connection to the mod: a request, then its answer. Each loop has its own, so a slow
     * request (item pictures) never holds up another (the map). */
    private class Link {
        private var socket: Socket? = null
        private var reader: BufferedReader? = null
        private var writer: OutputStreamWriter? = null
        val open get() = socket != null

        fun connect(): Boolean {
            val info = File(cacheDir, INFO_FILE)
            if (!info.isFile) return false
            return try {
                val o = JSONObject(info.readText())
                val s = Socket()
                // the mod listens on 127.0.0.1; Android's getLoopbackAddress() is ::1
                s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), o.getInt("port")), 1000)
                s.soTimeout = 20000
                s.tcpNoDelay = true
                val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8), 1 shl 16)
                val w = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                w.write(JSONObject().put("token", o.getString("token")).toString() + "\n"); w.flush()
                if (r.readLine()?.contains("\"ok\"") != true) { s.close(); return false }
                synchronized(this) { socket = s; reader = r; writer = w }
                true
            } catch (e: Exception) {
                false
            }
        }

        fun close() = synchronized(this) {
            runCatching { socket?.close() }
            socket = null; reader = null; writer = null
        }

        fun ask(req: JSONObject): JSONObject? = synchronized(this) {
            val w = writer ?: return null
            val r = reader ?: return null
            w.write(req.toString() + "\n"); w.flush()
            val line = r.readLine() ?: throw java.io.EOFException()
            JSONObject(line)
        }
    }

    private val main = Link()
    private val fast = Link()
    private val pictures = Link()

    fun start(context: Context) {
        if (started) return
        started = true
        cacheDir = context.cacheDir
        Thread(::mainLoop, "ChestDS companion").apply { isDaemon = true; start() }
        Thread(::fastLoop, "ChestDS companion map").apply { isDaemon = true; start() }
        Thread(::pictureLoop, "ChestDS companion pictures").apply { isDaemon = true; start() }
        Thread(::figureLoop, "ChestDS companion figure").apply { isDaemon = true; start() }
    }

    /** Forget the last game's connection details (ChestDS is starting a new game). */
    fun forgetOldGame(context: Context) {
        File(context.cacheDir, INFO_FILE).delete()
    }

    /** Runs [body] over and over on [link], reconnecting when the game goes away. */
    private fun run(link: Link, pause: Long, onLost: () -> Unit = {}, body: () -> Unit) {
        while (true) {
            try {
                if (!link.open && !link.connect()) { Thread.sleep(1000); continue }
                body()
                Thread.sleep(pause)
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                link.close()
                onLost()
            }
        }
    }

    /** Game state, chat, faces and the item list. */
    private fun mainLoop() = run(main, 300, ::disconnect) {
        val res = main.ask(JSONObject().put("op", "state").put("chatAfter", lastChat)) ?: return@run
        readState(res)
        connected.value = true
        if (state.value != null) {
            fetchFaces()
            fetchArmorTextures()
            if (items.value.isEmpty() && tab == CompanionTab.RECIPES) fetchItems()
        }
    }

    /** The player's position and the map. */
    private fun fastLoop() = run(fast, 50) {
        if (state.value == null) { Thread.sleep(250); return@run }
        val p = fast.ask(JSONObject().put("op", "pos")) ?: return@run
        if (p.has("x")) pos.value = PlayerPos(p.getDouble("x"), p.getDouble("y"), p.getDouble("z"), p.getDouble("yaw").toFloat())
        if (tab == CompanionTab.MAP) fetchChunks(System.currentTimeMillis())
    }

    /** Item pictures: from the disk cache, else from the game; and the player's figure. */
    private fun pictureLoop() = run(pictures, 30) {
        if (state.value == null) { Thread.sleep(250); return@run }
        fetchIcons()
    }

    /** The player as the game draws them in its inventory (3D, with armour), while Inventory is open. */
    val figure = MutableStateFlow<ImageBitmap?>(null)
    /** Turns the figure, -1..1, as the mouse does over it in the game's inventory. */
    @Volatile var figureTurn = 0f
    private val figureLink = Link()
    private var lastFigureN = -1

    /** The figure, on its own connection, as often as the game has a new one (about 30 a second at most). */
    private fun figureLoop() = run(figureLink, 30) {
        if (state.value == null || tab != CompanionTab.INVENTORY) { Thread.sleep(150); return@run }
        val res = figureLink.ask(JSONObject().put("op", "figure").put("turn", figureTurn.toDouble())) ?: return@run
        val n = res.optInt("n")
        if (res.has("argb") && n != lastFigureN) { lastFigureN = n; figure.value = bitmap(res).asImageBitmap() }
    }

    private fun disconnect() {
        connected.value = false
        state.value = null
        edit.value = null
        pos.value = null
        chunks.clear()
        mapFor = ""
        chat.value = emptyList()
        items.value = emptyList()
        icons.value = emptyMap()
        faces.value = emptyMap()
        skins.value = emptyMap()
        lastChat = 0
        faceTried.clear()
        provisional.clear()
        armorTried.clear()
        armorTextures.value = emptyMap()
        figure.value = null
        iconDir = null
        synchronized(wantedIcons) { wantedIcons.clear(); laterIcons.clear() }
    }

    /** One request and its answer on the main connection; null if not connected. */
    fun ask(req: JSONObject): JSONObject? = main.ask(req)

    private fun readArmor(o: JSONObject?): Map<String, List<ArmorLayer>> {
        if (o == null) return emptyMap()
        val out = HashMap<String, List<ArmorLayer>>()
        for (slot in o.keys()) {
            val arr = o.optJSONArray(slot) ?: continue
            out[slot] = List(arr.length()) { i -> arr.getJSONObject(i).let { ArmorLayer(it.getString("tex"), it.getInt("color")) } }
        }
        return out
    }

    /** Armour textures by path, fetched from the game (so resource packs and mods show too). */
    val armorTextures = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    private val armorTried = HashMap<String, Long>()

    private fun fetchArmorTextures() {
        val want = state.value?.armor?.values?.flatten()?.map { it.tex }?.toSet() ?: return
        val now = System.currentTimeMillis()
        for (tex in want) {
            if (tex in armorTextures.value || now - (armorTried[tex] ?: 0L) < 10000) continue
            armorTried[tex] = now
            val res = main.ask(JSONObject().put("op", "texture").put("path", tex)) ?: continue
            if (res.has("argb")) armorTextures.value = armorTextures.value + (tex to bitmap(res).asImageBitmap())
        }
    }

    private fun readState(o: JSONObject) {
        edit.value = o.optJSONObject("edit")?.let {
            GameEdit(it.getInt("id"), it.optString("value"), it.optString("label"), it.optInt("max", 256))
        }
        if (!o.optBoolean("inGame")) { state.value = null; return }
        val slots = HashMap<Int, GameSlot>()
        o.optJSONArray("slots")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                slots[s.getInt("i")] = GameSlot(s.getInt("i"), s.getString("id"), s.getInt("n"), s.getString("name"))
            }
        }
        state.value = GameState(
            o.getInt("x"), o.getInt("y"), o.getInt("z"), o.optDouble("yaw").toFloat(),
            o.optString("dimension"), o.optString("biomeName"), o.optString("world"),
            o.optInt("selected"), slots, o.optString("player"), readArmor(o.optJSONObject("armor")),
        )
        o.optJSONObject("death")?.let { d ->
            val world = o.optString("world")
            if (world.isNotEmpty()) Waypoints.death(world, d.getString("dimension"), d.getInt("x"), d.getInt("y"), d.getInt("z"))
        }
        val newChat = o.optJSONArray("chat")
        if (newChat != null && newChat.length() > 0) {
            val lines = ArrayList(chat.value)
            for (i in 0 until newChat.length()) {
                val c = newChat.getJSONObject(i)
                val parts = ArrayList<ChatPart>()
                c.optJSONArray("parts")?.let { p -> for (k in 0 until p.length()) p.getJSONObject(k).let { parts += ChatPart(it.getString("t"), it.getInt("c")) } }
                if (parts.isEmpty()) parts += ChatPart(c.getString("text"), 0xFFFFFF)
                lines += ChatLine(c.getLong("seq"), c.optString("sender").ifEmpty { null }, parts)
                lastChat = maxOf(lastChat, c.getLong("seq"))
            }
            chat.value = lines.takeLast(100)
        }
    }

    // ---- pictures ----

    /** The picture of [id], asking the game for it when it isn't here yet. */
    fun iconFor(id: String): ImageBitmap? {
        val have = icons.value[id]
        if (have == null) synchronized(wantedIcons) { wantedIcons += id }
        return have
    }

    fun faceFor(name: String): ImageBitmap? {
        val have = faces.value[name]
        if (have == null) synchronized(wantedFaces) { wantedFaces += name }
        return have
    }

    /** Saved item pictures for this pack and its resource packs, so they show at once next time. */
    @Volatile private var iconDir: File? = null

    private fun iconDir(): File? {
        iconDir?.let { return it }
        val pack = runCatching { File(ControlifyAuto.lastPackFile.readText().trim()) }.getOrNull() ?: return null
        val packs = runCatching { File(pack, "options.txt").readLines().firstOrNull { it.startsWith("resourcePacks:") } }.getOrNull().orEmpty()
        val key = "${pack.name}-${(packs + ICON_SIZE).hashCode().toUInt().toString(16)}".replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(cacheDir, "icons/$key").also { it.mkdirs(); iconDir = it }
    }

    private fun iconFile(dir: File, id: String) = File(dir, id.replace(':', '+').replace('/', '~') + ".png")

    private fun fetchIcons() {
        val batch = synchronized(wantedIcons) {
            wantedIcons.removeAll(icons.value.keys)
            laterIcons.removeAll(icons.value.keys)
            val from = if (wantedIcons.isNotEmpty()) wantedIcons else laterIcons
            from.take(128).also { from.removeAll(it.toSet()) }
        }
        if (batch.isEmpty()) { Thread.sleep(120); return }
        val dir = iconDir()
        val next = HashMap(icons.value)
        val missing = ArrayList<String>()
        for (id in batch) {
            val f = dir?.let { iconFile(it, id) }
            val saved = f?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
            if (saved != null) next[id] = saved.asImageBitmap() else missing += id
        }
        if (missing.isNotEmpty()) {
            val res = pictures.ask(JSONObject().put("op", "icons").put("items", JSONArray(missing)).put("size", ICON_SIZE))
            val got = res?.optJSONObject("icons")
            if (got != null) for (id in missing) got.optJSONObject(id)?.let {
                val bmp = bitmap(it)
                next[id] = bmp.asImageBitmap()
                // keep it for next time, unless it came back blank (the game wasn't ready)
                val blank = IntArray(bmp.width * bmp.height).also { px -> bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height) }.all { it ushr 24 == 0 }
                if (!blank) dir?.let { d -> runCatching { iconFile(d, id).outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } } }
            }
        }
        icons.value = next
    }

    /** Asks for pictures of [ids] ahead of time (lowest priority: after what's on screen). */
    fun prefetchIcons(ids: List<String>) = synchronized(wantedIcons) {
        val have = icons.value.keys
        ids.forEach { if (it !in have) laterIcons += it }
    }

    /** When each face was last tried, so a failed one is tried again a little later. */
    private val faceTried = HashMap<String, Long>()
    /** Players shown with a default skin for now, asked again until their own arrives. */
    private val provisional = HashSet<String>()

    private fun fetchFaces() {
        val now = System.currentTimeMillis()
        val have = faces.value
        val batch = synchronized(wantedFaces) {
            // everyone talking in chat without a face yet, not just those asked for on screen
            chat.value.forEach { l -> l.sender?.let { if (it !in have) wantedFaces += it } }
            // and the player, for their figure in the Inventory
            state.value?.player?.takeIf { it.isNotEmpty() && it !in have }?.let { wantedFaces += it }
            provisional.filter { now - (faceTried[it] ?: 0L) > 10000 }.forEach { wantedFaces += it }
            wantedFaces.filter { now - (faceTried[it] ?: 0L) > 5000 }.also { wantedFaces.removeAll(it.toSet()) }
        }
        if (batch.isEmpty()) return
        batch.forEach { faceTried[it] = now }
        val next = HashMap(faces.value)
        for (name in batch) {
            if (next.containsKey(name) && name !in provisional) continue
            val res = ask(JSONObject().put("op", "skin").put("name", name)) ?: continue
            val skin: Bitmap? = when {
                res.has("argb") -> bitmap(res)
                res.has("hash") -> res.getString("hash").let { h ->
                    File(GAME_DIR, "assets/skins/${h.take(2)}/$h").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
                        ?: downloadSkin(h, res.optString("url"))
                        ?: res.optString("fallback").takeIf { it.isNotEmpty() }?.let { path ->
                            main.ask(JSONObject().put("op", "texture").put("path", path))?.takeIf { it.has("argb") }?.let(::bitmap)
                        }
                }
                else -> null
            }
            if (res.optBoolean("provisional")) provisional += name else provisional -= name
            skin?.let {
                next[name] = face(it)
                skins.value = skins.value + (name to Skin(it, res.optBoolean("slim")))
            }
        }
        faces.value = next
    }

    /**
     * A skin the game hasn't saved yet, from Mojang's skin server (only there: the address comes
     * from the player's profile), kept in ChestDS's cache.
     */
    private fun downloadSkin(hash: String, url: String): Bitmap? {
        if (!Regex("[0-9a-f]{16,128}").matches(hash)) return null
        val file = File(cacheDir, "skins/$hash")
        if (!file.isFile) {
            val u = runCatching { java.net.URL(url) }.getOrNull() ?: return null
            if (u.protocol !in setOf("http", "https") || u.host != "textures.minecraft.net") return null
            runCatching {
                val c = java.net.URL("https://textures.minecraft.net" + u.path).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                c.setRequestProperty("User-Agent", "ChestDS/$CHESTDS_VERSION")
                val bytes = c.inputStream.use { it.readBytes() }
                if (c.responseCode == 200 && bytes.size < 1_000_000) {
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                }
            }
        }
        return file.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
    }

    /** The 8x8 face with the hat layer on top. */
    private fun face(skin: Bitmap): ImageBitmap {
        val u = skin.width / 64
        val out = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint().apply { isFilterBitmap = false }
        c.drawBitmap(skin, android.graphics.Rect(8 * u, 8 * u, 16 * u, 16 * u), android.graphics.Rect(0, 0, 8, 8), p)
        c.drawBitmap(skin, android.graphics.Rect(40 * u, 8 * u, 48 * u, 16 * u), android.graphics.Rect(0, 0, 8, 8), p)
        return out.asImageBitmap()
    }

    fun chunkKey(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    /**
     * Keeps the map's chunks around the view: missing ones first, nearest first, then a slow
     * refresh (the nearest chunks every few seconds, the rest when they're a minute old).
     */
    private fun fetchChunks(now: Long) {
        val s = state.value ?: return
        val key = "${s.world}|${s.dimension}"
        if (key != mapFor) { chunks.clear(); mapFor = key; mapVersion.value++ }
        val (cx, cz) = mapCentre ?: (pos.value?.let { it.x.toInt() to it.z.toInt() } ?: (s.x to s.z))
        val r = (mapRadius shr 4) + 1
        val pcx = cx shr 4; val pcz = cz shr 4
        val wanted = ArrayList<Triple<Int, Int, Int>>()
        for (dz in -r..r) for (dx in -r..r) {
            val x = pcx + dx; val z = pcz + dz
            val have = chunks[chunkKey(x, z)]
            val d = dx * dx + dz * dz
            val stale = when {
                have == null -> true
                d <= 4 -> now - have.at > 3000
                else -> now - have.at > 60000
            }
            if (stale) wanted += Triple(x, z, if (have == null) d else d + 100000)
        }
        if (wanted.isEmpty()) return
        val batch = wanted.sortedBy { it.third }.take(64)
        val list = JSONArray()
        batch.forEach { list.put(JSONArray().put(it.first).put(it.second)) }
        val res = fast.ask(JSONObject().put("op", "chunks").put("list", list)) ?: return
        val got = res.optJSONArray("chunks") ?: return
        for (i in 0 until got.length()) {
            val c = got.getJSONObject(i)
            chunks[chunkKey(c.getInt("x"), c.getInt("z"))] = MapChunk(image(c.put("w", 16).put("h", 16)), now)
        }
        // chunks the game hasn't loaded: try again later, not on every pass
        batch.forEach { (x, z, _) -> chunks.putIfAbsent(chunkKey(x, z), MapChunk(EMPTY_CHUNK, now)) }
        if (got.length() > 0) mapVersion.value++
    }

    private val EMPTY_CHUNK: ImageBitmap by lazy { Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImageBitmap() }

    private fun fetchItems() {
        val res = ask(JSONObject().put("op", "items")) ?: return
        val arr = res.optJSONArray("items") ?: return
        items.value = List(arr.length()) { i -> arr.getJSONObject(i).let { ItemInfo(it.getString("id"), it.getString("name")) } }
        prefetchIcons(items.value.map { it.id })
    }

    private fun bitmap(o: JSONObject): Bitmap {
        val w = o.getInt("w"); val h = o.getInt("h")
        val bytes = Base64.decode(o.getString("argb"), Base64.DEFAULT)
        val px = IntArray(w * h)
        ByteBuffer.wrap(bytes).asIntBuffer().get(px)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun image(o: JSONObject): ImageBitmap = bitmap(o).asImageBitmap()

    // ---- actions (run off the main thread) ----

    private fun act(req: JSONObject, then: (JSONObject?) -> Unit = {}) {
        scope.launch { then(runCatching { ask(req) }.getOrNull()) }
    }

    fun selectHotbar(slot: Int) = act(JSONObject().put("op", "select").put("slot", slot))
    fun sort() = act(JSONObject().put("op", "sort"))
    fun move(from: Int, to: Int) = act(JSONObject().put("op", "move").put("from", from).put("to", to))
    fun drop(slot: Int) = act(JSONObject().put("op", "drop").put("slot", slot))
    fun craft() = act(JSONObject().put("op", "craft"))
    fun spread(from: Int, to: List<Int>, count: Int) =
        act(JSONObject().put("op", "spread").put("from", from).put("to", org.json.JSONArray(to)).put("count", count))
    fun say(text: String) = act(JSONObject().put("op", "say").put("text", text))

    /** In order, one at a time, so fast typing never lands out of order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val typing = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Puts [value] into the game's text box [id] (if it is still the selected one). */
    fun setText(id: Int, value: String) {
        typing.launch { runCatching { ask(JSONObject().put("op", "text").put("id", id).put("value", value)) } }
    }
    fun place(recipe: Int, then: (String?) -> Unit) =
        act(JSONObject().put("op", "place").put("recipe", recipe)) { then(it?.optString("error")?.ifEmpty { null }) }

    fun recipes(item: String, uses: Boolean, then: (List<RecipeEntry>) -> Unit) =
        act(JSONObject().put("op", "recipes").put("item", item).put("uses", uses)) { res ->
            val arr = res?.optJSONArray("recipes") ?: return@act then(emptyList())
            fun strings(a: JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getString(it) }
            then(List(arr.length()) { i ->
                val r = arr.getJSONObject(i)
                val ins = r.getJSONArray("in")
                RecipeEntry(r.getInt("recipe"), r.getString("kind"), r.getInt("width"),
                    List(ins.length()) { strings(ins.getJSONArray(it)) }, strings(r.optJSONArray("fuel")),
                    r.getString("out"), r.getInt("count"), r.optString("station"))
            })
        }
}

enum class CompanionTab(val label: String, val icon: String) {
    MAP("Map", "minecraft:filled_map"),
    INVENTORY("Inventory", "minecraft:leather_boots"),
    RECIPES("Recipes", "minecraft:crafting_table"),
    CHAT("Chat", "minecraft:paper"),
}

/**
 * Pictures and the font from the player's own copy of the game (the pack's game jar), read at
 * runtime; ChestDS ships none of them.
 */
object GameAssets {
    val font = MutableStateFlow<McFont?>(null)
    private val textures = HashMap<String, ImageBitmap?>()
    private var jar: File? = null
    private var zip: ZipFile? = null

    /** Opens [packDir]'s game jar and reads the font (call off the main thread). */
    @Synchronized
    fun load(packDir: File) {
        val j = gameJar(packDir) ?: return
        if (j == jar && font.value != null) return
        runCatching { zip?.close() }
        jar = j
        zip = runCatching { ZipFile(j) }.getOrNull()
        synchronized(textures) { textures.clear() }
        font.value = runCatching { McFont.load(zip!!) }.getOrNull()
    }

    fun texture(path: String): ImageBitmap? = synchronized(textures) {
        textures.getOrPut(path) {
            runCatching {
                val z = zip ?: return@runCatching null
                z.getInputStream(z.getEntry("assets/minecraft/textures/$path.png")).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()
        }
    }

    /** The pack's game jar, or the vanilla one it builds on. */
    private fun gameJar(packDir: File): File? {
        File(packDir, "${packDir.name}.jar").takeIf { it.length() > 1_000_000 }?.let { return it }
        val json = runCatching { JSONObject(File(packDir, "${packDir.name}.json").readText()) }.getOrNull() ?: return null
        val parent = json.optString("inheritsFrom").ifEmpty { json.optString("jar") }.ifEmpty { return null }
        return File(packDir.parentFile, "$parent/$parent.jar").takeIf { it.isFile }
    }
}
