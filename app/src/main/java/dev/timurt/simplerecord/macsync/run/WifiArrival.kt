package dev.timurt.simplerecord.macsync.run

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.IntentCompat
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import dev.timurt.simplerecord.core.logging.Logger

/**
 * Syncs with the Mac when the phone joins Wi-Fi. The system drops this registration 5 s after it fires,
 * so it is re-armed later and a repeat for the same connection is ignored.
 */
class WifiArrival : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val network = IntentCompat.getParcelableExtra(intent, ConnectivityManager.EXTRA_NETWORK, Network::class.java)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val handle = network?.networkHandle ?: 0
        if (handle != prefs.getLong(KEY_LAST, -1)) {
            prefs.edit().putLong(KEY_LAST, handle).apply()
            log.d { "Wi-Fi joined, syncing with the Mac" }
            MacSyncJob.schedule(context)
        }
        MacSyncJob.scheduleRearm(context)
    }

    companion object {
        private val log = Logger("WifiArrival")
        private const val PREFS = "wifi_arrival"
        private const val KEY_LAST = "last_network"

        fun watch(context: Context) {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                .build()
            runCatching { context.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request, intent(context)) }
                .onFailure { log.w(it) { "cannot watch for Wi-Fi" } }
        }

        fun stop(context: Context) {
            runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(intent(context)) }
        }

        private fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, WifiArrival::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}
