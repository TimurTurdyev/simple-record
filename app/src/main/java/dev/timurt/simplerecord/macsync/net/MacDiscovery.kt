package dev.timurt.simplerecord.macsync.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors

/** Finds Simple Talk on the home network through mDNS (`_simpletalk._tcp`). */
class MacDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()

    /** Macs seen so far; updates while collected. */
    fun macs(): Flow<List<MacEndpoint>> = callbackFlow {
        val found = LinkedHashMap<String, MacEndpoint>()
        val resolving = java.util.Collections.synchronizedList(ArrayList<Any>())
        // Discovery and resolve callbacks arrive on different threads.
        fun update(change: () -> Unit) {
            synchronized(found) {
                change()
                trySend(found.values.toList())
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                log.d { "service found" }
                resolve(info, resolving) { endpoint ->
                    update { if (endpoint == null) found.remove(info.serviceName) else found[info.serviceName] = endpoint }
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                update { found.remove(info.serviceName) }
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                log.w { "discovery failed: $errorCode" }
                close()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        update { }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            if (Build.VERSION.SDK_INT >= 34) {
                resolving.toList().forEach { runCatching { nsd.unregisterServiceInfoCallback(it as NsdManager.ServiceInfoCallback) } }
            }
        }
    }

    /** The paired Mac by its stable id; Macs without an id (older Simple Talk) by service name. */
    suspend fun find(macId: String?, serviceName: String?, timeoutMs: Long = FIND_TIMEOUT_MS): MacEndpoint? {
        val matches = { m: MacEndpoint -> if (macId != null) m.macId == macId else m.serviceName == serviceName }
        // The flow ends early when the system refuses to start discovery; that is "not found", not a crash.
        return withTimeoutOrNull(timeoutMs) { macs().firstOrNull { list -> list.any(matches) }?.first(matches) }
    }

    private fun resolve(info: NsdServiceInfo, handles: MutableList<Any>, onResult: (MacEndpoint?) -> Unit) {
        if (Build.VERSION.SDK_INT >= 34) {
            resolveModern(info, handles, onResult)
        } else {
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    log.w { "resolve failed: $errorCode" }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    onResult(endpoint(info, listOfNotNull(info.host)))
                }
            })
        }
    }

    @RequiresApi(34)
    private fun resolveModern(info: NsdServiceInfo, handles: MutableList<Any>, onResult: (MacEndpoint?) -> Unit) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                log.w { "resolve failed: $errorCode" }
            }

            override fun onServiceUpdated(info: NsdServiceInfo) = onResult(endpoint(info, info.hostAddresses))
            override fun onServiceLost() = onResult(null)
            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        handles += callback
        nsd.registerServiceInfoCallback(info, executor, callback)
    }

    /**
     * Prefers an address in the phone's own Wi-Fi subnet: a Mac running virtual machines or Docker announces their
     * bridges too, and those private addresses are out of the phone's reach. Then IPv4: scoped IPv6 link-local
     * addresses do not survive the trip into a URL.
     */
    private fun endpoint(info: NsdServiceInfo, addresses: List<InetAddress>): MacEndpoint? {
        val subnets = connectivity?.let(LocalAddress::wifi).orEmpty()
        val address = addresses.filter(LocalAddress::isLocal)
            .sortedWith(compareBy({ a -> if (subnets.any { LocalAddress.inSubnet(a, it) }) 0 else 1 }, { if (it is Inet4Address) 0 else 1 }))
            .firstOrNull()
        if (address == null) {
            log.w { "service has no home network address, ignored" }
            return null
        }
        val version = info.attributes["v"]?.toString(Charsets.UTF_8)
        if (version != null && version != PROTOCOL_VERSION) log.w { "protocol version $version, expected $PROTOCOL_VERSION" }
        val name = info.attributes["name"]?.toString(Charsets.UTF_8) ?: info.serviceName
        val id = info.attributes["id"]?.toString(Charsets.UTF_8)
        return MacEndpoint(info.serviceName, id, name, address, info.port)
    }

    private companion object {
        val log = Logger("MacDiscovery")
        const val SERVICE_TYPE = "_simpletalk._tcp"
        const val PROTOCOL_VERSION = "1"
        const val FIND_TIMEOUT_MS = 8_000L
    }
}
