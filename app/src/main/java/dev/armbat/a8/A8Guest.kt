package dev.armbat.a8

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.armbat.ArmbatLog
import dev.armbat.GuestStorage
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import java.lang.reflect.Field

/**
 * Stand-ins the game's own calls are pointed at (see [A8Dex]). Each one keeps
 * the signature of the call it replaces, with the receiver as first argument
 * for an instance call, so the rewrite only swaps the method reference.
 */
object A8Guest {
    private const val TAG = "A8"

    /** The mod's settings, one digit each; the first is "don't show again". */
    private const val MOD_SETTINGS = "unlzM21mBHz1bPBRu74x.txt"

    /**
     * Toast posts a window under the context's package. The guest's context
     * answers with the game's package, which is not this process's, so the
     * toast is refused; the wrapped context answers with the container's.
     */
    @JvmStatic
    fun makeText(context: Context, text: CharSequence?, duration: Int): Toast =
        Toast.makeText(HostContext.wrap(context), text, duration)

    @JvmStatic
    fun makeText(context: Context, resId: Int, duration: Int): Toast =
        Toast.makeText(HostContext.wrap(context), context.getText(resId), duration)

    /**
     * The mod's launcher ends itself with finishAffinity(), which in the
     * container would take the host's task with it. finish() ends only the
     * launcher, the way the game itself expects.
     */
    @JvmStatic
    fun finishAffinity(activity: Activity) {
        activity.finish()
    }

    /**
     * The game starts its installer from inside onCreate. The container
     * attaches the child once the parent is up, so the start is posted to the
     * next turn of the main loop instead.
     *
     * The folder of the game data is settled first. Left to itself, the
     * installer takes the first folder that is not empty, starting with
     * getExternalFilesDir(). Here that is the same folder as the game's private
     * files, so it would win over gameloft/ and the engine would not find its
     * data. The installer keeps a choice that is already saved.
     */
    @JvmStatic
    fun startActivityForResult(activity: Activity, intent: Intent, requestCode: Int) {
        val data = A8Setup.gameDir().path
        activity.getSharedPreferences("GamePrefs", Context.MODE_PRIVATE)
            .edit().putString("SDFolder", data).commit()
        ArmbatLog.i(TAG, "game data: $data")
        Handler(Looper.getMainLooper()).postDelayed({
            activity.startActivityForResult(intent, requestCode)
        }, 300)
    }

    /**
     * The mod's "Car Unlocking (Tier)" message box. Its OK button finishes the
     * installer before the game is started, which ends the whole game, so the
     * box is not shown.
     *
     * Skipping it is not enough. Once the engine is loaded the installer reads
     * the first digit of the mod's settings file: 1 ("don't show again") makes
     * it finish by itself, 0 makes it wait for the box's OK. So the digit is
     * set here, as ticking the box would.
     */
    @JvmStatic
    fun infoBox(context: Context) {
        val settings = File(GuestStorage.externalFilesDir(A8.PACKAGE), MOD_SETTINGS)
        runCatching {
            val flags = if (settings.isFile) settings.readText() else ""
            settings.writeText("1" + flags.drop(1).ifEmpty { "0000" })
        }.onSuccess {
            ArmbatLog.i(TAG, "info box skipped")
        }.onFailure {
            ArmbatLog.w(TAG, "info box: could not save the setting: $it")
        }
    }

    /**
     * The mod's own unzip, except that it closes the archive. On every start the
     * mod unpacks five archives in its temp folder, never closes them and then
     * deletes them, which leaves the closing to the garbage collector. That
     * folder is on the shared storage here, where closing a deleted file fails
     * with EIO, and ART ends the process when that happens in the collector's
     * thread: the game quit around PLAY, or not, depending on when the
     * collector ran.
     */
    @JvmStatic
    fun unzip(archive: String, directory: String) {
        try {
            ZipFile(archive).use { extract(it, directory) }
        } catch (error: IOException) {
            ArmbatLog.w(TAG, "unzip $archive: $error")
        }
    }

    private fun extract(zip: ZipFile, directory: String) {
        for (entry in zip.entries()) {
            val file = File(directory, entry.name)
            file.parentFile?.mkdirs()
            zip.getInputStream(entry).use { input ->
                file.outputStream().use { input.copyTo(it, 1 shl 16) }
            }
        }
    }

    /** The game's Application, set once it is attached (GuestLauncher). */
    @Volatile
    @JvmField
    var application: Application? = null

    /**
     * The platform answers with this process's Application, the container's,
     * and the mod looks there for files that are in its own APK. Every option
     * that unpacks one (natural colours, bokeh, music, plates, the data update)
     * then ended the game with a FileNotFoundException.
     */
    @JvmStatic
    fun currentApplication(): Application? = application ?: A8.app?.applicationContext as? Application

    /**
     * Calligraphy reads LayoutInflater.mConstructorArgs, a field this Android
     * hides. With the field missing it would index a null array. A spare array
     * lets it continue; the view is then built with the inflater's own context,
     * which is what the platform inflater does anyway.
     */
    @JvmStatic
    fun getValue(field: Field?, owner: Any?): Any? {
        if (field == null) {
            return arrayOfNulls<Any>(2)
        }
        return runCatching {
            field.isAccessible = true
            field.get(owner)
        }.getOrNull() ?: arrayOfNulls<Any>(2)
    }

    /** The matching write: nothing to write back when the field is hidden. */
    @JvmStatic
    fun setValue(field: Field?, owner: Any?, value: Any?) {
        if (field == null) {
            return
        }
        runCatching {
            field.isAccessible = true
            field.set(owner, value)
        }
    }
}

/** A context that names the container's package, for windows a guest posts. */
class HostContext private constructor(base: Context, private val host: String) : ContextWrapper(base) {
    override fun getPackageName(): String = host
    override fun getOpPackageName(): String = host
    override fun getApplicationContext(): Context = this

    companion object {
        /** This process's own package: the only one its windows may be posted under. */
        private val HOST_PACKAGE: String = dev.armbat.BuildConfig.APPLICATION_ID

        fun wrap(context: Context): Context =
            if (context is HostContext) context else HostContext(context, HOST_PACKAGE)
    }
}

/** android.widget.Toast built on a [HostContext]; replaces `new Toast(context)`. */
class HostToast(context: Context) : Toast(HostContext.wrap(context))
