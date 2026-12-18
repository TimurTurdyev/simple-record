package dev.timurt.simplerecord.macsync.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/** The paired Mac and how the last sync went. */
data class MacLink(
    val macId: String?,
    val macName: String,
    val serviceName: String,
    val enabled: Boolean,
    /** The Mac rejected the token: it was revoked there and a new pairing is needed. */
    val revoked: Boolean,
    val lastSyncAt: Long,
    val lastSent: Int,
    val lastError: SyncError?,
)

enum class SyncError { MacNotFound, Network, Conflict }

private val Context.macStore by preferencesDataStore(name = "mac_sync")

class MacLinkStore(private val context: Context) {
    val link: Flow<MacLink?> = context.macStore.data.map { p ->
        val mac = p[MAC] ?: return@map null
        MacLink(
            macId = p[ID],
            macName = mac,
            serviceName = p[SERVICE].orEmpty(),
            enabled = p[ENABLED] ?: true,
            revoked = p[REVOKED] ?: false,
            lastSyncAt = p[LAST_SYNC] ?: 0,
            lastSent = p[LAST_SENT] ?: 0,
            lastError = p[LAST_ERROR]?.let { runCatching { SyncError.valueOf(it) }.getOrNull() },
        )
    }

    suspend fun current(): MacLink? = link.first()

    suspend fun token(): String? = context.macStore.data.first()[TOKEN]?.let(TokenVault::open)

    suspend fun save(macId: String?, macName: String, serviceName: String, token: String) {
        val sealed = TokenVault.seal(token)
        context.macStore.edit {
            it.clear()
            it[MAC] = macName
            it[SERVICE] = serviceName
            macId?.let { id -> it[ID] = id }
            it[TOKEN] = sealed
        }
    }

    /** Where the Mac answered last, "host:port"; tried when mDNS finds nothing. Pairing again forgets it. */
    suspend fun lastAddress(): String? = context.macStore.data.first()[ADDRESS]

    /** Where the Mac answered in the Wi-Fi subnet [subnet]: home and office each keep their own. */
    suspend fun addressIn(subnet: String): String? =
        context.macStore.data.first()[ADDRESSES]?.let { runCatching { JSONObject(it).optString(subnet) }.getOrNull() }?.ifEmpty { null }

    suspend fun saveAddress(hostPort: String, subnet: String?) {
        context.macStore.edit {
            if (it[ADDRESS] != hostPort) it[ADDRESS] = hostPort
            if (subnet != null) {
                val all = it[ADDRESSES]?.let { json -> runCatching { JSONObject(json) }.getOrNull() } ?: JSONObject()
                if (all.optString(subnet) != hostPort) it[ADDRESSES] = all.put(subnet, hostPort).toString()
            }
        }
    }

    suspend fun setEnabled(on: Boolean) {
        context.macStore.edit { it[ENABLED] = on }
    }

    suspend fun markRevoked() {
        context.macStore.edit { it[REVOKED] = true }
    }

    suspend fun recordSync(sent: Int, error: SyncError?) {
        context.macStore.edit {
            it[LAST_SYNC] = System.currentTimeMillis()
            it[LAST_SENT] = sent
            if (error == null) it.remove(LAST_ERROR) else it[LAST_ERROR] = error.name
        }
    }

    suspend fun forget() {
        context.macStore.edit { it.clear() }
    }

    private companion object {
        val ID = stringPreferencesKey("mac_id")
        val MAC = stringPreferencesKey("mac_name")
        val SERVICE = stringPreferencesKey("service_name")
        val TOKEN = stringPreferencesKey("token")
        val ENABLED = booleanPreferencesKey("enabled")
        val REVOKED = booleanPreferencesKey("revoked")
        val LAST_SYNC = longPreferencesKey("last_sync")
        val LAST_SENT = intPreferencesKey("last_sent")
        val LAST_ERROR = stringPreferencesKey("last_error")
        val ADDRESS = stringPreferencesKey("last_address")
        val ADDRESSES = stringPreferencesKey("addresses")
    }
}
