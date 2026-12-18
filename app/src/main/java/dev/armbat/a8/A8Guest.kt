package dev.armbat.a8

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.armbat.ArmbatLog
import java.lang.reflect.Field

/**
 * Stand-ins the game's own calls are pointed at (see [A8Dex]). Each one keeps
 * the signature of the call it replaces, with the receiver as first argument
 * for an instance call, so the rewrite only swaps the method reference.
 */
object A8Guest {
    private const val TAG = "A8"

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
     */
    @JvmStatic
    fun startActivityForResult(activity: Activity, intent: Intent, requestCode: Int) {
        Handler(Looper.getMainLooper()).postDelayed({
            activity.startActivityForResult(intent, requestCode)
        }, 300)
    }

    /**
     * The mod's "Car Unlocking (Tier)" message box. Its OK button finishes the
     * installer before the game is started, which ends the whole game, so the
     * box is not shown.
     */
    @JvmStatic
    fun infoBox(context: Context) {
        ArmbatLog.i(TAG, "info box skipped")
    }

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
