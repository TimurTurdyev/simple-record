package dev.timurt.simplerecord.recording.capture

import android.os.ParcelFileDescriptor
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.CaptureEnd
import dev.timurt.simplerecord.core.shell.ShellConnection
import dev.timurt.simplerecord.shell.IShellService
import dev.timurt.simplerecord.shell.ShellContract
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.security.SecureRandom

/**
 * What both shell captures share: a stream under a fresh scid, stopped in the shell as soon as the collector goes
 * away, and ending with the shell's reason for that scid as [CaptureEndedException].
 */
internal class ShellStream(
    private val connection: ShellConnection,
    private val dispatchers: AppDispatchers,
    private val log: Logger,
) {
    /** [read] parses the pipe until it closes and returns the number of media packets sent. */
    fun open(
        what: String,
        start: (shell: IShellService, scid: String) -> ParcelFileDescriptor,
        read: suspend ProducerScope<AudioPacket>.(input: InputStream, scid: String) -> Long,
    ): Flow<AudioPacket> = channelFlow {
        val shell = connection.connect()
        val scid = newScid()

        val ended = CompletableDeferred<CaptureEnd>()
        val endWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            ended.complete(connection.captureEnds.first { it.scid == scid })
        }
        // Registered before the start: a call shorter than the start must still stop the shell's side.
        // A read stuck on a stalled shell never sees cancellation, so the stop goes to the shell first.
        launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable + dispatchers.io) { runCatching { shell.stopCapture() } }
            }
        }

        log.i { "opening $what scid=$scid" }
        // Not cancellable: the binder call runs to the end anyway, and the pipe it returns must not leak.
        val pfd = withContext(NonCancellable + dispatchers.io) { start(shell, scid) }
        val packets = ParcelFileDescriptor.AutoCloseInputStream(pfd).buffered(16 * 1024).use { input ->
            withContext(dispatchers.io) { read(this@channelFlow, input, scid) }
        }

        val end = withTimeoutOrNull(END_REASON_WAIT_MS) { ended.await() }
        endWatcher.cancel()
        val reason = end?.let { ShellContract.endReasonName(it.reason) } ?: "pipe-closed"
        log.w { "$what ended scid=$scid reason=$reason packets=$packets" }
        throw CaptureEndedException(reason, end?.detail ?: "no reason from shell")
    }.buffer(PACKET_BUFFER)

    private fun newScid(): String =
        (SecureRandom().nextInt() and Int.MAX_VALUE).toString(16).padStart(8, '0').takeLast(8)

    private companion object {
        const val END_REASON_WAIT_MS = 1_000L
        const val PACKET_BUFFER = 256
    }
}
