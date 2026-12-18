package dev.timurt.simplerecord.transcription.audio

/**
 * Stereo to mono. Most calls come with the same sound in both channels, and averaging keeps them as they are.
 * Some calls come with each side in its own channel: there averaging halves every voice, so the channels are summed.
 */
object Downmix {
    /** Mixes [frames] interleaved frames of [channels] from [input] into mono. */
    fun toMono(input: FloatArray, frames: Int, channels: Int): FloatArray {
        if (channels == 1) return input.copyOf(frames)
        val gain = if (channels == 2 && separate(input, frames)) 1f else 1f / channels
        return FloatArray(frames) { i ->
            var sum = 0f
            for (c in 0 until channels) sum += input[i * channels + c]
            (sum * gain).coerceIn(-1f, 1f)
        }
    }

    /** One channel of [frames] interleaved frames. */
    fun channel(input: FloatArray, frames: Int, channels: Int, index: Int): FloatArray =
        FloatArray(frames) { i -> input[i * channels + index] }

    /** The two channels carry different sound: their difference is not small next to the sound itself. */
    fun separate(input: FloatArray, frames: Int): Boolean = Separation().apply { add(input, frames) }.let { it.diff > it.both * SAME_RATIO }

    /** Energy of both channels and of their difference, summed over stereo buffers. */
    class Separation {
        var both = 0.0
            private set
        var diff = 0.0
            private set
        var frames = 0L
            private set

        fun add(input: FloatArray, count: Int) {
            for (i in 0 until count) {
                val l = input[2 * i]
                val r = input[2 * i + 1]
                both += l * l + r * r
                diff += (l - r) * (l - r)
            }
            frames += count
        }

        /**
         * Each side of the call in its own channel. Then one side speaking alone makes the difference as loud as the
         * sound; a mixed recording keeps it near zero. Silence says nothing, so it counts as mixed.
         */
        val split: Boolean get() = both > frames * SILENCE && diff > both * SPLIT_RATIO
    }

    // The codec stores stereo jointly, so identical channels come back a little apart; 1% of energy is -20 dB.
    private const val SAME_RATIO = 0.01
    // Measured on separated calls: the difference holds all of the energy, the channels do not correlate.
    private const val SPLIT_RATIO = 0.3
    // -60 dBFS per sample in both channels together.
    private const val SILENCE = 1e-6
}
