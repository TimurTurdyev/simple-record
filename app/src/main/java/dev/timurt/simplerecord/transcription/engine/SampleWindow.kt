package dev.timurt.simplerecord.transcription.engine

/** Keeps the last [capacity] samples of a stream addressed by absolute sample index; the stream starts at [origin]. */
class SampleWindow(private val capacity: Int, private val origin: Long = 0) {
    private val ring = FloatArray(capacity)

    /** Absolute index one past the last appended sample. */
    var end = origin
        private set

    val start: Long get() = maxOf(origin, end - capacity)

    fun append(samples: FloatArray) {
        var from = maxOf(0, samples.size - capacity)
        end += from
        while (from < samples.size) {
            val at = (end % capacity).toInt()
            val n = minOf(capacity - at, samples.size - from)
            samples.copyInto(ring, at, from, from + n)
            from += n
            end += n
        }
    }

    /** Samples in [from, to), clamped to what is still held. */
    fun slice(from: Long, to: Long): FloatArray {
        val a = maxOf(from, start)
        val b = minOf(to, end)
        if (b <= a) return FloatArray(0)
        return FloatArray((b - a).toInt()) { ring[((a + it) % capacity).toInt()] }
    }
}
