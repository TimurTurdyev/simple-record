package dev.timurt.simplerecord.macsync.net

import android.net.Network
import android.net.Uri
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.macsync.PromiseTick
import dev.timurt.simplerecord.core.logging.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.net.URL

/** One Mac found in the network. [id] is stable across renames; [macName] is only for showing. */
data class MacEndpoint(val serviceName: String, val macId: String?, val macName: String, val address: InetAddress, val port: Int)

/** HTTP side of Simple Talk's phone sync protocol v1. */
class MacClient(private val endpoint: MacEndpoint, private val network: Network? = null) {

    class Unauthorized : IOException("token rejected")

    init {
        require(LocalAddress.isLocal(endpoint.address)) { "not a home network address" }
    }

    /**
     * The Wi-Fi network to bind to, if the phone lets us: under a VPN that does not allow bypassing, binding fails
     * with EPERM, while the VPN still lets the home network through.
     */
    private val bound: Network? by lazy {
        network?.takeIf { n -> runCatching { Socket().use(n::bindSocket) }.onFailure { log.d { "not bound to Wi-Fi: $it" } }.isSuccess }
    }

    sealed interface PairResult {
        data class Paired(val token: String, val macId: String?, val macName: String) : PairResult
        data object WrongCode : PairResult
    }

    fun pair(code: String, device: String): PairResult {
        val body = JSONObject().put("code", code).put("device", device).toString().toByteArray()
        return request("/pair", "POST", token = null) { c ->
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(body.size)
            c.doOutput = true
            c.outputStream.use { it.write(body) }
            when (c.responseCode) {
                200 -> {
                    val json = runCatching { JSONObject(c.inputStream.readText()) }.getOrElse { throw IOException("pair: bad answer", it) }
                    val token = json.optString("token").ifEmpty { throw IOException("pair: no token") }
                    PairResult.Paired(token, json.optString("id").ifEmpty { endpoint.macId }, json.optString("mac", endpoint.macName))
                }
                403 -> PairResult.WrongCode
                else -> throw IOException("pair: HTTP ${c.responseCode}")
            }
        }
    }

    /** The id the Mac tells anyone, to know it by when it is asked by address; null from anything else on the port. */
    fun hello(): String? =
        request("/hello", "GET", token = null, quiet = true) { c ->
            c.connectTimeout = HELLO_TIMEOUT_MS
            c.readTimeout = HELLO_TIMEOUT_MS
            // Whatever else listens there may answer anything; only a short answer is read.
            if (c.responseCode == 200 && c.contentLength in 1..HELLO_MAX_BYTES) {
                runCatching { JSONObject(c.inputStream.readText()).optString("id") }.getOrNull()?.ifEmpty { null }
            } else {
                null
            }
        }

    /** True while the token is accepted; throws [Unauthorized] once the Mac revoked it. */
    fun status(token: String): Boolean = textModel(token) != null

    /**
     * Whether the Mac has a text model to write summaries and read suggestions again; null when it does not say
     * or the token is not accepted. Throws [Unauthorized] once the Mac revoked it.
     */
    fun textModel(token: String): Boolean? =
        request("/status", "GET", token) { c ->
            when (c.responseCode) {
                // A Mac that does not say is an older one with the model always on.
                200 -> runCatching { JSONObject(c.inputStream.readText()) }.getOrNull()?.optString("llm") != "no"
                401 -> throw Unauthorized()
                else -> null
            }
        }

    /** Asks the Mac to forget this phone. */
    fun unpair(token: String) {
        request("/pair", "DELETE", token) { c -> log.d { "unpair: HTTP ${c.responseCode}" } }
    }

    /** Size of the file on the Mac, or null if it has not got it. */
    fun remoteSize(token: String, name: String): Long? {
        return request(filePath(name), "HEAD", token) { c ->
            when (c.responseCode) {
                200 -> c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
                404 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("HEAD: HTTP ${c.responseCode}")
            }
        }
    }

    /**
     * Tells the Mac a pass begins ([files] to send) or ends, so it can show "2 of 3".
     * A Mac without these endpoints answers 404; that and any other failure are ignored: the files still go.
     */
    fun syncMark(token: String, phase: String, body: JSONObject) {
        runCatching {
            request("/sync/$phase", "POST", token) { c ->
                val bytes = body.toString().toByteArray()
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.doOutput = true
                c.outputStream.use { it.write(bytes) }
                c.responseCode
            }
        }
    }

    /** Sends the description of a file the Mac has; returns the HTTP code, 404 when the Mac lacks the file or the method. */
    fun putMeta(token: String, name: String, body: JSONObject): Int =
        request(filePath(name) + "/meta", "POST", token) { c ->
            val bytes = body.toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode == 401) throw Unauthorized()
            c.responseCode
        }

    /**
     * Asks the Mac to take a file it has as a live record again: removed from the Mac, in its trash or failed to transcribe.
     * True when the Mac did any of that; false when the record was fine, or the Mac lacks the file or the method.
     */
    fun again(token: String, name: String): Boolean =
        request(filePath(name) + "/again", "POST", token) { c ->
            c.setFixedLengthStreamingMode(0)
            c.doOutput = true
            c.outputStream.close()
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).optBoolean("again")
                401 -> throw Unauthorized()
                else -> false
            }
        }

    enum class PutResult { Accepted, AlreadyThere, Conflict, ChecksumMismatch }

    fun put(token: String, name: String, size: Long, sha256: String, body: () -> InputStream): PutResult {
        return request(filePath(name), "PUT", token) { c ->
            c.setRequestProperty("Content-Type", "audio/ogg")
            c.setRequestProperty("X-Content-SHA256", sha256)
            c.setFixedLengthStreamingMode(size)
            c.doOutput = true
            c.outputStream.use { out -> body().use { it.copyTo(out, BUFFER) } }
            when (c.responseCode) {
                201 -> PutResult.Accepted
                200 -> PutResult.AlreadyThere
                409 -> PutResult.Conflict
                422 -> PutResult.ChecksumMismatch
                401 -> throw Unauthorized()
                else -> throw IOException("PUT: HTTP ${c.responseCode}")
            }
        }
    }

    sealed interface TranscriptResult {
        data class Ready(val json: String) : TranscriptResult
        data object Pending : TranscriptResult
        data object Unknown : TranscriptResult
    }

    fun transcript(token: String, name: String): TranscriptResult {
        return request(filePath(name) + "/transcript", "GET", token) { c ->
            when (c.responseCode) {
                200 -> TranscriptResult.Ready(c.inputStream.readText())
                202 -> TranscriptResult.Pending
                404 -> TranscriptResult.Unknown
                401 -> throw Unauthorized()
                else -> throw IOException("transcript: HTTP ${c.responseCode}")
            }
        }
    }

    sealed interface CardResult {
        data class Ready(val json: String) : CardResult
        /** The Mac has the file but has not taken it in yet. */
        data object Pending : CardResult
        /** No such file, or a Mac without cards. */
        data object Unknown : CardResult
    }

    fun card(token: String, name: String): CardResult {
        return request(filePath(name) + "/card", "GET", token) { c ->
            when (c.responseCode) {
                200 -> CardResult.Ready(c.inputStream.readText())
                202 -> CardResult.Pending
                404 -> CardResult.Unknown
                401 -> throw Unauthorized()
                else -> throw IOException("card: HTTP ${c.responseCode}")
            }
        }
    }

    /** A question about past conversations: the HTTP status and body; 202 carries an id to ask again with. */
    fun ask(token: String, question: String): Pair<Int, String> =
        request("/ask", "POST", token) { c ->
            val bytes = JSONObject().put("question", question).toString().toByteArray()
            c.readTimeout = ASK_TIMEOUT_MS
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode == 401) throw Unauthorized()
            c.responseCode to (if (c.responseCode in 200..299) c.inputStream.readText() else "")
        }

    fun askResult(token: String, id: String): Pair<Int, String> =
        request("/ask/" + Uri.encode(id), "GET", token) { c ->
            if (c.responseCode == 401) throw Unauthorized()
            c.responseCode to (if (c.responseCode == 200) c.inputStream.readText() else "")
        }

    /** A small event for the Mac while a call goes on; the HTTP status, quickly or not at all. */
    fun event(token: String, path: String, body: JSONObject): Int =
        request(path, "POST", token) { c ->
            val bytes = body.toString().toByteArray()
            c.connectTimeout = EVENT_TIMEOUT_MS
            c.readTimeout = EVENT_TIMEOUT_MS
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode == 401) throw Unauthorized()
            c.responseCode
        }

    /** Records whose promises changed after [since], with the Mac's clock to ask from next time; null when the Mac has no such list. */
    fun promises(token: String, since: Long): Pair<JSONArray, Long>? =
        request("/promises?since=$since", "GET", token) { c ->
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).let { (it.optJSONArray("records") ?: JSONArray()) to it.optLong("now", 0) }
                404, 405 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("promises: HTTP ${c.responseCode}")
            }
        }

    /** Mac records changed after [since], with the Mac's clock to ask from next time; null when the Mac has no such list. */
    fun records(token: String, since: Long): Pair<JSONArray, Long>? =
        request("/records?since=$since", "GET", token) { c ->
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).let { (it.optJSONArray("records") ?: JSONArray()) to it.optLong("now", 0) }
                404, 405 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("records: HTTP ${c.responseCode}")
            }
        }

    /** One record with its text, summary and promises, as the phone shows it; null when the Mac has no such record. */
    fun record(token: String, id: String): String? =
        request("/records/" + Uri.encode(id) + "/phone", "GET", token) { c ->
            when (c.responseCode) {
                200 -> c.inputStream.readText()
                404, 410 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("record: HTTP ${c.responseCode}")
            }
        }

    /** Fetches the record's sound into [file], going on from where an earlier try stopped; true once the file is whole. */
    fun audio(token: String, id: String, part: Int, file: File, onProgress: (done: Long, total: Long) -> Unit): Boolean =
        request("/records/" + Uri.encode(id) + "/audio?part=$part", "GET", token) { c ->
            val have = file.length()
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            when (c.responseCode) {
                200, 206 -> {
                    val partial = c.responseCode == 206
                    val total = if (partial) c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1 else c.contentLengthLong
                    var done = if (partial) have else 0L
                    FileOutputStream(file, partial).use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                onProgress(done, total)
                            }
                        }
                    }
                    total < 0 || done == total
                }
                // The piece here is longer than the file on the Mac: it is of another version, start over.
                416 -> {
                    file.delete()
                    false
                }
                401 -> throw Unauthorized()
                else -> throw IOException("audio: HTTP ${c.responseCode}")
            }
        }

    /** Puts a record into the Mac's trash, or with [deleted] false takes it back out; true also when the Mac has no such record. */
    fun setRecordDeleted(token: String, id: String, deleted: Boolean, updatedMs: Long): Boolean =
        request("/records/" + Uri.encode(id) + if (deleted) "/delete" else "/restore", "POST", token) { c ->
            val body = JSONObject().put("updated_ms", updatedMs)
            if (deleted) body.put("scope", "everywhere")
            val bytes = body.toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200, 201, 204, 404, 410 -> true
                401 -> throw Unauthorized()
                else -> false
            }
        }

    /** Adds people to a record or takes them off, by their names. */
    fun setRecordPeople(token: String, id: String, add: List<String>, remove: List<String>, updatedMs: Long): Boolean =
        request("/records/" + Uri.encode(id) + "/people", "POST", token) { c ->
            val bytes = JSONObject().put("add", JSONArray(add)).put("remove", JSONArray(remove)).put("updated_ms", updatedMs).toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200, 201, 204 -> true
                401 -> throw Unauthorized()
                else -> false
            }
        }

    /** Ticks a promise off or back on; false when the Mac cannot take it yet. */
    /** Sends the fields of [tick] that changed on the phone; the Mac keeps the rest as they are. */
    fun setPromise(token: String, tick: PromiseTick): Boolean =
        request("/promises/" + Uri.encode(tick.record) + "/" + Uri.encode(tick.id), "POST", token) { c ->
            val fields = tick.fields.ifEmpty { setOf(Task.EDIT_DONE, Task.EDIT_STATE) }
            val body = JSONObject().put("updated_ms", tick.updatedMs)
            if (Task.EDIT_DONE in fields) body.put("done", tick.done)
            if (Task.EDIT_STATE in fields) body.put("state", tick.state)
            if (Task.EDIT_DUE in fields) body.put("due_date", tick.dueDate ?: JSONObject.NULL)
            if (Task.EDIT_WHAT in fields) tick.what?.takeIf { it.isNotBlank() }?.let { body.put("what", it) }
            if (Task.EDIT_BODY in fields) body.put("body", tick.body)
            val bytes = body.toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200, 201, 204 -> true
                401 -> throw Unauthorized()
                else -> false
            }
        }

    /** Sends the whole word list; the answer is the Mac's list after merging, null when the Mac has no dictionary. */
    fun dictionary(token: String, words: JSONArray): JSONArray? =
        request("/dictionary", "PUT", token) { c ->
            val bytes = JSONObject().put("words", words).toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).optJSONArray("words") ?: JSONArray()
                404, 405 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("dictionary: HTTP ${c.responseCode}")
            }
        }

    /** Topics changed on the Mac after [since], deleted ones included, with the Mac's clock; null from a Mac without topics. */
    fun topics(token: String, since: Long): Pair<JSONArray, Long>? =
        request("/topics?since=$since", "GET", token) { c ->
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).let { (it.optJSONArray("items") ?: JSONArray()) to it.optLong("now", 0) }
                404, 405 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("topics: HTTP ${c.responseCode}")
            }
        }

    /** The user's own tasks changed on the Mac since [since]; null from a Mac without them. */
    fun tasks(token: String, since: Long): Pair<JSONArray, Long>? =
        request("/tasks?since=$since", "GET", token) { c ->
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText()).let { (it.optJSONArray("tasks") ?: JSONArray()) to it.optLong("now", 0) }
                404, 405 -> null
                401 -> throw Unauthorized()
                else -> throw IOException("tasks: HTTP ${c.responseCode}")
            }
        }

    /** The phone's version of an own task; the answer is the Mac's merge of both, null when it was not taken. */
    fun putTask(token: String, task: JSONObject): JSONObject? =
        request("/tasks/" + Uri.encode(task.getString("id")), "PUT", token) { c ->
            val bytes = task.toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200 -> JSONObject(c.inputStream.readText())
                401 -> throw Unauthorized()
                else -> null
            }
        }

    /** The phone's version of a topic; the Mac merges it with its own. */
    fun putTopic(token: String, topic: JSONObject): Boolean =
        request("/topics/" + Uri.encode(topic.getString("id")), "PUT", token) { c ->
            val bytes = topic.toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200, 201, 204 -> true
                401 -> throw Unauthorized()
                else -> false
            }
        }

    /** Puts a record on a topic, or with null off any; false when the Mac has no such record yet. */
    /** The record's topic after the Mac weighed this change against its own later one, if any. */
    data class Placed(val topic: String?)

    /** Null when the Mac did not take the change: no such record yet, or another failure. */
    fun setRecordTopic(token: String, id: String, topic: String?, updatedMs: Long): Placed? =
        request("/records/" + Uri.encode(id) + "/topic", "POST", token) { c ->
            val bytes = JSONObject().put("topic", topic ?: JSONObject.NULL).put("updated_ms", updatedMs).toString().toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            when (c.responseCode) {
                200 -> runCatching { JSONObject(c.inputStream.readText()) }.getOrNull()
                    ?.let { Placed(if (it.isNull("topic")) null else it.optString("topic").takeIf(String::isNotBlank)) }
                    ?: Placed(topic)
                201, 204 -> Placed(topic)
                401 -> throw Unauthorized()
                else -> null
            }
        }

    private fun filePath(name: String) = "/files/" + Uri.encode(name)

    private inline fun <T> request(path: String, method: String, token: String?, quiet: Boolean = false, block: (HttpURLConnection) -> T): T {
        val c = open(path, method, token, quiet)
        try {
            return block(c)
        } finally {
            c.disconnect()
        }
    }

    private fun open(path: String, method: String, token: String?, quiet: Boolean): HttpURLConnection {
        val host = endpoint.address.hostAddress!!.substringBefore('%').let { if (endpoint.address is Inet6Address) "[$it]" else it }
        val url = URL("http", host, endpoint.port, path)
        val c = (bound?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        c.requestMethod = method
        // A redirect could lead off the home network, past the address check above.
        c.instanceFollowRedirects = false
        // A Mac that is listed but unreachable usually means client isolation in the router; fail fast.
        c.connectTimeout = CONNECT_TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        c.useCaches = false
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        // File names carry phone numbers, so they stay out of the log.
        if (!quiet) log.d { "$method " + if (path.startsWith("/files/")) "/files/<name>" else path }
        return c
    }

    private fun InputStream.readText() = use { it.readBytes().toString(Charsets.UTF_8) }

    private companion object {
        val log = Logger("MacClient")
        const val CONNECT_TIMEOUT_MS = 5_000
        // A call event is worth something only while the call is on.
        const val EVENT_TIMEOUT_MS = 2_000
        // The Mac answers within 10 s or hands out an id.
        const val ASK_TIMEOUT_MS = 15_000
        const val TIMEOUT_MS = 15_000
        // Asked of every host of the network, and a Mac in it answers in milliseconds.
        const val HELLO_TIMEOUT_MS = 1_000
        const val HELLO_MAX_BYTES = 4096
        const val BUFFER = 64 * 1024
    }
}
