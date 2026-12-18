package dev.timurt.simplerecord.transcription.live

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import androidx.core.os.bundleOf
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.audio.CallAudioReader.Companion.TARGET_RATE
import dev.timurt.simplerecord.transcription.audio.Decimator
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Words
import dev.timurt.simplerecord.transcription.model.SpeechModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

/**
 * The app's side of [LiveService]: takes microphone blocks as they are recorded and shows phrases as they come.
 * The recorder never waits for it: when transcription falls behind or `:asr` dies, the note is transcribed
 * from the file afterwards, as before.
 */
class LiveTranscription(private val context: Context, private val model: SpeechModel) {
    data class State(
        val running: Boolean = false,
        /** The model is loaded and listening. */
        val ready: Boolean = false,
        val lines: List<Segment> = emptyList(),
        /** Someone is speaking and the phrase is not recognised yet. */
        val speaking: Boolean = false,
        /** Live text stopped; the file will be transcribed after the note ends. */
        val lost: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var current: Session? = null

    /** Starts for a new note; does nothing without the model. */
    fun start() {
        current?.abandon()
        current = null
        _state.value = State()
        if (!model.isInstalled()) return
        val session = Session()
        current = session
        _state.value = State(running = true)
        session.open()
    }

    /** A block of 48 kHz mono samples that went into the file. Called on the recorder's thread. */
    fun feed(block: ShortArray, size: Int) {
        current?.feed(block, size)
    }

    /** Ends the note. The phrases cover the whole note, or null when something was missed. */
    suspend fun finish(): List<Segment>? {
        val session = current ?: return null
        current = null
        val complete = session.finish()
        _state.update { it.copy(running = false, speaking = false) }
        return if (complete) _state.value.lines else null
    }

    private inner class Session : ServiceConnection {
        private val pipe = ParcelFileDescriptor.createPipe()
        private val blocks = ArrayBlockingQueue<ShortArray>(QUEUE_BLOCKS)
        private val done = CompletableDeferred<Long?>()
        @Volatile private var lost = false
        @Volatile private var written = 0L
        private var bound = false
        private val handler = Handler(Looper.getMainLooper()) { onReply(it); true }
        private val writer = thread(name = "live-pipe") { pump() }

        fun open() {
            bound = runCatching { context.bindService(Intent(context, LiveService::class.java), this, Context.BIND_AUTO_CREATE) }
                .getOrDefault(false)
            if (!bound) lose("cannot bind")
        }

        fun feed(block: ShortArray, size: Int) {
            if (lost) return
            if (!blocks.offer(block.copyOf(size))) lose("falling behind")
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
            val start = Message.obtain(null, LiveService.MSG_START).apply {
                data = bundleOf(LiveService.KEY_PIPE to pipe[0])
                replyTo = Messenger(handler)
            }
            runCatching { Messenger(binder).send(start) }.onFailure { lose("cannot reach :asr") }
            // The service holds its own copy now; ours would keep the pipe open if the service dies.
            runCatching { pipe[0].close() }
        }

        override fun onServiceDisconnected(name: ComponentName?) = lose(":asr died")

        override fun onBindingDied(name: ComponentName?) = lose("binding died")

        private fun onReply(msg: Message) {
            when (msg.what) {
                LiveService.MSG_READY -> _state.update { it.copy(ready = true) }
                LiveService.MSG_SEGMENT -> {
                    val data = msg.data
                    val segment = Segment(
                        data.getLong(LiveService.KEY_START),
                        data.getLong(LiveService.KEY_END),
                        Words.decode(data.getString(LiveService.KEY_WORDS).orEmpty()),
                    )
                    if (segment.words.isNotEmpty()) _state.update { it.copy(lines = it.lines + segment) }
                }
                LiveService.MSG_SPEECH -> _state.update { it.copy(speaking = msg.arg1 == 1) }
                LiveService.MSG_DONE -> done.complete(msg.data.getLong(LiveService.KEY_SAMPLES))
                LiveService.MSG_FAILED -> lose("failed in :asr")
            }
        }

        private fun lose(why: String) {
            if (lost) return
            lost = true
            log.w { "live transcription lost: $why" }
            _state.update { it.copy(lost = true, speaking = false) }
            done.complete(null)
            // Unblocks the writer: with no reader left, the next write fails instead of waiting.
            runCatching { pipe[0].close() }
            blocks.clear()
            blocks.offer(END)
        }

        private fun pump() {
            val decimator = Decimator(MIC_RATE / TARGET_RATE)
            var buffer = ByteBuffer.allocate(0)
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    while (true) {
                        val block = blocks.take()
                        if (block === END || lost) break
                        val samples = decimator.process(FloatArray(block.size) { block[it] / 32768f })
                        if (buffer.capacity() < samples.size * 4) buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                        buffer.clear()
                        buffer.asFloatBuffer().put(samples)
                        out.write(buffer.array(), 0, samples.size * 4)
                        written += samples.size
                    }
                }
            } catch (e: IOException) {
                if (!lost) handler.post { lose("pipe: ${e.message}") }
            } catch (_: InterruptedException) {
            }
        }

        /** True when every sample written was transcribed. */
        suspend fun finish(): Boolean {
            withContext(Dispatchers.IO) {
                if (!lost) blocks.put(END)
                writer.join()
            }
            val samples = withTimeoutOrNull(FINISH_TIMEOUT_MS) { done.await() }
            unbind()
            val complete = !lost && samples != null && samples == written
            log.i { "live transcription ended, complete=$complete, ${written / TARGET_RATE} s" }
            return complete
        }

        fun abandon() {
            lose("abandoned")
            unbind()
        }

        private fun unbind() {
            if (!bound) return
            bound = false
            runCatching { context.unbindService(this) }
        }
    }

    private companion object {
        val log = Logger("LiveTranscription")
        val END = ShortArray(0)
        const val MIC_RATE = 48_000
        // Half a minute of microphone blocks: the model loads in a couple of seconds, the rest is slack.
        const val QUEUE_BLOCKS = 1500
        // The tail is a few seconds of speech at most; past this, the file is the safer source.
        const val FINISH_TIMEOUT_MS = 20_000L
    }
}
