package dev.timurt.simplerecord.shell.audio

import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.ShellContract
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The own capture: AudioRecord in this process, PCM frames into a pipe the app reads and encodes.
 * One capture at a time; every capture ends exactly once through [onEnded], whatever the cause.
 */
internal class DirectCapture(
    private val onEnded: (scid: String, reason: Int, detail: String) -> Unit,
) {
    private val lock = Any()
    private var current: Run? = null

    @Volatile var started = 0
        private set
    @Volatile var lastEndAt = 0L
        private set
    @Volatile var lastEndReason = -1
        private set
    val active: Boolean get() = synchronized(lock) { current != null }
    /** PCM_FLAG_*_SILENCED of the running capture. */
    val silenced: Int get() = synchronized(lock) { current }?.silenced ?: 0

    fun start(scid: String, plan: Int): ParcelFileDescriptor {
        require(SCID_PATTERN.matches(scid)) { "bad scid" }
        require(plan in PLANS) { "bad plan $plan" }
        // Two captures of a call at once break each other: the old one lets go first. Outside the lock, its end takes it.
        synchronized(lock) { current }?.stopAndWait("replaced by $scid")
        val run = Run(scid, plan)
        synchronized(lock) {
            current = run
            started++
        }
        // Opening takes up to seconds and status() must not wait for it; ShellService lets one start in at a time.
        return run.start()
    }

    fun stop() {
        val run = synchronized(lock) { current }
        run?.requestStop()
    }

    private inner class Run(val scid: String, val plan: Int) {
        private val stopping = AtomicBoolean(false)
        private val ended = AtomicBoolean(false)
        @Volatile private var rightFailure: String? = null
        @Volatile var silenced = 0
        private lateinit var left: PcmSource
        private var right: PcmSource? = null
        private lateinit var mixer: PcmMixer
        private lateinit var writeEnd: ParcelFileDescriptor
        private var thread: Thread? = null

        private var frames = 0L
        private var gapBlocks = 0L
        private val silencedBlocks = LongArray(2)
        private var lastWarnAt = 0L

        fun start(): ParcelFileDescriptor {
            val sources = try {
                VoiceSource.startInForeground(::openSources)
            } catch (e: Throwable) {
                failStart(e)
            }
            var pipe: Array<ParcelFileDescriptor>? = null
            try {
                left = sources.first()
                right = sources.getOrNull(1)
                mixer = PcmMixer(left.channels, right != null)
                pipe = ParcelFileDescriptor.createPipe()
                writeEnd = pipe[1]
                log.i {
                    "own capture started scid=$scid plan=${ShellContract.planName(plan)} " +
                        "sources=${sources.joinToString { "${it.name}/${it.channels}ch" }} rate=${VoiceSource.SAMPLE_RATE} " +
                        "buffer=${sources.joinToString { "${it.bufferBytes}" }}"
                }
                thread = Thread(::loop, "direct-$scid").apply { isDaemon = true; start() }
                return pipe[0]
            } catch (e: Throwable) {
                // Started sources hold the microphone and the messenger's rerouted playback.
                sources.forEach { s -> runCatching { s.close() } }
                pipe?.forEach { fd -> runCatching { fd.close() } }
                failStart(e)
            }
        }

        /** A Throwable out of a binder thread would end the whole shell process. */
        private fun failStart(e: Throwable): Nothing {
            log.e(e) { "own capture did not start scid=$scid plan=${ShellContract.planName(plan)}" }
            end(ShellContract.END_START_FAILED, "${e.javaClass.simpleName}: ${e.message}")
            throw IllegalStateException("cannot start own capture: ${e.message}")
        }

        private fun openSources(): List<PcmSource> {
            val opened = ArrayList<PcmSource>(2)
            try {
                when (plan) {
                    ShellContract.DIRECT_PLAN_VOICE_CALL -> opened += VoiceSource.open(MediaRecorder.AudioSource.VOICE_CALL, stereo = true)
                    ShellContract.DIRECT_PLAN_SPLIT -> {
                        opened += VoiceSource.open(MediaRecorder.AudioSource.VOICE_UPLINK, stereo = false)
                        opened += VoiceSource.open(MediaRecorder.AudioSource.VOICE_DOWNLINK, stereo = false)
                    }
                    ShellContract.DIRECT_PLAN_MESSENGER -> {
                        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { "messenger capture needs Android 14" }
                        // A second VOICE_COMMUNICATION capture is silenced while the messenger holds one; MIC is not.
                        opened += VoiceSource.open(MediaRecorder.AudioSource.MIC, stereo = false)
                        opened += PlaybackSource.open()
                    }
                    else -> error("no sources for plan $plan")
                }
                opened.forEach { it.start() }
                return opened
            } catch (e: Throwable) {
                opened.forEach { s -> runCatching { s.close() } }
                throw e
            }
        }

        private fun loop() {
            raisePriority()
            val rightThread = right?.let { r -> Thread({ pumpRight(r) }, "direct-right-$scid").apply { isDaemon = true; start() } }
            var reason = ShellContract.END_STOPPED
            var detail = "stop requested"
            val clock = PtsClock()
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { output ->
                    val writer = PcmFrameWriter(output, BLOCK * mixer.channels)
                    writer.writeHeader(VoiceSource.SAMPLE_RATE, mixer.channels, plan)
                    val block = ShortArray(BLOCK * left.channels)
                    val mixed = ShortArray(BLOCK * mixer.channels)
                    while (!stopping.get()) {
                        val n = left.read(block, BLOCK)
                        if (stopping.get()) break
                        rightFailure?.let { failure ->
                            reason = ShellContract.END_READ_ERROR
                            detail = failure
                            return@use
                        }
                        if (n < BLOCK) {
                            reason = ShellContract.END_READ_ERROR
                            detail = "${left.name} read $n"
                            return@use
                        }
                        val pts = clock.next(left, n)
                        if (frames % SILENCE_POLL_BLOCKS == 0L) pollSilenced()
                        val gap = mixer.mix(block, n, mixed)
                        if (gap != 0) onGap()
                        writer.writeFrame(pts, gap or silenced, mixed, n * mixer.channels)
                        countSilenced()
                        frames++
                    }
                }
            } catch (e: IOException) {
                if (!stopping.get()) {
                    reason = ShellContract.END_APP_GONE
                    detail = e.message ?: "pipe closed"
                }
            } catch (e: Exception) {
                log.e(e) { "own capture failed scid=$scid" }
                reason = ShellContract.END_READ_ERROR
                detail = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                stopping.set(true)
                right?.interrupt()
                rightThread?.join(JOIN_MS)
                closeSources()
                runCatching { writeEnd.close() }
                log.i {
                    "own capture summary scid=$scid frames=$frames seconds=${frames * BLOCK / VoiceSource.SAMPLE_RATE} " +
                        "reanchors=${clock.reanchors} gapBlocks=$gapBlocks droppedRight=${mixer.droppedRight} " +
                        "silencedSec=${silencedBlocks[0] * BLOCK / VoiceSource.SAMPLE_RATE}/${silencedBlocks[1] * BLOCK / VoiceSource.SAMPLE_RATE}"
                }
                end(reason, detail)
            }
        }

        private fun pumpRight(source: PcmSource) {
            raisePriority()
            val buffer = ShortArray(BLOCK)
            while (!stopping.get()) {
                val n = source.read(buffer, BLOCK)
                if (stopping.get()) return
                if (n < BLOCK) {
                    rightFailure = "${source.name} read $n"
                    left.interrupt()
                    return
                }
                mixer.pushRight(buffer, n)
            }
        }

        private fun pollSilenced() {
            var flags = 0
            if (left.silenced()) flags = flags or ShellContract.PCM_FLAG_LEFT_SILENCED
            if (right?.silenced() == true) flags = flags or ShellContract.PCM_FLAG_RIGHT_SILENCED
            if (flags != silenced) log.i { "silenced by Android: left=${flags and 1 != 0} right=${flags and 2 != 0} scid=$scid" }
            silenced = flags
        }

        private fun countSilenced() {
            if (silenced and ShellContract.PCM_FLAG_LEFT_SILENCED != 0) silencedBlocks[0]++
            if (silenced and ShellContract.PCM_FLAG_RIGHT_SILENCED != 0) silencedBlocks[1]++
        }

        private fun onGap() {
            gapBlocks++
            warnSometimes { "right side late, filled with zeros: $gapBlocks blocks so far scid=$scid" }
        }

        /** Each log line here is a binder call, and a broken source would hit the same spot every 20 ms. */
        private fun warnSometimes(message: () -> String) {
            val now = System.currentTimeMillis()
            if (now - lastWarnAt < WARN_INTERVAL_MS) return
            lastWarnAt = now
            log.w(message = message)
        }

        private fun raisePriority() {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                .onFailure { log.d { "audio thread priority not raised: ${it.message}" } }
        }

        private fun closeSources() {
            runCatching { left.close() }.onFailure { log.w(it) { "left source release failed" } }
            right?.let { r -> runCatching { r.close() }.onFailure { log.w(it) { "right source release failed" } } }
        }

        fun requestStop() {
            if (!stopping.compareAndSet(false, true)) return
            // A stop during start: the loop sees the flag before its first read.
            if (::left.isInitialized) left.interrupt()
            right?.interrupt()
        }

        fun stopAndWait(why: String) {
            log.i { "stopping scid=$scid: $why" }
            requestStop()
            thread?.join(JOIN_MS)
        }

        fun end(reason: Int, detail: String) {
            if (!ended.compareAndSet(false, true)) return
            synchronized(lock) { if (current === this) current = null }
            lastEndAt = System.currentTimeMillis()
            lastEndReason = reason
            log.i { "own capture ended scid=$scid reason=${ShellContract.endReasonName(reason)} ($detail)" }
            runCatching { onEnded(scid, reason, detail) }.onFailure { log.w(it) { "end callback failed" } }
        }

        /**
         * Counts samples from the first timestamp, so the timeline is smooth. When AudioRecord's timestamp puts a block
         * much later than the count (samples lost to an overrun), it re-anchors forward and the gap stays in the file.
         */
        private inner class PtsClock {
            private val timestamp = AudioTimestamp()
            private var anchorUs = Long.MIN_VALUE
            private var anchorFrame = 0L
            private var read = 0L
            private var lastPts = Long.MIN_VALUE
            var reanchors = 0
                private set

            fun next(source: PcmSource, count: Int): Long {
                val start = read
                read += count
                // The timestamp is of the newest captured frame, not of our block: a thread that lags must not look like loss.
                val measured = if (source.timestamp(timestamp)) {
                    timestamp.nanoTime / 1000 - (timestamp.framePosition - start) * 1_000_000L / VoiceSource.SAMPLE_RATE
                } else {
                    null
                }
                if (anchorUs == Long.MIN_VALUE) {
                    anchorUs = measured ?: (System.nanoTime() / 1000 - count * 1_000_000L / VoiceSource.SAMPLE_RATE)
                    anchorFrame = start
                    if (measured == null) log.w { "no audio timestamp, counting samples from now scid=$scid" }
                }
                var pts = anchorUs + (start - anchorFrame) * 1_000_000L / VoiceSource.SAMPLE_RATE
                if (measured != null && measured - pts > REANCHOR_US) {
                    reanchors++
                    warnSometimes { "audio ${(measured - pts) / 1000}ms ahead of the sample count, re-anchored ($reanchors so far) scid=$scid" }
                    anchorUs = measured
                    anchorFrame = start
                    pts = measured
                }
                if (lastPts != Long.MIN_VALUE && pts <= lastPts) pts = lastPts + 1
                lastPts = pts
                return pts
            }
        }
    }

    private companion object {
        val log = Logger("DirectCapture")
        val SCID_PATTERN = Regex("[0-9a-f]{8}")
        val PLANS = setOf(ShellContract.DIRECT_PLAN_VOICE_CALL, ShellContract.DIRECT_PLAN_SPLIT, ShellContract.DIRECT_PLAN_MESSENGER)
        /** 20 ms at 48 kHz. */
        const val BLOCK = 960
        const val SILENCE_POLL_BLOCKS = 50L
        const val WARN_INTERVAL_MS = 10_000L
        const val REANCHOR_US = 100_000L
        const val JOIN_MS = 1_000L
    }
}
