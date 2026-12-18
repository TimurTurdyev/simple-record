package dev.timurt.simplerecord.transcription.run

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Process
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import dev.timurt.simplerecord.transcription.data.JobError
import dev.timurt.simplerecord.transcription.data.TranscriptJob
import dev.timurt.simplerecord.transcription.data.TranscriptStore
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Side
import dev.timurt.simplerecord.transcription.engine.Transcriber
import dev.timurt.simplerecord.transcription.model.SpeechModel
import dev.timurt.simplerecord.transcription.voice.VoicePrints
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Works through the queue in the `:asr` process. Only one run at a time; the model stays loaded only while it lasts. */
class TranscriptionRunner(private val context: Context) {
    val store = TranscriptStore(context)
    private val model = SpeechModel(context)
    private val plainModel = SpeechModel(context, SpeechModel.PLAIN)
    private val voiceModel = SpeechModel(context, SpeechModel.VOICE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val mutex = Mutex()
    private val vocabulary = CallVocabulary(context, store)

    fun interface Listener {
        /** [index] counts jobs done in this run, [fraction] is progress of the current one. */
        fun onProgress(job: TranscriptJob, index: Int, fraction: Float)
    }

    /**
     * Waits for a running pass when [wait], otherwise returns at once if busy.
     * [background] lowers the priority: fine on the charger, too slow when the user is waiting.
     */
    suspend fun run(wait: Boolean, background: Boolean, shouldStop: () -> Boolean, listener: Listener) {
        if (!wait && mutex.isLocked) return
        if (wait && mutex.isLocked) {
            log.i { "asking the background pass to yield" }
            yieldRequested = true
        }
        mutex.withLock {
            yieldRequested = false
            runLocked(background, { shouldStop() || (background && yieldRequested) || AsrProcess.liveRunning }, listener)
        }
    }

    /** Set when the user asks for a transcript while the charging pass holds the queue. */
    @Volatile private var yieldRequested = false

    private fun runLocked(background: Boolean, shouldStop: () -> Boolean, listener: Listener) {
        store.recoverInterrupted(MAX_ATTEMPTS)
        if (!model.isInstalled()) {
            log.w { "no model, queue left as is" }
            return
        }
        // onnxruntime workers are created with the engine and inherit this thread's priority.
        Process.setThreadPriority(if (background) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT)
        var transcriber: Transcriber? = null
        var done = 0
        try {
            while (!shouldStop()) {
                val job = store.takeNext() ?: break
                TranscriptionEvents.send(context)
                if (!waitForCallEnd(shouldStop)) {
                    store.requeue(job.key)
                    break
                }
                val engine = transcriber ?: try {
                    Transcriber(context, model, THREADS, plainModel).also { transcriber = it }
                } catch (e: Exception) {
                    // A model that does not load would fail every job the same way; stop instead of crashing.
                    log.e(e) { "speech engine did not start" }
                    store.fail(job.key, JobError.Engine)
                    break
                }
                process(engine, job, done, shouldStop, listener)
                done++
                TranscriptionEvents.send(context)
                TranscriptionEvents.sendJobDone(context)
            }
        } catch (e: Exception) {
            log.e(e) { "transcription queue failed" }
        } finally {
            transcriber?.close()
            TranscriptionEvents.send(context)
            log.i { "run finished, $done job(s)" }
        }
        if (voiceModel.isInstalled() && !shouldStop()) printVoices(shouldStop)
    }

    /** Voice prints for the calls that have none yet; cheap next to recognition, a few seconds per call. */
    private fun printVoices(shouldStop: () -> Boolean) {
        val jobs = store.jobsWithoutPrint()
        if (jobs.isEmpty()) return
        val parties = store.labels().mapValues { it.value.parties ?: 1 }
        var made = 0
        try {
            VoicePrints(context, voiceModel).use { prints ->
                for (job in jobs) {
                    if (shouldStop() || inCall()) break
                    // Several calls in one recording: the other channel holds several people.
                    val print = if ((parties[job.key] ?: 1) > 1) null else runCatching { prints.of(job.parts.map(Uri::parse)) }.getOrNull()
                    store.putPrint(job.key, job.number, print?.first ?: FloatArray(0), print?.second ?: 0.0)
                    if (print != null) made++
                }
            }
        } catch (e: Exception) {
            log.e(e) { "voice prints failed" }
        }
        log.i { "voice prints: $made made, ${jobs.size} call(s) looked at" }
        if (made > 0) TranscriptionEvents.send(context)
    }

    private fun process(engine: Transcriber, job: TranscriptJob, index: Int, shouldStop: () -> Boolean, listener: Listener) {
        val started = System.currentTimeMillis()
        var lastReport = 0L
        listener.onProgress(job, index, 0f)
        // The list may not know a fresh file's length yet; without it the bar stays at 0 until the job is done.
        val total = job.durationSec.takeIf { it > 0 } ?: measure(job.parts)
        var processed = 0.0
        val saved = store.transcript(job.key)
        var next = saved.size
        if (saved.isNotEmpty()) log.i { "resuming after ${saved.maxOf { it.endMs } / 1000} s, ${saved.size} segments saved" }
        val hotwords = vocabulary.forCall(job.number)
        if (hotwords.isNotEmpty()) log.d { "listening for ${hotwords.count { it == '/' } + 1} word(s)" }
        try {
            val finished = engine.transcribe(
                job.parts.map(Uri::parse),
                skipUntilMs = { side -> resumePoint(saved, side) },
                hotwords = hotwords,
                onSegment = { store.appendSegment(job.key, next++, it) },
                onProgress = { sec ->
                    processed = sec
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= PROGRESS_EVERY_MS) {
                        lastReport = now
                        val fraction = if (total > 0) (sec / total).toFloat().coerceIn(0f, 1f) else 0f
                        store.setProgress(job.key, fraction)
                        listener.onProgress(job, index, fraction)
                        TranscriptionEvents.send(context)
                    }
                },
                shouldStop = { shouldStop() || inCall() },
            )
            if (!finished) {
                log.i { "job stopped with $next segments saved, back to queue" }
                store.requeue(job.key)
                return
            }
            store.finish(job.key)
            val took = (System.currentTimeMillis() - started) / 1000.0
            log.i { "transcribed ${"%.0f".format(maxOf(total, processed))} s in ${"%.1f".format(took)} s, $next segments" }
        } catch (e: CallAudioReader.UnsupportedAudio) {
            log.w(e) { "cannot read audio" }
            store.fail(job.key, JobError.Audio)
        } catch (e: IOException) {
            log.w(e) { "cannot open audio" }
            store.fail(job.key, JobError.Audio)
        } catch (e: Exception) {
            log.e(e) { "transcription failed" }
            store.fail(job.key, JobError.Engine)
        }
    }

    /** A side resumes after its own last segment; a mixed segment, from a run before sides, counts for both. */
    private fun resumePoint(saved: List<Segment>, side: Side?): Long =
        saved.filter { side == null || it.side == null || it.side == side }.maxOfOrNull { it.endMs } ?: 0

    private fun measure(parts: List<String>): Double = parts.sumOf { part ->
        runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(context, Uri.parse(part))
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull() ?: CallAudioReader(context).durationUs(Uri.parse(part))?.div(1000) ?: 0L
    } / 1000.0

    /** Decoding competes with the call for CPU, so the queue waits while a call is on. */
    private fun waitForCallEnd(shouldStop: () -> Boolean): Boolean {
        if (inCall()) log.i { "call in progress, waiting" }
        while (inCall()) {
            if (shouldStop()) return false
            Thread.sleep(CALL_POLL_MS)
        }
        return true
    }

    private fun inCall(): Boolean = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION

    private companion object {
        val log = Logger("TranscriptionRunner")
        const val MAX_ATTEMPTS = 2
        const val THREADS = 4
        const val PROGRESS_EVERY_MS = 1000L
        const val CALL_POLL_MS = 5000L
    }
}
