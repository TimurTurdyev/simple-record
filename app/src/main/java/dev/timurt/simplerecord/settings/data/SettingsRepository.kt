package dev.timurt.simplerecord.settings.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.DetectionMode
import dev.timurt.simplerecord.recording.policy.CaptureEngine
import dev.timurt.simplerecord.recording.policy.CapturePrefs
import dev.timurt.simplerecord.recording.policy.CellularSource
import dev.timurt.simplerecord.recording.policy.WifiCallingSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class Settings(
    val detectionMode: DetectionMode = DetectionMode.InCall,
    val folder: Uri? = null,
    val keepWirelessDebugging: Boolean = true,
    val knownNetworksOnly: Boolean = true,
    val knownNetworks: Set<String> = emptySet(),
    val transcribeOnCharging: Boolean = true,
    /** 0 keeps every call. */
    val skipShortCallsSec: Int = 0,
    val skipShortUnknownOnly: Boolean = true,
    val hideSpam: Boolean = true,
    val deleteSpam: Boolean = true,
    val transcribeAfterCall: Boolean = true,
    val afterCallCard: Boolean = true,
    /** The first-run wizard was finished or put off; it is not opened by itself again. */
    val setupSeen: Boolean = false,
    /** The user went through the firmware's autostart screen; nothing can check it. */
    val autostartChecked: Boolean = false,
    /** The hint about the computer version was opened or put away; it does not come back. */
    val desktopHintDone: Boolean = false,
    val playbackSpeed: Float = 1f,
    val skipSilence: Boolean = false,
    /** One notification a day with what is due, at [taskDigestHour]. */
    val taskDigest: Boolean = true,
    val taskDigestHour: Int = 9,
    val capture: CapturePrefs = CapturePrefs(),
    /** Folder where the phone's own dialer keeps call recordings, to import from. */
    val importFolder: Uri? = null,
    /** Folder of the phone's own voice recorder; what lies there comes in as memos. */
    val importMemoFolder: Uri? = null,
    val importAuto: Boolean = true,
    /** Delete an original once its copy is in the library. Off by default: there is no trash in a foreign folder. */
    val importDeleteOriginals: Boolean = false,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    val settings: Flow<Settings> = context.dataStore.data.map { prefs ->
        Settings(
            detectionMode = prefs[KEY_MODE]?.let { runCatching { DetectionMode.valueOf(it) }.getOrNull() }
                ?: DetectionMode.InCall,
            folder = prefs[KEY_FOLDER]?.let(Uri::parse),
            keepWirelessDebugging = prefs[KEY_KEEP_WIRELESS] ?: true,
            knownNetworksOnly = prefs[KEY_KNOWN_ONLY] ?: true,
            knownNetworks = prefs[KEY_KNOWN_NETWORKS].orEmpty(),
            transcribeOnCharging = prefs[KEY_TRANSCRIBE_CHARGING] ?: true,
            skipShortCallsSec = prefs[KEY_SKIP_SHORT] ?: 0,
            skipShortUnknownOnly = prefs[KEY_SKIP_SHORT_UNKNOWN] ?: true,
            hideSpam = prefs[KEY_HIDE_SPAM] ?: true,
            deleteSpam = prefs[KEY_DELETE_SPAM] ?: true,
            transcribeAfterCall = prefs[KEY_TRANSCRIBE_AFTER_CALL] ?: true,
            afterCallCard = prefs[KEY_AFTER_CALL_CARD] ?: true,
            setupSeen = prefs[KEY_SETUP_SEEN] ?: false,
            autostartChecked = prefs[KEY_AUTOSTART_CHECKED] ?: false,
            desktopHintDone = prefs[KEY_DESKTOP_HINT_DONE] ?: false,
            playbackSpeed = prefs[KEY_PLAYBACK_SPEED] ?: 1f,
            skipSilence = prefs[KEY_SKIP_SILENCE] ?: false,
            taskDigest = prefs[KEY_TASK_DIGEST] ?: true,
            taskDigestHour = prefs[KEY_TASK_DIGEST_HOUR] ?: 9,
            capture = CapturePrefs(
                engine = enumOf(prefs[KEY_CAPTURE_ENGINE], CaptureEngine.Direct),
                cellularSource = enumOf(prefs[KEY_CELLULAR_SOURCE], CellularSource.VoiceCall),
                wifiCallingSource = enumOf(prefs[KEY_WIFI_CALLING_SOURCE], WifiCallingSource.VoiceCall),
                recordMessengers = prefs[KEY_RECORD_MESSENGERS] ?: true,
            ),
            importFolder = prefs[KEY_IMPORT_FOLDER]?.let(Uri::parse),
            importMemoFolder = prefs[KEY_IMPORT_MEMO_FOLDER]?.let(Uri::parse),
            importAuto = prefs[KEY_IMPORT_AUTO] ?: true,
            importDeleteOriginals = prefs[KEY_IMPORT_DELETE_ORIGINALS] ?: false,
        )
    }

    private inline fun <reified T : Enum<T>> enumOf(name: String?, default: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default

    suspend fun current(): Settings = settings.first()

    suspend fun setDetectionMode(mode: DetectionMode) {
        context.dataStore.edit { it[KEY_MODE] = mode.name }
        log.d { "detection mode set to $mode" }
    }

    suspend fun setKeepWirelessDebugging(on: Boolean) {
        context.dataStore.edit { it[KEY_KEEP_WIRELESS] = on }
    }

    suspend fun setKnownNetworksOnly(on: Boolean) {
        context.dataStore.edit { it[KEY_KNOWN_ONLY] = on }
    }

    suspend fun setTranscribeOnCharging(on: Boolean) {
        context.dataStore.edit { it[KEY_TRANSCRIBE_CHARGING] = on }
        log.i { "transcribe on charging: $on" }
    }

    suspend fun setSkipShortCalls(seconds: Int) {
        context.dataStore.edit { it[KEY_SKIP_SHORT] = seconds }
        log.i { "short calls under $seconds s are not kept" }
    }

    suspend fun setSkipShortUnknownOnly(on: Boolean) {
        context.dataStore.edit { it[KEY_SKIP_SHORT_UNKNOWN] = on }
    }

    suspend fun setHideSpam(on: Boolean) {
        context.dataStore.edit { it[KEY_HIDE_SPAM] = on }
    }

    suspend fun setDeleteSpam(on: Boolean) {
        context.dataStore.edit { it[KEY_DELETE_SPAM] = on }
        log.i { "delete spam after a week: $on" }
    }

    suspend fun setTranscribeAfterCall(on: Boolean) {
        context.dataStore.edit { it[KEY_TRANSCRIBE_AFTER_CALL] = on }
    }

    suspend fun setAfterCallCard(on: Boolean) {
        context.dataStore.edit { it[KEY_AFTER_CALL_CARD] = on }
    }

    suspend fun setPlayback(speed: Float, skipSilence: Boolean) {
        context.dataStore.edit {
            it[KEY_PLAYBACK_SPEED] = speed
            it[KEY_SKIP_SILENCE] = skipSilence
        }
    }

    suspend fun setTaskDigest(on: Boolean) {
        context.dataStore.edit { it[KEY_TASK_DIGEST] = on }
    }

    suspend fun setTaskDigestHour(hour: Int) {
        context.dataStore.edit { it[KEY_TASK_DIGEST_HOUR] = hour.coerceIn(0, 23) }
    }

    suspend fun setCaptureEngine(engine: CaptureEngine) {
        context.dataStore.edit { it[KEY_CAPTURE_ENGINE] = engine.name }
        log.i { "capture engine: $engine" }
    }

    suspend fun setCellularSource(source: CellularSource) {
        context.dataStore.edit { it[KEY_CELLULAR_SOURCE] = source.name }
        log.i { "cellular source: $source" }
    }

    suspend fun setWifiCallingSource(source: WifiCallingSource) {
        context.dataStore.edit { it[KEY_WIFI_CALLING_SOURCE] = source.name }
        log.i { "wifi calling source: $source" }
    }

    suspend fun setRecordMessengers(on: Boolean) {
        context.dataStore.edit { it[KEY_RECORD_MESSENGERS] = on }
        log.i { "record messengers: $on" }
    }

    /** True only the first time, so "messenger calls need Android 14" is not repeated on every call. */
    suspend fun takeMessengerNotice(): Boolean {
        var first = false
        context.dataStore.edit {
            first = it[KEY_MESSENGER_NOTICE] != true
            it[KEY_MESSENGER_NOTICE] = true
        }
        return first
    }

    suspend fun setImportFolder(uri: Uri?) {
        context.dataStore.edit { if (uri == null) it.remove(KEY_IMPORT_FOLDER) else it[KEY_IMPORT_FOLDER] = uri.toString() }
        log.i { "import folder ${if (uri == null) "cleared" else "set"}" }
    }

    suspend fun setImportMemoFolder(uri: Uri?) {
        context.dataStore.edit { if (uri == null) it.remove(KEY_IMPORT_MEMO_FOLDER) else it[KEY_IMPORT_MEMO_FOLDER] = uri.toString() }
        log.i { "memo import folder ${if (uri == null) "cleared" else "set"}" }
    }

    suspend fun setImportAuto(on: Boolean) {
        context.dataStore.edit { it[KEY_IMPORT_AUTO] = on }
        log.i { "import after every call: $on" }
    }

    suspend fun setImportDeleteOriginals(on: Boolean) {
        context.dataStore.edit { it[KEY_IMPORT_DELETE_ORIGINALS] = on }
        log.i { "delete originals after import: $on" }
    }

    suspend fun setAutostartChecked() {
        context.dataStore.edit { it[KEY_AUTOSTART_CHECKED] = true }
        log.i { "autostart marked as set up" }
    }

    suspend fun setSetupSeen() {
        context.dataStore.edit { it[KEY_SETUP_SEEN] = true }
    }

    suspend fun setDesktopHintDone() {
        context.dataStore.edit { it[KEY_DESKTOP_HINT_DONE] = true }
        log.i { "desktop hint put away" }
    }

    suspend fun addKnownNetwork(ssid: String) {
        var total = 0
        context.dataStore.edit {
            val updated = it[KEY_KNOWN_NETWORKS].orEmpty() + ssid
            it[KEY_KNOWN_NETWORKS] = updated
            total = updated.size
        }
        log.i { "trusted network added, total $total" }
    }

    suspend fun clearKnownNetworks() {
        context.dataStore.edit { it.remove(KEY_KNOWN_NETWORKS) }
    }

    suspend fun resetFolder() {
        context.dataStore.edit { it.remove(KEY_FOLDER) }
        log.d { "recordings folder reset to default" }
    }

    suspend fun setFolder(uri: Uri) {
        context.dataStore.edit { it[KEY_FOLDER] = uri.toString() }
        log.d { "recordings folder set" }
    }

    private companion object {
        val log = Logger("Settings")
        val KEY_MODE = stringPreferencesKey("detection_mode")
        val KEY_FOLDER = stringPreferencesKey("folder")
        val KEY_KEEP_WIRELESS = booleanPreferencesKey("keep_wireless_debugging")
        val KEY_KNOWN_ONLY = booleanPreferencesKey("known_networks_only")
        val KEY_KNOWN_NETWORKS = stringSetPreferencesKey("known_networks")
        val KEY_TRANSCRIBE_CHARGING = booleanPreferencesKey("transcribe_on_charging")
        val KEY_SKIP_SHORT = intPreferencesKey("skip_short_calls_sec")
        val KEY_SKIP_SHORT_UNKNOWN = booleanPreferencesKey("skip_short_unknown_only")
        val KEY_HIDE_SPAM = booleanPreferencesKey("hide_spam")
        val KEY_DELETE_SPAM = booleanPreferencesKey("delete_spam")
        val KEY_TRANSCRIBE_AFTER_CALL = booleanPreferencesKey("transcribe_after_call")
        val KEY_AFTER_CALL_CARD = booleanPreferencesKey("after_call_card")
        val KEY_SETUP_SEEN = booleanPreferencesKey("setup_seen")
        val KEY_AUTOSTART_CHECKED = booleanPreferencesKey("autostart_checked")
        val KEY_DESKTOP_HINT_DONE = booleanPreferencesKey("desktop_hint_done")
        val KEY_IMPORT_FOLDER = stringPreferencesKey("import_folder")
        val KEY_IMPORT_MEMO_FOLDER = stringPreferencesKey("import_memo_folder")
        val KEY_IMPORT_AUTO = booleanPreferencesKey("import_auto")
        val KEY_IMPORT_DELETE_ORIGINALS = booleanPreferencesKey("import_delete_originals")
        val KEY_PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val KEY_SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val KEY_TASK_DIGEST = booleanPreferencesKey("task_digest")
        val KEY_TASK_DIGEST_HOUR = intPreferencesKey("task_digest_hour")
        val KEY_CAPTURE_ENGINE = stringPreferencesKey("capture_engine")
        val KEY_CELLULAR_SOURCE = stringPreferencesKey("cellular_source")
        val KEY_WIFI_CALLING_SOURCE = stringPreferencesKey("wifi_calling_source")
        val KEY_RECORD_MESSENGERS = booleanPreferencesKey("record_messengers")
        val KEY_MESSENGER_NOTICE = booleanPreferencesKey("messenger_notice_shown")
    }
}
