package dev.timurt.simplerecord.shell.audio

import dev.timurt.simplerecord.shell.ShellContract

/**
 * Builds the interleaved blocks of the own capture. One source passes as is. With two mono sources the left one
 * sets the pace and the right one goes through a small jitter buffer: a side that is late or silent becomes zeros,
 * a side that runs ahead loses its oldest samples, so the two never drift apart.
 * [pushRight] may run on another thread than [mix].
 */
internal class PcmMixer(private val leftChannels: Int, private val hasRight: Boolean) {
    init {
        require(leftChannels == 1 || !hasRight) { "a right side goes only with a mono left one" }
    }

    val channels: Int = if (hasRight) 2 else leftChannels

    private val fifo = ShortArray(if (hasRight) FIFO_CAPACITY else 0)
    private var head = 0
    private var size = 0
    private var primed = false

    /** Samples of the right side dropped because it ran ahead, for the summary. */
    var droppedRight = 0L
        private set

    fun pushRight(pcm: ShortArray, frames: Int) = synchronized(this) {
        for (i in 0 until frames) {
            if (size == fifo.size) {
                head = (head + 1) % fifo.size
                size--
                droppedRight++
            }
            fifo[(head + size) % fifo.size] = pcm[i]
            size++
        }
    }

    /** Puts [frames] frames into [out]: the left block as is, or interleaved with the right side. Returns PCM_FLAG_GAP or 0. */
    fun mix(left: ShortArray, frames: Int, out: ShortArray): Int {
        if (!hasRight) {
            left.copyInto(out, 0, 0, frames * leftChannels)
            return 0
        }
        synchronized(this) {
            if (size > frames * MAX_BLOCKS) {
                val drop = size - frames * PRIME_BLOCKS
                head = (head + drop) % fifo.size
                size -= drop
                droppedRight += drop
            }
            if (!primed && size >= frames * PRIME_BLOCKS) primed = true
            val take = if (primed) minOf(size, frames) else 0
            for (i in 0 until frames) {
                out[2 * i] = left[i]
                out[2 * i + 1] = if (i < take) fifo[(head + i) % fifo.size] else 0
            }
            head = (head + take) % fifo.size
            size -= take
            if (take == frames) return 0
            // Ran dry: wait for a cushion again instead of a click on every block.
            primed = false
            return ShellContract.PCM_FLAG_GAP
        }
    }

    private companion object {
        const val FIFO_CAPACITY = 48_000
        const val PRIME_BLOCKS = 2
        const val MAX_BLOCKS = 8
    }
}
