package dev.timurt.simplerecord.library.imports

import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.library.imports.CallLogMatch.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class CallLogMatchTest {
    private val minute = 60_000L
    private val t0 = 1_784_000_000_000L
    private val mom = LogCall(t0, 5 * minute, "+79000001234", CallDirection.Incoming)
    private val boss = LogCall(t0 + 30 * minute, 2 * minute, "+79000007654", CallDirection.Outgoing)
    private val log = listOf(mom, boss)

    @Test
    fun `picks the call the file fits among several`() {
        assertEquals(Result.Found(mom), CallLogMatch.match(t0 + 20_000, 0, 5 * minute - 15_000, null, log))
        assertEquals(Result.Found(boss), CallLogMatch.match(t0 + 31 * minute, 0, 2 * minute, null, log))
    }

    @Test
    fun `without a time in the name the file's mtime minus its length is the start`() {
        assertEquals(Result.Found(boss), CallLogMatch.match(null, boss.startedAtMs + 2 * minute + 5_000, 2 * minute, null, log))
    }

    @Test
    fun `outside the tolerances nothing is picked`() {
        assertEquals(Result.None, CallLogMatch.match(t0 + 4 * minute, 0, 5 * minute, null, log))
        assertEquals(Result.None, CallLogMatch.match(t0, 0, 7 * minute, null, log))
        assertEquals(Result.None, CallLogMatch.match(t0, 0, 5 * minute, "+79990000000", log))
    }

    @Test
    fun `two fitting calls give none rather than a wrong number`() {
        val twin = LogCall(t0 + 2 * minute, 5 * minute, "+79000005555", CallDirection.Incoming)
        assertEquals(Result.Ambiguous, CallLogMatch.match(t0 + minute, 0, 5 * minute, null, log + twin))
        assertEquals(Result.Found(mom), CallLogMatch.match(t0 + minute, 0, 5 * minute, "89000001234", log + twin))
    }

    @Test
    fun `a call we recorded ourselves is reported, not matched`() {
        val result = CallLogMatch.match(t0, 0, 5 * minute, null, log) { it == mom }
        assertEquals(Result.OwnRecording(mom), result)
    }
}
