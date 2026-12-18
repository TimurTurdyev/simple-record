package dev.timurt.simplerecord.shell

import android.content.AttributionSource
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process

/**
 * ContentProvider.call from the shell process, the way `content call` does it.
 * The hidden ActivityManager API is open to app_process; there is no Context here.
 */
internal object ProviderCall {
    private const val SHELL_PACKAGE = "com.android.shell"

    fun call(authority: String, method: String, arg: String?, extras: Bundle?): Bundle? {
        val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        val token: IBinder? = null
        val holder = am.javaClass.getMethod(
            "getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType, IBinder::class.java, String::class.java,
        ).invoke(am, authority, 0, token, authority) ?: error("provider $authority not found")
        val provider = holder.javaClass.getField("provider").get(holder) ?: error("provider $authority is null")
        try {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val source = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
                provider.javaClass.getMethod(
                    "call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java,
                ).invoke(provider, source, authority, method, arg, extras) as Bundle?
            } else {
                provider.javaClass.getMethod(
                    "call", String::class.java, String::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java,
                ).invoke(provider, SHELL_PACKAGE, null, authority, method, arg, extras) as Bundle?
            }
        } finally {
            runCatching {
                am.javaClass.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.javaPrimitiveType)
                    .invoke(am, authority, token, 0)
            }
        }
    }

    /** Settings.Global without spawning the `settings` tool. */
    fun getGlobal(name: String): String? = call("settings", "GET_global", name, null)?.getString("value")

    fun putGlobal(name: String, value: String) {
        call("settings", "PUT_global", name, Bundle().apply { putString("value", value) })
    }
}
