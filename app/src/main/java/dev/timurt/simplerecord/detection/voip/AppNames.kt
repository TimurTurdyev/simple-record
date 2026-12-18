package dev.timurt.simplerecord.detection.voip

import android.content.Context

/** A name a person reads for a messenger's package: the common ones by heart, others from the system if it shows them. */
object AppNames {
    private val known = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thoughtcrime.securesms" to "Signal",
        "com.viber.voip" to "Viber",
        "com.google.android.apps.tachyon" to "Google Meet",
        "com.skype.raider" to "Skype",
    )

    // Without a <queries> entry Android 11+ hides other packages, so the lookup often fails: then no name.
    fun of(context: Context, pkg: String): String? = known[pkg] ?: runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()
}
