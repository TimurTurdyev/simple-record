package dev.timurt.simplerecord.macsync

import android.net.NetworkCapabilities
import android.net.ConnectivityManager
import org.json.JSONArray
import dev.timurt.simplerecord.macsync.net.LocalAddress
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.core.text.hex
import android.content.Context
import android.net.LinkAddress
import android.net.Network
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.library.data.Recording
import dev.timurt.simplerecord.library.data.RecordingsRepository
import dev.timurt.simplerecord.macsync.data.MacLink
import dev.timurt.simplerecord.macsync.data.MacLinkStore
import dev.timurt.simplerecord.macsync.data.SyncError
import dev.timurt.simplerecord.macsync.net.MacClient
import dev.timurt.simplerecord.macsync.net.MacDiscovery
import dev.timurt.simplerecord.macsync.net.MacEndpoint
import dev.timurt.simplerecord.macsync.run.MacSyncJob
import dev.timurt.simplerecord.macsync.run.WifiArrival
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Sends finished recordings to Simple Talk on the user's Mac and fetches its transcripts. */
class MacSync(
    private val context: Context,
    private val recordings: RecordingsRepository,
    private val dispatchers: AppDispatchers,
    private val recordingActive: () -> Boolean,
    /** What the Mac should know about each call besides its audio, by the first part's file name. */
    private val describe: suspend (List<CallEntry>) -> Map<String, CallMeta> = { emptyMap() },
    /** The user's word list with deletions, and what to do with the Mac's merged list; JSON in the shared format. */
    private val words: suspend () -> JSONArray = { JSONArray() },
    private val onWords: suspend (JSONArray) -> Unit = {},
    private val promises: PromiseBook? = null,
    /** The Mac's own records, meetings and calls made on the Mac, to show on the phone. */
    val records: MacRecords? = null,
    private val deletions: DeletionBook? = null,
    private val topics: TopicBook? = null,
    private val notes: NoteBook? = null,
) {
    /** A record put on a topic, or off any, on the phone; by the key its tasks use. */
    data class RecordTopicOp(val key: String, val topic: String?, val updatedMs: Long)

    /** Which topic the Mac has a record on and which it proposes, as pulled with the record. */
    data class RecordTopicState(val key: String, val topic: String?, val suggested: String?, val updatedMs: Long)

    /** Where the phone keeps topics: what changed here goes to the Mac, the Mac's changes are folded in. */
    interface TopicBook {
        suspend fun pulledUntil(): Long
        suspend fun setPulledUntil(macMs: Long)
        suspend fun pendingTopics(): List<Topic>
        suspend fun topicSent(topic: Topic)
        suspend fun take(topics: List<Topic>)
        suspend fun pendingRecords(): List<RecordTopicOp>
        suspend fun recordSent(op: RecordTopicOp, macTopic: String?)
        suspend fun takeRecords(states: List<RecordTopicState>)
    }

    /** A call deleted or brought back on the phone, for the Mac to do the same; by the call's file name. */
    data class RecordOp(val file: String, val deleted: Boolean, val updatedMs: Long)

    /** Where the phone keeps its trash: what goes to the Mac, and what to do about the Mac's own deletions. */
    /** The user's own tasks: the phone's changes go to the Mac whole, the Mac's merge comes back and is folded in. */
    interface NoteBook {
        suspend fun notesPulledUntil(): Long
        suspend fun setNotesPulledUntil(macMs: Long)
        /** Own tasks changed here that the Mac has not taken yet, in the shared JSON. */
        suspend fun pendingNotes(): List<JSONObject>
        suspend fun takeNote(json: JSONObject)
    }

    interface DeletionBook {
        suspend fun pending(): List<RecordOp>
        suspend fun sent(op: RecordOp)
        suspend fun take(changes: MacRecords.Changes)
    }

    /** Where the phone keeps the Mac's promises and the ticks made here. */
    interface PromiseBook {
        /** The Mac's clock at the last pull; 0 for everything. */
        suspend fun pulledUntil(): Long
        suspend fun setPulledUntil(macMs: Long)
        /** All promises of one record: they replace what the phone had for it. */
        suspend fun take(record: PromiseRecord)
        suspend fun pending(): List<PromiseTick>
        suspend fun sent(tick: PromiseTick)
        /** After a pull of everything: the Mac's tasks of records not among [records] are gone on the Mac. */
        suspend fun keepOnly(records: Set<String>)
    }

    /** A call as the phone knows it: [contact] from the address book, [title] given by the user, [marks] with notes. */
    /** [parties] above 1: a second call or a conference in one recording, so the other channel holds several people. */
    /** [task]: the recording is a voice note of this task, not a conversation. */
    data class CallMeta(val contact: String?, val title: String?, val marks: List<Mark>, val parties: Int? = null, val task: String? = null)

    // Hash of the last description each file got, so a pass sends only what changed.
    private val sentMeta = context.getSharedPreferences("mac_meta", Context.MODE_PRIVATE)
    val store = MacLinkStore(context)
    val discovery = MacDiscovery(context)
    private val transcriptCache = File(context.cacheDir, "mac-transcripts")
    private val recordCache = File(context.cacheDir, "mac-records")
    @Volatile private var lastEndpoint: MacEndpoint? = null

    /** What a pass is doing right now, for the screen; the outcome of the last pass is in [store]. */
    sealed interface Progress {
        data object Idle : Progress
        /** A pass is scheduled and waits for Wi-Fi. */
        data object WaitingForWifi : Progress
        data object Searching : Progress
        data class Checking(val done: Int, val total: Int) : Progress
        data class Sending(val index: Int, val total: Int, val fraction: Float) : Progress
    }

    private val _progress = MutableStateFlow<Progress>(Progress.Idle)
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val _textModel = MutableStateFlow<Boolean?>(null)
    /** Whether the Mac can write summaries and read suggestions again, as of the last sync; null until known. */
    val textModel: StateFlow<Boolean?> = _textModel.asStateFlow()

    sealed interface PairOutcome {
        data object Paired : PairOutcome
        data object WrongCode : PairOutcome
        data object Failed : PairOutcome
    }

    suspend fun pair(endpoint: MacEndpoint, code: String): PairOutcome = withContext(dispatchers.io) {
        try {
            when (val r = MacClient(endpoint).pair(code, deviceName())) {
                is MacClient.PairResult.Paired -> {
                    store.save(r.macId, r.macName, endpoint.serviceName, r.token)
                    sentMeta.edit().clear().apply()
                    lastEndpoint = endpoint
                    log.i { "paired with a Mac" }
                    MacSyncJob.schedule(context)
                    WifiArrival.watch(context)
                    PairOutcome.Paired
                }
                MacClient.PairResult.WrongCode -> PairOutcome.WrongCode
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "pairing failed" }
            PairOutcome.Failed
        }
    }

    /** Tells the Mac too when it is around; the phone forgets it either way. */
    suspend fun unpair() {
        withContext(dispatchers.io) {
            val link = store.current()
            val token = store.token()
            if (link != null && token != null && !link.revoked) {
                runCatching {
                    val endpoint = lastEndpoint ?: locate(link, UNPAIR_FIND_MS)
                    endpoint?.let { MacClient(it).unpair(token) }
                }.onFailure { log.w(it) { "Mac not told about unpairing" } }
            }
        }
        store.forget()
        sentMeta.edit().clear().apply()
        lastEndpoint = null
        transcriptCache.deleteRecursively()
        recordCache.deleteRecursively()
        records?.clear()
        MacSyncJob.cancel(context)
        WifiArrival.stop(context)
        log.i { "Mac forgotten" }
    }

    suspend fun setEnabled(on: Boolean) {
        store.setEnabled(on)
        if (on) {
            MacSyncJob.schedule(context)
            WifiArrival.watch(context)
        } else {
            MacSyncJob.cancel(context)
            WifiArrival.stop(context)
        }
    }

    /**
     * Simple Talk also pulls recordings over USB by itself, where the switch does not reach. While a paired phone keeps
     * sending off, a file in the app's own folder, which adb can read, tells the Mac to leave its recordings alone.
     */
    suspend fun keepCableMark() {
        store.link.map { it != null && !it.enabled }.distinctUntilChanged().collect { off ->
            withContext(dispatchers.io) {
                val file = File(context.getExternalFilesDir(null) ?: return@withContext, CABLE_OFF)
                runCatching { if (off) file.createNewFile() else file.delete() }.onFailure { log.w(it) { "cable mark not changed" } }
            }
        }
    }

    /**
     * The paired Mac: by mDNS, or else where it answered last, or else by asking the hosts of this Wi-Fi network.
     * A phone sometimes stops hearing mDNS answers for hours though the Mac is there; an address is used only if it
     * is in the home network and the Mac there takes the token. A quick look, [timeoutMs], does not ask the network.
     */
    private suspend fun locate(link: MacLink, timeoutMs: Long? = null): MacEndpoint? {
        val own = context.getSystemService(ConnectivityManager::class.java)?.let(LocalAddress::wifi)?.firstOrNull { it.address is Inet4Address }
        val subnet = own?.let(LocalAddress::subnet)
        val found = if (timeoutMs == null) discovery.find(link.macId, link.serviceName) else discovery.find(link.macId, link.serviceName, timeoutMs)
        if (found != null) {
            store.saveAddress("${found.address.hostAddress}:${found.port}", subnet)
            return found
        }
        val token = store.token() ?: return null
        // The address of this Wi-Fi network first: the last one may belong to the office while the phone is at home.
        val tried = listOfNotNull(subnet?.let { store.addressIn(it) }, store.lastAddress()).distinct()
        for (hostPort in tried) {
            val (host, port) = hostPort.split(':', limit = 2).takeIf { it.size == 2 } ?: continue
            val address = runCatching { InetAddress.getByName(host) }.getOrNull()?.takeIf(LocalAddress::isLocal) ?: continue
            val endpoint = MacEndpoint(link.serviceName, link.macId, link.macName, address, port.toIntOrNull() ?: continue)
            if (runCatching { MacClient(endpoint).status(token) }.getOrDefault(false)) {
                log.i { "Mac reached at a known address, mDNS did not answer" }
                store.saveAddress(hostPort, subnet)
                return endpoint
            }
        }
        if (timeoutMs != null || own == null || subnet == null || link.macId == null || !LocalAddress.isLocal(own.address)) return null
        return probe(link, own, subnet, token)
    }

    private val probing = Mutex()
    // Guarded by [probing]: screens that look for the Mac one after another do not each ask the whole network again.
    private var lastProbe: Probe? = null

    private class Probe(val subnet: String, val atMs: Long, val endpoint: MacEndpoint?)

    /** The paired Mac among the hosts of the network of [own], known by the id it tells anyone at its fixed port. */
    private suspend fun probe(link: MacLink, own: LinkAddress, subnet: String, token: String): MacEndpoint? {
        probing.withLock {
            lastProbe?.takeIf { it.subnet == subnet && SystemClock.elapsedRealtime() - it.atMs < PROBE_AGAIN_MS }?.let { return it.endpoint }
            val started = SystemClock.elapsedRealtime()
            val found = askAround(link, LocalAddress.neighbours(own))?.takeIf { runCatching { MacClient(it).status(token) }.getOrDefault(false) }
            lastProbe = Probe(subnet, SystemClock.elapsedRealtime(), found)
            val took = SystemClock.elapsedRealtime() - started
            if (found == null) {
                log.i { "no host of the network is the Mac, $took ms" }
                return null
            }
            log.i { "Mac found by asking the network, $took ms" }
            store.saveAddress("${found.address.hostAddress}:${found.port}", subnet)
            return found
        }
    }

    private suspend fun askAround(link: MacLink, hosts: List<InetAddress>): MacEndpoint? = coroutineScope {
        val found = CompletableDeferred<MacEndpoint?>()
        val asks = hosts.map { host ->
            launch(probeDispatcher) {
                val endpoint = MacEndpoint(link.serviceName, link.macId, link.macName, host, MAC_PORT)
                if (runCatching { MacClient(endpoint).hello() }.getOrNull() == link.macId) found.complete(endpoint)
            }
        }
        launch {
            asks.joinAll()
            found.complete(null)
        }
        found.await().also { coroutineContext.cancelChildren() }
    }

    // Past the IO limit of its own: a probe waits on dozens of hosts at once and must not hold up the app's other IO.
    private val probeDispatcher = dispatchers.io.limitedParallelism(PROBE_PARALLEL)

    /** Asks for a pass as soon as the phone is on Wi-Fi and keeps watching for Wi-Fi to come back. */
    suspend fun syncSoon() {
        val link = store.current() ?: return
        if (link.enabled && !link.revoked) {
            if (_progress.value == Progress.Idle) _progress.value = Progress.WaitingForWifi
            MacSyncJob.schedule(context)
            WifiArrival.watch(context)
        }
    }

    enum class Outcome { Done, Retry }

    /**
     * Sends recent recordings the Mac does not have yet. HEAD first, so a pass with nothing new
     * costs one small request per file.
     */
    suspend fun sync(network: Network?, shouldStop: () -> Boolean): Outcome {
        // The one-off and the periodic job may start together.
        if (!syncing.tryLock()) return Outcome.Done
        return try {
            syncLocked(network, shouldStop)
        } finally {
            _progress.value = Progress.Idle
            syncing.unlock()
        }
    }

    private val syncing = Mutex()

    private suspend fun syncLocked(network: Network?, shouldStop: () -> Boolean): Outcome = withContext(dispatchers.io) {
        val link = store.current() ?: return@withContext Outcome.Done
        if (!link.enabled || link.revoked) return@withContext Outcome.Done
        // In a custom folder the file of an ongoing call is already visible but not finished.
        if (recordingActive()) return@withContext Outcome.Retry
        val token = store.token() ?: run {
            store.markRevoked()
            return@withContext Outcome.Done
        }
        _progress.value = Progress.Searching
        val endpoint = locate(link) ?: run {
            log.i { "Mac not found in the network" }
            store.recordSync(0, SyncError.MacNotFound)
            return@withContext Outcome.Done
        }
        lastEndpoint = endpoint
        val client = MacClient(endpoint, network)
        var sent = 0
        var error: SyncError? = null
        try {
            client.textModel(token)?.let { _textModel.value = it }
            // First what the Mac lacks, then send it: the screen can say "2 of 3" from the start.
            val recent = recordings.list().take(RECENT_FILES)
            val missing = ArrayList<Recording>()
            for ((i, rec) in recent.withIndex()) {
                if (shouldStop() || recordingActive()) return@withContext Outcome.Retry
                _progress.value = Progress.Checking(i, recent.size)
                val remote = client.remoteSize(token, rec.fileName)
                if (remote == null) {
                    missing += rec
                } else if (remote >= 0 && remote != rec.sizeBytes) {
                    // The Mac answers 409 to a second PUT with another size, so this is reported, not retried.
                    log.w { "Mac has a different size for one file" }
                    error = SyncError.Conflict
                }
            }
            // The Mac must know a voice note before the file comes, or it reads it as a conversation.
            if (missing.isNotEmpty()) runCatching { sendMeta(client, token, missing, onlyNotes = true) }.onFailure { log.w(it) { "voice notes not described" } }
            if (missing.isNotEmpty()) client.syncMark(token, "begin", JSONObject().put("files", missing.size).put("bytes", missing.sumOf { it.sizeBytes }))
            for ((i, rec) in missing.withIndex()) {
                if (shouldStop() || recordingActive()) {
                    client.syncMark(token, "end", JSONObject().put("sent", sent).put("failed", 0))
                    return@withContext Outcome.Retry
                }
                when (send(client, token, rec) { _progress.value = Progress.Sending(i + 1, missing.size, it) }) {
                    MacClient.PutResult.Accepted -> sent++
                    MacClient.PutResult.AlreadyThere -> Unit
                    MacClient.PutResult.Conflict -> error = SyncError.Conflict
                    MacClient.PutResult.ChecksumMismatch -> {
                        log.w { "checksum mismatch, will retry later" }
                        error = SyncError.Network
                    }
                }
            }
            if (missing.isNotEmpty()) client.syncMark(token, "end", JSONObject().put("sent", sent).put("failed", missing.size - sent))
            sendMeta(client, token, recent)
            syncWords(client, token)
            promises?.let { syncPromises(client, token, it) }
            records?.let { syncRecords(client, token, it) }
            topics?.let { syncTopics(client, token, it) }
            notes?.let { syncNotes(client, token, it) }
        } catch (e: MacClient.Unauthorized) {
            log.w { "Mac rejected the token" }
            store.markRevoked()
            return@withContext Outcome.Done
        } catch (e: IOException) {
            log.w(e) { "sync interrupted" }
            store.recordSync(sent, SyncError.Network)
            return@withContext Outcome.Retry
        }
        log.i { "sync done, $sent file(s) sent" }
        store.recordSync(sent, error)
        Outcome.Done
    }

    sealed interface SendOutcome {
        /** [sent] went over now, [already] were on the Mac with the same size. */
        data class Done(val sent: Int, val already: Int, val failed: Int) : SendOutcome
        data object NotPaired : SendOutcome
        data object MacNotFound : SendOutcome
        data object Busy : SendOutcome
    }

    /**
     * Sends the chosen recordings now, whatever their age; files the Mac already has are not uploaded again,
     * but the Mac takes them back if they were removed there or failed to transcribe.
     */
    suspend fun sendNow(files: List<Recording>): SendOutcome = withContext(dispatchers.io) {
        val link = store.current()?.takeIf { !it.revoked } ?: return@withContext SendOutcome.NotPaired
        val token = store.token() ?: return@withContext SendOutcome.NotPaired
        if (recordingActive()) return@withContext SendOutcome.Busy
        syncing.withLock {
            try {
                _progress.value = Progress.Searching
                sendLocked(link, token, files)
            } finally {
                _progress.value = Progress.Idle
            }
        }
    }

    private suspend fun sendLocked(link: MacLink, token: String, files: List<Recording>): SendOutcome {
        val endpoint = lastEndpoint ?: locate(link)?.also { lastEndpoint = it }
            ?: return SendOutcome.MacNotFound
        val client = MacClient(endpoint, null)
        var sent = 0
        var already = 0
        var failed = 0
        val onMac = mutableListOf<Pair<Recording, Boolean>>()
        client.syncMark(token, "begin", JSONObject().put("files", files.size).put("bytes", files.sumOf { it.sizeBytes }))
        for ((i, rec) in files.withIndex()) {
            try {
                _progress.value = Progress.Sending(i + 1, files.size, 0f)
                if (client.remoteSize(token, rec.fileName) != null) {
                    onMac += rec to false
                    continue
                }
                when (send(client, token, rec) { _progress.value = Progress.Sending(i + 1, files.size, it) }) {
                    MacClient.PutResult.Accepted -> { sent++; onMac += rec to true }
                    MacClient.PutResult.AlreadyThere -> onMac += rec to false
                    MacClient.PutResult.Conflict, MacClient.PutResult.ChecksumMismatch -> failed++
                }
            } catch (e: MacClient.Unauthorized) {
                store.markRevoked()
                return SendOutcome.NotPaired
            } catch (e: IOException) {
                log.w(e) { "manual send failed" }
                lastEndpoint = null
                failed++
            }
        }
        // After all uploads: the Mac joins the parts of a call it has at that moment.
        for ((rec, uploaded) in onMac) {
            val taken = try {
                client.again(token, rec.fileName)
            } catch (e: MacClient.Unauthorized) {
                store.markRevoked()
                return SendOutcome.NotPaired
            } catch (e: IOException) {
                log.w(e) { "send again failed" }
                false
            }
            if (!uploaded) {
                if (taken) sent++ else already++
            }
        }
        client.syncMark(token, "end", JSONObject().put("sent", sent).put("failed", failed))
        runCatching { sendMeta(client, token, files) }.onFailure { log.w(it) { "descriptions not sent" } }
        log.i { "manual send: $sent sent, $already already there, $failed failed" }
        if (sent > 0) store.recordSync(sent, null)
        return SendOutcome.Done(sent, already, failed)
    }

    /** Contact names, titles and notes for the calls of [files]; a Mac without the method is left alone. */
    /** Ticks made here go first, then the records whose promises changed on the Mac. A Mac without the list is skipped. */
    private suspend fun syncPromises(client: MacClient, token: String, book: PromiseBook) {
        runCatching {
            book.pending().forEach { t -> if (client.setPromise(token, t)) book.sent(t) }
            val since = book.pulledUntil()
            val (list, now) = client.promises(token, since) ?: return
            val records = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(PromiseRecord::parse) }
            records.forEach { book.take(it) }
            // A pull of everything lists only records with promises; the rest have none on the Mac any more.
            if (since == 0L) book.keepOnly(records.map { it.record }.toSet())
            if (now > 0) book.setPulledUntil(now)
            if (records.isNotEmpty()) log.i { "promises of ${records.size} record(s) taken" }
        }.onFailure { if (it is MacClient.Unauthorized) throw it else log.w(it) { "promises not synced" } }
    }

    /** The Mac's changes first, for the ids of the phone's calls; then the phone's deletions go out. */
    private suspend fun syncRecords(client: MacClient, token: String, book: MacRecords) {
        runCatching {
            // The first full list also carries everything in the Mac's trash, deleted before the phone knew about
            // deleting together; it is taken as the state of things, not as deletions to repeat here.
            val first = !book.pulled()
            val (list, now) = client.records(token, book.since()) ?: return
            val changes = book.take(list, now)
            if (list.length() > 0) log.i { "${list.length()} Mac record change(s) taken" }
            topics?.takeRecords(
                (0 until list.length()).mapNotNull { i ->
                    val o = list.optJSONObject(i) ?: return@mapNotNull null
                    val r = MacRecord.parse(o) ?: return@mapNotNull null
                    val key = r.file?.takeIf { it.isNotBlank() } ?: (Task.MEETING + r.id)
                    RecordTopicState(key, o.optString("topic").takeIf { it.isNotBlank() }, o.optString("topic_suggested").takeIf { it.isNotBlank() }, r.updatedMs)
                },
            )
            val trash = deletions ?: return
            trash.take(if (first) MacRecords.Changes.NONE else changes)
            for (op in trash.pending()) {
                val id = book.idOf(op.file)
                if (id == null) {
                    // The Mac may not have made its record of a fresh file yet; after a week it never will.
                    if (System.currentTimeMillis() - op.updatedMs > OP_KEEP_MS) trash.sent(op)
                    continue
                }
                if (client.setRecordDeleted(token, id, op.deleted, op.updatedMs)) trash.sent(op)
            }
        }.onFailure { if (it is MacClient.Unauthorized) throw it else log.w(it) { "Mac records not synced" } }
    }

    /**
     * The phone's living topics go first, so the Mac knows a new one before a record is put on it; then the
     * placements; then the deleted topics, so a topic merged here goes only after its records have moved.
     * Last the Mac's topics come in. A Mac without topics is skipped.
     */
    private suspend fun syncTopics(client: MacClient, token: String, book: TopicBook) {
        runCatching {
            val (gone, living) = book.pendingTopics().partition { it.deleted }
            for (t in living) if (client.putTopic(token, t.toJson())) book.topicSent(t)
            for (op in book.pendingRecords()) {
                val id = if (op.key.startsWith(Task.MEETING)) op.key.removePrefix(Task.MEETING) else records?.idOf(op.key)
                if (id == null) {
                    // The Mac may not have made its record of a fresh file yet; after a week it never will.
                    if (System.currentTimeMillis() - op.updatedMs > OP_KEEP_MS) book.recordSent(op, op.topic)
                    continue
                }
                client.setRecordTopic(token, id, op.topic, op.updatedMs)?.let { book.recordSent(op, it.topic) }
            }
            for (t in gone) if (client.putTopic(token, t.toJson())) book.topicSent(t)
            val (list, now) = client.topics(token, book.pulledUntil()) ?: return
            val topics = Topic.parseAll(list)
            book.take(topics)
            if (now > 0) book.setPulledUntil(now)
            if (topics.isNotEmpty()) log.i { "${topics.size} topic change(s) taken" }
        }.onFailure { if (it is MacClient.Unauthorized) throw it else log.w(it) { "topics not synced" } }
    }

    /** What changed here goes first, the Mac answers with its merge; then whatever changed on the Mac comes. */
    private suspend fun syncNotes(client: MacClient, token: String, book: NoteBook) {
        runCatching {
            val out = book.pendingNotes()
            for (n in out) client.putTask(token, n)?.let { book.takeNote(it) }
            val (list, now) = client.tasks(token, book.notesPulledUntil()) ?: return
            for (i in 0 until list.length()) book.takeNote(list.getJSONObject(i))
            if (now > 0) book.setNotesPulledUntil(now)
            if (out.isNotEmpty() || list.length() > 0) log.i { "own tasks: ${out.size} sent, ${list.length()} taken" }
        }.onFailure { if (it is MacClient.Unauthorized) throw it else log.w(it) { "own tasks not synced" } }
    }

    /** Both devices keep the whole list; the Mac merges what the phone sends and answers with the result. */
    private suspend fun syncWords(client: MacClient, token: String) {
        val merged = runCatching { client.dictionary(token, words()) }.onFailure { log.w(it) { "dictionary not synced" } }.getOrNull() ?: return
        onWords(merged)
        log.i { "dictionary synced, ${merged.length()} word(s)" }
    }

    private suspend fun sendMeta(client: MacClient, token: String, files: List<Recording>, onlyNotes: Boolean = false) {
        val calls = CallEntry.from(files)
        val metas = describe(calls)
        var sent = 0
        for (call in calls) {
            val meta = metas[call.transcriptKey] ?: continue
            if (onlyNotes && meta.task == null) continue
            val body = JSONObject()
                .put("contact", meta.contact ?: JSONObject.NULL)
                .put("title", meta.title ?: JSONObject.NULL)
                .put("parties", meta.parties ?: 1)
                .put(
                    "notes",
                    JSONArray(
                        meta.marks.map {
                            JSONObject().put("id", it.id).put("at_ms", it.atMs).put("text", it.note ?: "").put("kind", it.kind)
                                .put("created_ms", it.createdMs).put("updated_ms", it.updatedMs).put("deleted", it.deleted)
                        },
                    ),
                )
                // For a Mac that reads only the old field; it takes "notes" when they are there.
                .put("marks", JSONArray(meta.marks.filter { !it.deleted }.map { JSONObject().put("at_ms", it.atMs).put("note", it.note ?: JSONObject.NULL) }))
                .apply { meta.task?.let { put("task", it.removePrefix(Task.OWN)) } }
            val hash = MessageDigest.getInstance("SHA-256").apply { update(body.toString().toByteArray()) }.hex()
            if (sentMeta.getString(call.transcriptKey, null) == hash) continue
            when (client.putMeta(token, call.transcriptKey, body.put("updated_ms", System.currentTimeMillis()))) {
                200, 201, 204 -> {
                    sentMeta.edit().putString(call.transcriptKey, hash).apply()
                    sent++
                }
                // An older Mac: no point asking for the other calls.
                404 -> if (sent == 0) return
            }
        }
        if (sent > 0) log.i { "sent $sent description(s)" }
    }

    private fun send(client: MacClient, token: String, rec: Recording, onProgress: (Float) -> Unit = {}): MacClient.PutResult {
        // Size and hash from the bytes themselves: the listed size may lag behind the file.
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        context.contentResolver.openInputStream(rec.uri)!!.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                size += n
            }
        }
        val sha = digest.hex()
        onProgress(0f)
        return client.put(token, rec.fileName, size, sha) {
            Counting(context.contentResolver.openInputStream(rec.uri)!!) { read -> onProgress((read.toFloat() / size).coerceIn(0f, 1f)) }
        }
    }

    enum class Reach { Online, NotFound, NoWifi, Revoked }

    /** Checks that the Mac is in the network and still accepts this phone. */
    /** Without Wi-Fi discovery only waits out its timeout. */
    private fun onWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    suspend fun check(): Reach = withContext(dispatchers.io) {
        val link = store.current() ?: return@withContext Reach.NotFound
        if (link.revoked) return@withContext Reach.Revoked
        val token = store.token() ?: return@withContext Reach.Revoked
        if (!onWifi()) return@withContext Reach.NoWifi
        val endpoint = locate(link) ?: return@withContext Reach.NotFound
        lastEndpoint = endpoint
        try {
            if (MacClient(endpoint).status(token)) Reach.Online else Reach.NotFound
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            Reach.Revoked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Reach.NotFound
        }
    }

    sealed interface MacTranscript {
        data class Ready(val transcript: RemoteTranscript) : MacTranscript
        data object Pending : MacTranscript
        data object Empty : MacTranscript
        data object NotSent : MacTranscript
        data object Unavailable : MacTranscript
    }

    /** Transcript made on the Mac; cached once ready, since the Mac is often not around. */
    /**
     * Tells a Mac in the same network that a call started or ended, so it can show what it knows about the person.
     * Only the number and times go, never sound; an absent or silent Mac is skipped without retrying.
     */
    suspend fun callEvent(path: String, body: JSONObject): Boolean = withContext(dispatchers.io) {
        val link = store.current()?.takeIf { !it.revoked } ?: return@withContext false
        val token = store.token() ?: return@withContext false
        val endpoint = lastEndpoint ?: locate(link, EVENT_FIND_MS)?.also { lastEndpoint = it } ?: return@withContext false
        try {
            MacClient(endpoint).event(token, path, body) in 200..299
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.d { "call event not delivered: ${e.message}" }
            lastEndpoint = null
            false
        }
    }

    sealed interface Ask {
        data class Answer(val text: String, val sources: List<AskSource>) : Ask
        /** The Mac's assistant is switched off. */
        data object Off : Ask
        /** No Mac in the network, or it did not answer. */
        data object Unavailable : Ask
    }

    /** Asks the Mac about past calls and meetings; waits for a slow answer up to a minute. */
    suspend fun ask(question: String): Ask = withContext(dispatchers.io) {
        val link = store.current()?.takeIf { !it.revoked } ?: return@withContext Ask.Unavailable
        val token = store.token() ?: return@withContext Ask.Unavailable
        val endpoint = lastEndpoint ?: locate(link)?.also { lastEndpoint = it } ?: return@withContext Ask.Unavailable
        try {
            val client = MacClient(endpoint)
            var (code, body) = client.ask(token, question)
            if (code == 202) {
                val id = JSONObject(body).getString("id")
                val until = System.currentTimeMillis() + ASK_WAIT_MS
                while (code == 202 && System.currentTimeMillis() < until) {
                    delay(ASK_POLL_MS)
                    val r = client.askResult(token, id)
                    code = r.first
                    body = r.second
                }
            }
            when (code) {
                200 -> AskSource.parseAnswer(body) ?: Ask.Unavailable
                503 -> Ask.Off
                else -> Ask.Unavailable
            }
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            Ask.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "question not answered" }
            lastEndpoint = null
            Ask.Unavailable
        }
    }

    /** What the Mac made of a call: summary, promises with dates, notes it filled in. Null when there is nothing (yet). */
    /** A Mac record with its text; the copy from last time when the Mac is not around, null when there is none. */
    suspend fun record(id: String): MacRecordDetail? = withContext(dispatchers.io) {
        val cached = File(recordCache, "$id.json")
        val fresh = withMac("record") { client, token -> client.record(token, id) }
        if (fresh != null) {
            recordCache.mkdirs()
            cached.writeText(fresh)
        }
        (fresh ?: cached.takeIf { it.exists() }?.readText())?.let(MacRecordDetail::parse)
    }

    /** A Mac record as it was last fetched, without asking the Mac. */
    suspend fun cachedRecord(id: String): MacRecordDetail? = withContext(dispatchers.io) {
        File(recordCache, "$id.json").takeIf { it.exists() }?.readText()?.let(MacRecordDetail::parse)
    }

    private val audioLock = Mutex()

    /** The sound of a Mac record, its [sizes].size parts fetched once and kept in the cache; null while the Mac is away. */
    suspend fun recordAudio(id: String, sizes: List<Long>, onProgress: (Float) -> Unit): List<File>? = withContext(dispatchers.io) {
        // Two fetches of one record would write into one file at once.
        audioLock.withLock {
            val total = sizes.sum().coerceAtLeast(1)
            var before = 0L
            sizes.indices.map { i ->
                val file = fetchAudio(id, i + 1) { got -> onProgress((before + got).toFloat() / total) } ?: return@withLock null
                before += sizes[i]
                file
            }
        }
    }

    private suspend fun fetchAudio(id: String, part: Int, onBytes: (Long) -> Unit): File? {
        recordCache.mkdirs()
        val done = File(recordCache, "$id.$part.audio")
        if (done.exists()) return done
        val piece = File(recordCache, "$id.$part.part")
        val whole = withMac("audio") { client, token -> client.audio(token, id, part, piece) { got, _ -> onBytes(got) } } ?: false
        return if (whole && piece.renameTo(done)) done else null
    }

    /** False while the Mac is away: a participant is changed there and nowhere else. */
    suspend fun setRecordPeople(id: String, add: List<String>, remove: List<String>): Boolean = withContext(dispatchers.io) {
        withMac("people") { client, token -> client.setRecordPeople(token, id, add, remove, System.currentTimeMillis()) } == true
    }

    private suspend fun <T> withMac(what: String, block: (MacClient, String) -> T): T? {
        val link = store.current()?.takeIf { !it.revoked } ?: return null
        val token = store.token() ?: return null
        val endpoint = lastEndpoint ?: locate(link)?.also { lastEndpoint = it } ?: return null
        return try {
            block(MacClient(endpoint), token)
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "Mac $what not fetched" }
            lastEndpoint = null
            null
        }
    }

    suspend fun card(key: String): MacCard? = withContext(dispatchers.io) {
        val link = store.current()?.takeIf { !it.revoked } ?: return@withContext null
        val token = store.token() ?: return@withContext null
        val endpoint = lastEndpoint ?: locate(link)?.also { lastEndpoint = it } ?: return@withContext null
        try {
            (MacClient(endpoint).card(token, key) as? MacClient.CardResult.Ready)?.let { MacCard.parse(it.json) }
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "cannot fetch the Mac card" }
            lastEndpoint = null
            null
        }
    }

    suspend fun transcript(key: String): MacTranscript = withContext(dispatchers.io) {
        val cached = File(transcriptCache, "$key.json")
        if (cached.exists()) {
            RemoteTranscript.parse(cached.readText())?.let { return@withContext MacTranscript.Ready(it) }
        }
        val link = store.current() ?: return@withContext MacTranscript.Unavailable
        if (link.revoked) return@withContext MacTranscript.Unavailable
        val token = store.token() ?: return@withContext MacTranscript.Unavailable
        if (!onWifi()) return@withContext MacTranscript.Unavailable
        val endpoint = lastEndpoint ?: locate(link)?.also { lastEndpoint = it }
            ?: return@withContext MacTranscript.Unavailable
        try {
            when (val r = MacClient(endpoint).transcript(token, key)) {
                is MacClient.TranscriptResult.Ready -> {
                    val parsed = RemoteTranscript.parse(r.json) ?: return@withContext MacTranscript.Unavailable
                    transcriptCache.mkdirs()
                    cached.writeText(r.json)
                    MacTranscript.Ready(parsed)
                }
                MacClient.TranscriptResult.Pending -> MacTranscript.Pending
                MacClient.TranscriptResult.Unknown -> MacTranscript.NotSent
            }
        } catch (e: MacClient.Unauthorized) {
            store.markRevoked()
            MacTranscript.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w(e) { "cannot fetch the Mac transcript" }
            lastEndpoint = null
            MacTranscript.Unavailable
        }
    }

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private companion object {
        val log = Logger("MacSync")
        const val RECENT_FILES = 100
        const val OP_KEEP_MS = 7 * 24 * 60 * 60 * 1000L
        const val EVENT_FIND_MS = 3_000L
        const val ASK_WAIT_MS = 60_000L
        const val ASK_POLL_MS = 1_500L
        const val UNPAIR_FIND_MS = 4_000L
        // Simple Talk always listens here, so it can be found by address alone.
        const val MAC_PORT = 47812
        const val PROBE_PARALLEL = 64
        const val PROBE_AGAIN_MS = 60_000L
        const val CABLE_OFF = "simple-talk-off"
    }
}

/** Transcript JSON of Simple Talk: times in seconds on the joined call timeline. */
data class RemoteTranscript(val summary: String, val models: List<String>, val segments: List<RemoteSegment>) {
    data class RemoteSegment(val startMs: Long, val endMs: Long, val speaker: String, val text: String)

    companion object {
        fun parse(json: String): RemoteTranscript? = runCatching {
            val o = JSONObject(json)
            val segs = o.optJSONArray("segments")
            val models = o.optJSONArray("models")
            RemoteTranscript(
                summary = o.optString("summary"),
                models = List(models?.length() ?: 0) { models!!.getString(it) },
                segments = List(segs?.length() ?: 0) { i ->
                    val s = segs!!.getJSONObject(i)
                    RemoteSegment(
                        startMs = (s.getDouble("start") * 1000).toLong(),
                        endMs = (s.getDouble("end") * 1000).toLong(),
                        speaker = s.optString("speaker"),
                        text = s.getString("text"),
                    )
                },
            )
        }.getOrNull()
    }
}

/** Reports bytes read so far, every [STEP] bytes, for the send progress. */
private class Counting(private val inner: InputStream, private val onRead: (Long) -> Unit) : InputStream() {
    private var total = 0L
    private var reported = 0L

    override fun read(): Int = inner.read().also { if (it >= 0) count(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) count(it.toLong()) }

    private fun count(n: Long) {
        total += n
        if (total - reported >= STEP) {
            reported = total
            onRead(total)
        }
    }

    override fun close() = inner.close()

    private companion object {
        const val STEP = 64 * 1024L
    }
}

/** The Mac's card of a call (GET /files/<name>/card). */
/** The promises of one Mac record: a call sent from the phone ([file]) or a meeting recorded on the Mac. */
data class PromiseRecord(val record: String, val file: String?, val meeting: Boolean, val title: String, val dateMs: Long?, val promises: List<Item>) {
    /** [dir] is "mine", "theirs" or "others"; [state] is "suggested", "accepted" or "rejected"; both null from an older Mac. */
    data class Item(
        val id: String, val who: String, val what: String, val dueDate: String?, val done: Boolean, val atMs: Long?, val updatedMs: Long,
        val about: String? = null, val items: List<String> = emptyList(), val dir: String? = null, val state: String? = null,
        val doubt: Boolean = false,
        val doneHint: Task.DoneHint? = null,
        /** The words of the promise as the Mac found them, and where they start; absent when it found none. */
        val quote: String? = null,
        val quoteAtMs: Long? = null,
        /** What the user wrote under the promise, on either side. */
        val body: String = "",
    )

    companion object {
        fun parse(o: JSONObject): PromiseRecord? = runCatching {
            val list = o.optJSONArray("promises") ?: JSONArray()
            PromiseRecord(
                record = o.getString("record"),
                file = o.optString("file").takeIf { !o.isNull("file") && it.isNotBlank() },
                meeting = o.optString("kind") == "meeting",
                title = o.optString("title"),
                dateMs = if (o.has("date_ms") && !o.isNull("date_ms")) o.getLong("date_ms") else null,
                promises = (0 until list.length()).map { list.getJSONObject(it) }.map {
                    Item(
                        id = it.getString("id"),
                        who = it.optString("who"),
                        what = it.getString("what"),
                        dueDate = it.optString("due_date").takeIf { d -> !it.isNull("due_date") && d.isNotBlank() },
                        done = it.optBoolean("done"),
                        atMs = if (it.has("at_ms") && !it.isNull("at_ms")) it.getLong("at_ms") else null,
                        updatedMs = it.optLong("updated_ms", 0),
                        about = it.optString("about").takeIf { a -> !it.isNull("about") && a.isNotBlank() },
                        items = it.optJSONArray("items")?.let { arr -> (0 until arr.length()).map(arr::optString).filter(String::isNotBlank) }.orEmpty(),
                        dir = it.optString("dir").takeIf { d -> !it.isNull("dir") && d.isNotBlank() },
                        state = it.optString("state").takeIf { d -> !it.isNull("state") && d.isNotBlank() },
                        doubt = it.optBoolean("doubt"),
                        doneHint = Task.DoneHint.parse(it.optJSONObject("done_hint")),
                        quote = it.optString("quote").takeIf { q -> !it.isNull("quote") && q.isNotBlank() },
                        quoteAtMs = if (it.has("quote_at_ms") && !it.isNull("quote_at_ms")) it.getLong("quote_at_ms") else null,
                        body = if (it.isNull("body")) "" else it.optString("body"),
                    )
                },
            )
        }.getOrNull()
    }
}

/** Where an answer comes from: a call sent from the phone ([file]) or a meeting on the Mac, with the words. */
data class AskSource(val record: String, val file: String?, val meeting: Boolean, val title: String, val dateMs: Long?, val atMs: Long?, val quote: String, val cited: Boolean) {
    companion object {
        fun parseAnswer(json: String): MacSync.Ask.Answer? = runCatching {
            val o = JSONObject(json)
            val list = o.optJSONArray("sources") ?: JSONArray()
            MacSync.Ask.Answer(
                o.getString("answer"),
                (0 until list.length()).map { list.getJSONObject(it) }.map {
                    AskSource(
                        record = it.optString("record"),
                        file = it.optString("file").takeIf { f -> !it.isNull("file") && f.isNotBlank() },
                        meeting = it.optString("kind") == "meeting",
                        title = it.optString("title"),
                        dateMs = if (it.has("date_ms") && !it.isNull("date_ms")) it.getLong("date_ms") else null,
                        atMs = if (it.has("at_ms") && !it.isNull("at_ms")) it.getLong("at_ms") else null,
                        quote = it.optString("quote"),
                        cited = it.optBoolean("cited"),
                    )
                },
            )
        }.getOrNull()
    }
}

/** A tick, a take or a refusal made on the phone for the Mac's promise [id] of [record]; [state] as in [PromiseRecord.Item]. */
/**
 * A change made here to the Mac's promise. Only [fields] go over (the names in [Task.EDIT_DONE] and the others), so
 * the Mac's own changes to the rest stay; empty means done and state, as an older phone sent them.
 */
data class PromiseTick(
    val record: String,
    val id: String,
    val done: Boolean,
    val state: String,
    val updatedMs: Long,
    val dueDate: String? = null,
    val what: String? = null,
    val fields: Set<String> = emptySet(),
    val body: String = "",
)

data class MacCard(val summary: String, val notes: List<Note>, val promises: List<Promise>, val deleted: Set<String> = emptySet()) {
    /** A note or flag on either side; [enhanced] is what the Mac added from the words around it. */
    data class Note(val id: String, val atMs: Long?, val text: String, val kind: String, val enhanced: String?, val updatedMs: Long = 0)

    /** Something someone promised in the call; [dueDate] is ISO, null when no day was said. */
    data class Promise(val id: String, val who: String, val what: String, val due: String, val dueDate: String?, val done: Boolean, val atMs: Long?)

    companion object {
        fun parse(json: String): MacCard? = runCatching {
            val o = JSONObject(json)
            fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name).takeIf(String::isNotEmpty)
            fun JSONObject.long(name: String): Long? = if (isNull(name) || !has(name)) null else optLong(name)
            val notes = o.optJSONArray("notes") ?: JSONArray()
            val promises = o.optJSONArray("promises") ?: JSONArray()
            val deleted = o.optJSONArray("deleted") ?: JSONArray()
            MacCard(
                summary = o.optString("summary"),
                notes = (0 until notes.length()).map { notes.getJSONObject(it) }.map {
                    Note(it.optString("id"), it.long("at_ms"), it.optString("text"), it.optString("kind"), it.str("enhanced"), it.optLong("updated_ms"))
                },
                promises = (0 until promises.length()).map { promises.getJSONObject(it) }.map {
                    Promise(it.optString("id"), it.optString("who"), it.optString("what"), it.optString("due"), it.str("due_date"), it.optBoolean("done"), it.long("at_ms"))
                },
                deleted = (0 until deleted.length()).map { deleted.getString(it) }.toSet(),
            )
        }.getOrNull()
    }
}
