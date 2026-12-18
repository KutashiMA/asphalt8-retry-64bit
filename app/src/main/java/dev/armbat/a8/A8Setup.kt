package dev.armbat.a8

import android.os.Environment
import dev.armbat.GuestStorage
import java.io.File

/**
 * Puts the user's own Gameloft folder where the game looks for it.
 *
 * The game reads its data and its save backups from <storage>/gameloft, and the
 * container's storage is its own folder, so the folder is copied there. The
 * original is only read: it stays where it is.
 */
object A8Setup {
    private const val GAME_DIR = "gameloft/games/GloftA8HP"

    /** Where the game finds the folder inside the container. */
    fun target(): File = File(GuestStorage.root(), "gameloft")

    fun isReady(): Boolean = File(GuestStorage.root(), GAME_DIR).isDirectory

    /** The first place that holds a Gameloft folder with the game's directory in it. */
    fun findSource(): File? {
        val storage = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(storage, "gameloft"),
            File(storage, "Download/gameloft"),
            File(storage, "armbat/gameloft"),
        )
        return candidates.firstOrNull { File(it, "games/GloftA8HP").isDirectory }
    }

    /** Copies [source] into [target], reporting the bytes done of the total. */
    fun copy(source: File, progress: (done: Long, total: Long) -> Unit) {
        val total = size(source)
        var done = 0L
        val buffer = ByteArray(1 shl 20)
        fun walk(from: File, to: File) {
            if (from.isDirectory) {
                to.mkdirs()
                from.listFiles()?.sortedBy { it.name }?.forEach { walk(it, File(to, it.name)) }
                return
            }
            if (to.isFile && to.length() == from.length()) {
                done += from.length()
                progress(done, total)
                return
            }
            val partial = File(to.parentFile, to.name + ".part")
            from.inputStream().use { input ->
                partial.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        progress(done, total)
                    }
                }
            }
            if (!partial.renameTo(to)) {
                to.delete()
                check(partial.renameTo(to)) { "cannot write $to" }
            }
        }
        walk(source, target())
    }

    private fun size(file: File): Long =
        if (file.isDirectory) file.listFiles()?.sumOf { size(it) } ?: 0L else file.length()
}
