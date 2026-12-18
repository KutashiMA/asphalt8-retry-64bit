package dev.armbat.a8

import android.content.Context
import dev.armbat.ArmbatLog
import java.io.File
import java.io.RandomAccessFile

/**
 * What this fork adds for Asphalt 8 (the "Retry" community mod of version 1.6.0).
 *
 * The container stays general; everything that only makes sense for this one
 * archive is kept in this package and switched on by [PACKAGE].
 */
object A8 {
    const val PACKAGE = "com.gameloft.android.HEP.GloftA8HP"

    /** The engine the mod assembles at run time and hands to System.load. */
    const val ENGINE = "libasphalt8.so"

    private const val TAG = "A8"
    private const val PREFS = "a8.settings"
    private const val KEY_BONUS = "bonus.max"

    /** The container's Application, set when the process starts (ArmbatApp). */
    @Volatile
    var app: Context? = null

    fun isGame(packageName: String?): Boolean = packageName == PACKAGE

    /** Daily credits bonus always on its top tier (Day 5, +100%). On unless turned off. */
    fun maxBonus(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BONUS, true)

    fun setMaxBonus(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_BONUS, on).commit()
    }

    /** Written with commit(): the game reads them from a process of its own. */
    internal fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * One change to the engine: [offset] in the file holds [original] (four
     * bytes, as they appear in the file) and gets [patched]. The file is the
     * ELF image itself, and for these addresses file offset and virtual address
     * are the same.
     */
    private class Patch(val name: String, val offset: Long, val original: Int, val patched: Int)

    /**
     * IsValidSave(): the profile carries the GLUID of the phone that wrote it
     * and a save from another phone is thrown away. The check only runs after
     * RecordDB::Load has accepted the file's CRCs, so a broken file still gets
     * a fresh profile; the next save writes this phone's GLUID.
     *   0xcf5b04  adcs r0, r0, r6  ->  mov r0, #1
     */
    private val ANY_SAVE = listOf(
        Patch("any save", 0xcf5b04, 0x0600b0e0, 0x0100a0e3),
    )

    /**
     * PlayerProfile::GetDailyBonusMultiplierTier(): the race reward and the
     * bonus screen both read the tier here. Answer the top one (index 4 of the
     * five tiers PriceMgr requires); the bonus still comes once a day.
     *   0xcf2068  movw r3, #0x1220   ->  mov r0, #4
     *   0xcf206c  ldr r0, [r0, r3]   ->  bx lr
     */
    private val MAX_BONUS = listOf(
        Patch("bonus tier", 0xcf2068, 0x203201e3, 0x0400a0e3),
        Patch("bonus return", 0xcf206c, 0x030090e7, 0x1eff2fe1),
    )

    /**
     * Patches the engine file in place before it is mapped. The mod writes the
     * file again on every launch, so this runs every time. A word that holds
     * neither the expected original nor the patch means a different engine
     * build: nothing is written then. Turning the bonus off restores its words.
     */
    fun patchEngine(context: Context?, path: String) {
        val file = File(path)
        if (file.name != ENGINE || !file.isFile) {
            return
        }
        val bonus = context?.let { maxBonus(it) } ?: true
        val wanted = ANY_SAVE.map { it to true } + MAX_BONUS.map { it to bonus }
        runCatching {
            RandomAccessFile(file, "rw").use { raf ->
                val found = wanted.associate { (patch, _) ->
                    raf.seek(patch.offset)
                    patch to raf.readInt()
                }
                val unknown = found.filter { (patch, word) -> word != patch.original && word != patch.patched }
                if (unknown.isNotEmpty()) {
                    ArmbatLog.w(TAG, "engine: unexpected build, left unchanged (${unknown.keys.joinToString { it.name }})")
                    return
                }
                for ((patch, on) in wanted) {
                    val target = if (on) patch.patched else patch.original
                    if (found[patch] != target) {
                        raf.seek(patch.offset)
                        raf.writeInt(target)
                    }
                }
            }
            ArmbatLog.i(TAG, "engine: any save on, max bonus ${if (bonus) "on" else "off"}")
        }.onFailure {
            ArmbatLog.w(TAG, "engine: patch failed: $it")
        }
    }
}
