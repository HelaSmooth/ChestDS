package io.github.chestds.launcher

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Just enough of Minecraft's NBT format to read a world's level.dat. */
object Nbt {
    fun readFile(file: File): Map<String, Any?>? = runCatching {
        file.inputStream().buffered().use { raw ->
            val input: InputStream = GZIPInputStream(raw)
            DataInputStream(input.buffered()).use { d ->
                val type = d.readByte().toInt()
                if (type != 10) return@use null
                d.readUTF()
                @Suppress("UNCHECKED_CAST")
                readPayload(d, 10) as Map<String, Any?>
            }
        }
    }.getOrNull()

    private fun readPayload(d: DataInputStream, type: Int): Any? = when (type) {
        1 -> d.readByte()
        2 -> d.readShort()
        3 -> d.readInt()
        4 -> d.readLong()
        5 -> d.readFloat()
        6 -> d.readDouble()
        7 -> ByteArray(d.readInt()).also { d.readFully(it) }
        8 -> d.readUTF()
        9 -> {
            val inner = d.readByte().toInt()
            val n = d.readInt()
            List(maxOf(0, n)) { readPayload(d, inner) }
        }
        10 -> buildMap {
            while (true) {
                val t = d.readByte().toInt()
                if (t == 0) break
                val name = d.readUTF()
                put(name, readPayload(d, t))
            }
        }
        11 -> IntArray(d.readInt()) { d.readInt() }
        12 -> LongArray(d.readInt()) { d.readLong() }
        else -> error("bad NBT tag $type")
    }

    @Suppress("UNCHECKED_CAST")
    fun Map<String, Any?>.compound(key: String) = this[key] as? Map<String, Any?>
}

data class WorldInfo(
    val displayName: String?,
    val mode: String,
    val seed: Long?,
    val position: String?,
)

object WorldReader {
    private val cache = HashMap<String, Pair<Long, WorldInfo>>()
    private val played = HashMap<String, Pair<Long, Long>>()

    /** The save's own LastPlayed time; file dates change when worlds are copied or imported. */
    fun lastPlayed(dir: File): Long {
        val level = File(dir, "level.dat")
        val stamp = level.lastModified()
        synchronized(played) { played[dir.path]?.takeIf { it.first == stamp }?.let { return it.second } }
        val t = with(Nbt) { readFile(level)?.compound("Data")?.get("LastPlayed") as? Long } ?: stamp
        synchronized(played) { played[dir.path] = stamp to t }
        return t
    }

    fun read(world: World): WorldInfo {
        val level = File(world.dir, "level.dat")
        val stamp = level.lastModified()
        synchronized(cache) { cache[world.dir.path]?.takeIf { it.first == stamp }?.let { return it.second } }
        val info = parse(world, level)
        synchronized(cache) { cache[world.dir.path] = stamp to info }
        return info
    }

    private fun parse(world: World, level: File): WorldInfo = with(Nbt) {
        val data = readFile(level)?.compound("Data") ?: return WorldInfo(null, "Unknown mode", null, null)
        val hardcore = ((data["hardcore"] ?: data.compound("difficulty_settings")?.get("hardcore")) as? Byte)?.toInt() == 1
        val mode = when (data["GameType"] as? Int) {
            0 -> if (hardcore) "Hardcore" else "Survival"
            1 -> "Creative"
            2 -> "Adventure"
            3 -> "Spectator"
            else -> "Survival"
        }
        // 26.x moved world generation settings into data/minecraft/world_gen_settings.dat
        val seed = data.compound("WorldGenSettings")?.get("seed") as? Long
            ?: data["RandomSeed"] as? Long
            ?: readFile(File(world.dir, "data/minecraft/world_gen_settings.dat"))?.compound("data")?.get("seed") as? Long
        val player = data.compound("Player") ?: newestPlayerFile(world)?.let { readFile(it) }
        val pos = (player?.get("Pos") as? List<*>)?.mapNotNull { (it as? Double)?.toInt() }
        WorldInfo(
            displayName = data["LevelName"] as? String,
            mode = mode,
            seed = seed,
            position = pos?.takeIf { it.size == 3 }?.joinToString(", "),
        )
    }

    /** 26.x keeps singleplayer player data in players/data; older versions in playerdata. */
    private fun newestPlayerFile(world: World): File? =
        listOf(File(world.dir, "players/data"), File(world.dir, "playerdata"))
            .flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.name.endsWith(".dat") }
            .maxByOrNull { it.lastModified() }
}
