package io.github.chestds.launcher

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Backups {
    private const val KEEP = 5

    private fun folder(pack: Pack, world: World) = File(BACKUP_DIR, "${pack.name}/${world.dir.name}")

    /** Zips a world into /sdcard/ChestDS/backups/<pack>/<world>/<time>.zip, keeping the newest five. */
    fun backUp(pack: Pack, world: World): File {
        val dir = folder(pack, world).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val out = File(dir, "$stamp.zip")
        val tmp = File(dir, "$stamp.zip.part")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            world.dir.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { f ->
                zip.putNextEntry(ZipEntry(world.dir.name + "/" + f.relativeTo(world.dir).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        tmp.renameTo(out)
        dir.listFiles { f -> f.name.endsWith(".zip") }.orEmpty().sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
        return out
    }

    fun count(pack: Pack, world: World): Int =
        folder(pack, world).listFiles { f -> f.name.endsWith(".zip") }?.size ?: 0

    /** Copies a world into another pack's saves, adding " (2)" etc. if the name is taken. */
    fun copyWorld(world: World, to: Pack): File {
        to.savesDir.mkdirs()
        var target = File(to.savesDir, world.dir.name)
        var n = 2
        while (target.exists()) target = File(to.savesDir, "${world.dir.name} (${n++})")
        world.dir.copyRecursively(target, overwrite = false) { file, e ->
            if (file.name == "session.lock") OnErrorAction.SKIP else throw e
        }
        File(target, "session.lock").delete()
        return target
    }
}
