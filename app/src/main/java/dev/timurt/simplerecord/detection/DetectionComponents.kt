package dev.timurt.simplerecord.detection

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.incall.RecordingInCallService
import dev.timurt.simplerecord.detection.phonestate.PhoneStateReceiver

/** Exactly one detection component is enabled, so a call is never reported twice. */
class DetectionComponents(private val context: Context) {

    fun supported(mode: DetectionMode): Boolean =
        mode != DetectionMode.InCall || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun apply(mode: DetectionMode) {
        val effective = if (supported(mode)) mode else DetectionMode.PhoneState
        setEnabled(RecordingInCallService::class.java, effective == DetectionMode.InCall)
        setEnabled(PhoneStateReceiver::class.java, effective == DetectionMode.PhoneState)
        log.i { "detection mode $effective" }
    }

    private fun setEnabled(cls: Class<*>, enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, cls), state, PackageManager.DONT_KILL_APP,
        )
    }

    private companion object {
        val log = Logger("Detection")
    }
}
