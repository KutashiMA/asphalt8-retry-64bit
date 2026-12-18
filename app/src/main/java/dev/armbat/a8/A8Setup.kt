package dev.armbat.a8

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import dev.armbat.ArmbatLog
import dev.armbat.GuestStorage
import java.io.File

/**
 * What the first launch settles: the user's own Gameloft folder, their own copy
 * of the mod's APK, and whether a save found in that folder should be used.
 *
 * The Gameloft folder is used where it is. Everything the game calls
 * <storage>/gameloft is pointed at it: the paths written out in the game's dex
 * (GuestDex.rules), the saved data folder (A8Guest.startActivityForResult) and
 * the paths its native code opens (guest_container.cpp, through [FOLDER_ENV]).
 */
object A8Setup {
    private const val TAG = "A8"
    private const val GAME = "games/GloftA8HP"
    private const val DATA = "main.sa2.Asphalt8.obb"
    private const val KEY_FOLDER = "gameloft.folder"
    private const val KEY_OPTIONS = "setup.options"
    private const val KEY_SAVE = "setup.save"

    /** Read by the runtime's path mapper when the guest world is built. */
    const val FOLDER_ENV = "A8_GAMELOFT"

    /** The mod's own launcher; the original game does not have it. */
    private const val MOD_ACTIVITY = "com.saveload.A8R.MainActivity"
    private const val MOD_VERSION = "1.6.0"

    // --- Gameloft folder -------------------------------------------------

    /** The folder the game sees as <storage>/gameloft. */
    fun folder(): File {
        val saved = A8.app?.let { A8.prefs(it).getString(KEY_FOLDER, null) }
        return if (saved != null) File(saved) else File(GuestStorage.root(), "gameloft")
    }

    /** The game's own directory inside [folder]. */
    fun gameDir(): File = File(folder(), GAME)

    fun setFolder(context: Context, folder: File) {
        A8.prefs(context).edit().putString(KEY_FOLDER, folder.absolutePath).commit()
        ArmbatLog.i(TAG, "gameloft folder: $folder")
    }

    /** Whether a folder was chosen and still holds the game's data. */
    fun folderReady(context: Context): Boolean =
        A8.prefs(context).contains(KEY_FOLDER) && isGameloft(folder())

    private fun isGameloft(folder: File): Boolean = File(folder, "$GAME/$DATA").isFile

    /** Folders in the usual places, to offer before the user has to look. */
    fun findFolders(): List<File> {
        val storage = Environment.getExternalStorageDirectory()
        return listOf("gameloft", "Download/gameloft", "Documents/gameloft", "${GuestStorage.FOLDER}/gameloft", "armbat/gameloft")
            .map { File(storage, it) }
            .filter { isGameloft(it) }
    }

    sealed interface Folder {
        data class Good(val folder: File) : Folder

        /** Not a place this application can open by path (a cloud provider, for one). */
        data object NoPath : Folder

        /** The game's directory is there, its big data file is not. */
        data object Incomplete : Folder
        data object Wrong : Folder
    }

    /**
     * Turns what the folder picker returned into the gameloft folder. The user
     * may have picked it, the folder around it, or one inside it.
     */
    fun resolveFolder(tree: Uri): Folder {
        val picked = pathOf(tree) ?: return Folder.NoPath
        val candidates = listOfNotNull(
            picked,
            File(picked, "gameloft"),
            picked.parentFile,
            picked.parentFile?.parentFile,
        )
        candidates.firstOrNull { isGameloft(it) }?.let { return Folder.Good(it) }
        return if (candidates.any { File(it, GAME).isDirectory }) Folder.Incomplete else Folder.Wrong
    }

    private fun pathOf(tree: Uri): File? {
        if (tree.authority != "com.android.externalstorage.documents") {
            return null
        }
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        val volume = id.substringBefore(':')
        val inside = id.substringAfter(':', "")
        val storage = Environment.getExternalStorageDirectory()
        val root = when (volume) {
            "primary" -> storage
            "home" -> File(storage, "Documents")
            else -> File("/storage", volume)
        }
        return (if (inside.isEmpty()) root else File(root, inside)).takeIf { it.isDirectory }
    }

    // --- The mod's APK ---------------------------------------------------

    enum class Archive { GOOD, NOT_THE_MOD, OTHER_VERSION, NOT_THE_GAME, UNREADABLE }

    fun checkArchive(context: Context, apk: File): Archive {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_ACTIVITIES)
            ?: return Archive.UNREADABLE
        return when {
            info.packageName != A8.PACKAGE -> Archive.NOT_THE_GAME
            info.activities.orEmpty().none { it.name == MOD_ACTIVITY } -> Archive.NOT_THE_MOD
            info.versionName != MOD_VERSION -> Archive.OTHER_VERSION
            else -> Archive.GOOD
        }
    }

    // --- Options and the save --------------------------------------------

    fun optionsDone(context: Context): Boolean = A8.prefs(context).getBoolean(KEY_OPTIONS, false)

    fun setOptionsDone(context: Context) {
        A8.prefs(context).edit().putBoolean(KEY_OPTIONS, true).commit()
    }

    private fun backup(): File = File(gameDir(), "save")

    private fun live(): File = File(GuestStorage.dataDir(A8.PACKAGE), "files")

    /** A save in the Gameloft folder, and none in the game yet: worth asking about. */
    fun shouldAskSave(context: Context): Boolean =
        !A8.prefs(context).getBoolean(KEY_SAVE, false) &&
            File(backup(), "profile").isFile &&
            !File(live(), "profile").exists()

    fun setSaveAsked(context: Context) {
        A8.prefs(context).edit().putBoolean(KEY_SAVE, true).commit()
    }

    fun saveDate(): Long = File(backup(), "profile").lastModified()

    /**
     * What the mod's own Restore button does: everything in the backup except
     * text files goes into the game's private folder. The backup is only read.
     * Refuses to replace a save the game already has.
     */
    fun useSave() {
        check(!File(live(), "profile").exists()) { "the game already has a save" }
        val from = backup()
        from.walkTopDown().filter { it.isFile && !it.name.endsWith(".txt") }
            // The profile last: a copy that stops half way leaves no save behind
            // and the question is asked again.
            .sortedBy { it.name == "profile" }
            .forEach { file ->
                val to = File(live(), file.relativeTo(from).path)
                to.parentFile?.mkdirs()
                file.copyTo(to, overwrite = true)
            }
        ArmbatLog.i(TAG, "save taken from $from")
    }
}
