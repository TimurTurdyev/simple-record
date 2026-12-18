package dev.timurt.simplerecord.library.player

import android.content.Context
import android.net.Uri
import android.util.LruCache
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.sqrt

/** Loudness of a recording in [STEP_MS] steps over all its parts: the player's wave and its silence skipping. */
class Waveform(val levels: FloatArray) {
    val durationMs: Long get() = levels.size * STEP_MS

    /**
     * Pauses of at least [minMs] as ranges to jump over; [marginMs] of quiet is kept at both ends so
     * speech does not start or stop abruptly. Speech is anything well above the recording's own noise floor.
     */
    fun silences(minMs: Long = MIN_SILENCE_MS, marginMs: Long = MARGIN_MS): List<LongRange> {
        if (levels.isEmpty()) return emptyList()
        val floor = levels.sorted()[levels.size / 5]
        val threshold = maxOf(floor * FLOOR_RATIO, MIN_SPEECH_LEVEL)
        val result = ArrayList<LongRange>()
        var quietFrom = -1
        for (i in 0..levels.size) {
            val speech = i == levels.size || levels[i] >= threshold
            if (!speech) {
                if (quietFrom < 0) quietFrom = i
                continue
            }
            if (quietFrom >= 0) {
                val from = quietFrom * STEP_MS + marginMs
                val to = i * STEP_MS - marginMs
                // Trailing silence is not skipped: playback just ends there.
                if (i < levels.size && to - from >= minMs - 2 * marginMs && to > from) result += from until to
                quietFrom = -1
            }
        }
        return result
    }

    companion object {
        const val STEP_MS = 50L
        const val MIN_SILENCE_MS = 1_000L
        const val MARGIN_MS = 250L
        // About 10 dB above the noise floor.
        const val FLOOR_RATIO = 3f
        const val MIN_SPEECH_LEVEL = 0.004f
    }
}

/** Decodes recordings into [Waveform]s; keeps recent ones in memory and every one on disk. */
class WaveformLoader(private val context: Context, private val dispatchers: AppDispatchers) {
    private val memory = LruCache<String, Waveform>(8)
    private val dir = File(context.cacheDir, "waves")

    /** [durationMs] is what the list knows; a shorter wave means the file is still being written and is not kept. */
    suspend fun load(key: String, parts: List<Uri>, durationMs: Long?): Waveform? = withContext(dispatchers.io) {
        memory.get(key)?.let { return@withContext it }
        val file = File(dir, key.substringBeforeLast('.') + ".wave")
        read(file)?.let { return@withContext it.also { memory.put(key, it) } }
        val wave = decode(parts) ?: return@withContext null
        if (durationMs == null || wave.durationMs >= durationMs - COMPLETE_SLACK_MS) {
            write(file, wave)
            memory.put(key, wave)
        }
        wave
    }

    private fun decode(parts: List<Uri>): Waveform? = runCatching {
        val started = System.currentTimeMillis()
        val reader = CallAudioReader(context, RATE)
        val levels = ArrayList<Float>()
        val step = (RATE * Waveform.STEP_MS / 1000).toInt()
        var sum = 0.0
        var count = 0
        for (part in parts) {
            reader.read(part) { chunk ->
                for (s in chunk) {
                    sum += s * s
                    if (++count == step) {
                        levels += sqrt(sum / count).toFloat()
                        sum = 0.0
                        count = 0
                    }
                }
                true
            }
        }
        if (count > 0) levels += sqrt(sum / count).toFloat()
        log.d { "wave of ${levels.size * Waveform.STEP_MS / 1000} s in ${System.currentTimeMillis() - started} ms" }
        Waveform(levels.toFloatArray())
    }.onFailure { log.w(it) { "cannot build the wave" } }.getOrNull()

    private fun read(file: File): Waveform? = runCatching {
        if (!file.exists()) return null
        DataInputStream(file.inputStream().buffered()).use { input ->
            Waveform(FloatArray(input.readInt()) { input.readFloat() })
        }
    }.getOrNull()

    private fun write(file: File, wave: Waveform) {
        runCatching {
            dir.mkdirs()
            DataOutputStream(file.outputStream().buffered()).use { out ->
                out.writeInt(wave.levels.size)
                wave.levels.forEach(out::writeFloat)
            }
        }.onFailure { log.w(it) { "cannot cache the wave" } }
    }

    private companion object {
        val log = Logger("Waveform")
        const val RATE = 8_000
        const val COMPLETE_SLACK_MS = 1_000L
    }
}
