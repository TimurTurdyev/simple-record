package dev.timurt.simplerecord.transcription.voice

import kotlin.math.sqrt

/** The other side's voice in one call, averaged over its speech; [seconds] of speech went into it. */
class VoicePrint(val key: String, val number: String?, val vector: FloatArray, val seconds: Double)

/**
 * Whether the voice of a call is the voice the same number had before, or whose voice it is like. It tells a
 * stranger from a known person; a good voice clone passes, so the result is worded as "like" or "not like".
 */
object VoiceCheck {
    sealed interface Verdict {
        /** Like the voice this number had in earlier calls. */
        data class Same(val similarity: Float) : Verdict
        /** Not like it: someone else speaks from this number, or it is not the person it claims to be. */
        data class NotSame(val similarity: Float, val calls: Int) : Verdict
        /** The number has no voice of its own yet, or it is not this one, but the voice is like [number]'s. */
        data class LooksLike(val number: String, val similarity: Float) : Verdict
    }

    /**
     * [own] is the call, [all] every print the phone has. Earlier calls of the same number come first; with none,
     * or with a voice unlike them, the closest other number is named when it stands out.
     */
    fun verdict(own: VoicePrint, all: List<VoicePrint>): Verdict? {
        if (own.seconds < MIN_OWN_SECONDS) return null
        val others = all.filter { it.key != own.key && it.number != null && it.seconds > 0 }
        val byNumber = others.groupBy { it.number!! }.filterValues { prints -> prints.sumOf { it.seconds } >= MIN_PROFILE_SECONDS }
        val scores = byNumber.mapValues { (_, prints) -> cosine(own.vector, profile(prints)) }
        val mine = own.number?.let { scores[it] }
        if (mine != null && mine >= SAME_AT) return Verdict.Same(mine)
        val best = scores.filterKeys { it != own.number }.entries.sortedByDescending { it.value }
        val top = best.firstOrNull()
        val clear = top != null && top.value >= LIKE_AT && (best.getOrNull(1)?.value ?: 0f) <= top.value - LIKE_MARGIN
        if (clear) return Verdict.LooksLike(top!!.key, top.value)
        if (mine != null && mine < DIFFERENT_BELOW) return Verdict.NotSame(mine, byNumber.getValue(own.number!!).size)
        return null
    }

    /** Prints of one number weighed by their speech, so a long call counts more than a "hello". */
    private fun profile(prints: List<VoicePrint>): FloatArray {
        val out = FloatArray(prints.first().vector.size)
        for (p in prints) for (i in out.indices) out[i] += p.vector[i] * p.seconds.toFloat()
        return normalized(out)
    }

    fun normalized(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0 } ?: return v
        return FloatArray(v.size) { v[it] / n }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot
    }

    // Measured on the phone's calls with averaged prints: the same person 0.87, different people at most 0.45.
    private const val SAME_AT = 0.6f
    private const val DIFFERENT_BELOW = 0.45f
    private const val LIKE_AT = 0.65f
    private const val LIKE_MARGIN = 0.1f
    const val MIN_OWN_SECONDS = 8.0
    private const val MIN_PROFILE_SECONDS = 16.0
}
