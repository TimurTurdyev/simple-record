package dev.timurt.simplerecord.transcription.live

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import androidx.core.os.BundleCompat
import androidx.core.os.bundleOf
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.engine.Transcriber
import dev.timurt.simplerecord.transcription.engine.Words
import dev.timurt.simplerecord.transcription.model.SpeechModel
import dev.timurt.simplerecord.transcription.run.AsrProcess
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Transcribes a note while it is being recorded. Lives in `:asr` next to the queue; the app binds to it and
 * writes 16 kHz float samples into a pipe, phrases come back as messages. End of the pipe ends the note.
 */
class LiveService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { onMessage(it); true })
    @Volatile private var busy = false

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun onMessage(msg: Message) {
        if (msg.what != MSG_START) return
        val input = BundleCompat.getParcelable(msg.data, KEY_PIPE, ParcelFileDescriptor::class.java) ?: return
        val reply = msg.replyTo ?: return input.close()
        if (busy) {
            log.w { "a note is already being transcribed" }
            input.close()
            send(reply, MSG_FAILED)
            return
        }
        busy = true
        thread(name = "asr-live") {
            try {
                run(input, reply)
            } finally {
                busy = false
            }
        }
    }

    private fun run(input: ParcelFileDescriptor, reply: Messenger) {
        AsrProcess.liveRunning = true
        var transcriber: Transcriber? = null
        try {
            val model = SpeechModel(this)
            if (!model.isInstalled()) throw IllegalStateException("no model")
            val started = System.currentTimeMillis()
            transcriber = Transcriber(this, model, THREADS)
            log.i { "live transcription ready in ${System.currentTimeMillis() - started} ms" }
            send(reply, MSG_READY)
            var speaking = false
            transcriber.live { s ->
                send(reply, MSG_SEGMENT, bundleOf(KEY_START to s.startMs, KEY_END to s.endMs, KEY_WORDS to Words.encode(s.words)))
            }.use { stream ->
                ParcelFileDescriptor.AutoCloseInputStream(input).use { pipe ->
                    val bytes = ByteArray(READ_BYTES)
                    var have = 0
                    while (true) {
                        val n = pipe.read(bytes, have, bytes.size - have)
                        if (n < 0) break
                        have += n
                        val whole = have / 4 * 4
                        if (whole == 0) continue
                        val samples = FloatArray(whole / 4)
                        ByteBuffer.wrap(bytes, 0, whole).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples)
                        bytes.copyInto(bytes, 0, whole, have)
                        have -= whole
                        stream.accept(samples)
                        if (stream.speaking != speaking) {
                            speaking = stream.speaking
                            send(reply, MSG_SPEECH, arg = if (speaking) 1 else 0)
                        }
                    }
                }
                stream.finish()
                log.i { "live transcription done, ${stream.end / SAMPLES_PER_SEC} s" }
                send(reply, MSG_DONE, bundleOf(KEY_SAMPLES to stream.end))
            }
        } catch (e: Exception) {
            log.e(e) { "live transcription failed" }
            send(reply, MSG_FAILED)
        } finally {
            transcriber?.close()
            AsrProcess.liveRunning = false
        }
    }

    private fun send(to: Messenger, what: Int, data: Bundle? = null, arg: Int = 0) {
        try {
            to.send(Message.obtain(null, what, arg, 0).also { if (data != null) it.data = data })
        } catch (_: RemoteException) {
            // The app is gone; the pipe closes with it and the loop ends.
        }
    }

    companion object {
        private val log = Logger("LiveService")
        const val MSG_START = 1
        const val MSG_READY = 2
        const val MSG_SEGMENT = 3
        const val MSG_SPEECH = 4
        const val MSG_DONE = 5
        const val MSG_FAILED = 6
        const val KEY_PIPE = "pipe"
        const val KEY_START = "start"
        const val KEY_END = "end"
        const val KEY_WORDS = "words"
        const val KEY_SAMPLES = "samples"
        // The recorder runs at the same time; two threads keep up with speech many times over.
        private const val THREADS = 2
        private const val READ_BYTES = 16_000
        private const val SAMPLES_PER_SEC = 16_000
    }
}
