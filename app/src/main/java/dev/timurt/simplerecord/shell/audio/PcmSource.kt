package dev.timurt.simplerecord.shell.audio

import android.media.AudioRecord
import android.media.AudioTimestamp

/** One AudioRecord of the own capture. The capture thread owns it: reads, then [close]s it; [interrupt] may come from any thread. */
internal open class PcmSource(private val record: AudioRecord, val channels: Int, val name: String) : AutoCloseable {
    val bufferBytes: Int get() = record.bufferSizeInFrames * channels * 2

    fun start() {
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "$name did not start recording" }
    }

    /** Blocks until [frames] frames are in [buffer]; fewer after [interrupt], a negative AudioRecord error code on failure. */
    fun read(buffer: ShortArray, frames: Int): Int {
        val total = frames * channels
        var done = 0
        while (done < total) {
            val n = record.read(buffer, done, total - done)
            if (n < 0) return n
            if (n == 0) break
            done += n
        }
        return done / channels
    }

    fun timestamp(out: AudioTimestamp): Boolean =
        record.getTimestamp(out, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS

    /** Whether Android feeds this capture zeros because another one took priority; a binder call, so not per block. */
    fun silenced(): Boolean = runCatching { record.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)

    fun interrupt() {
        runCatching { record.stop() }
    }

    override fun close() {
        record.release()
    }
}
