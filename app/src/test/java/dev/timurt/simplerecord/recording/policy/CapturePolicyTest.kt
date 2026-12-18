package dev.timurt.simplerecord.recording.policy

import dev.timurt.simplerecord.detection.CallRoute
import dev.timurt.simplerecord.recording.policy.CaptureDecision.Record
import dev.timurt.simplerecord.recording.policy.CaptureDecision.Skip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturePolicyTest {
    private val scrcpy = CapturePrefs(engine = CaptureEngine.Scrcpy)
    private val direct = scrcpy.copy(engine = CaptureEngine.Direct)
    private val directSplit = direct.copy(cellularSource = CellularSource.Split)
    private val android11 = 30
    private val android13 = 33
    private val android14 = 34

    private fun plan(route: CallRoute, prefs: CapturePrefs, sdk: Int) =
        (CapturePolicy.decide(route, prefs, sdk) as Record).plan

    @Test
    fun `cellular call follows the engine and the source`() {
        assertEquals(CapturePlan.ScrcpyVoiceCall, plan(CallRoute.Cellular, scrcpy, android11))
        assertEquals(CapturePlan.DirectVoiceCall, plan(CallRoute.Cellular, direct, android11))
        assertEquals(CapturePlan.DirectSplit, plan(CallRoute.Cellular, directSplit, android11))
        assertNull((CapturePolicy.decide(CallRoute.Cellular, direct, android11) as Record).note)
    }

    @Test
    fun `split sources with scrcpy fall back to its voice call and say why`() {
        val decision = CapturePolicy.decide(CallRoute.Cellular, scrcpy.copy(cellularSource = CellularSource.Split), android14)
        assertEquals(CapturePlan.ScrcpyVoiceCall, (decision as Record).plan)
        assertNotNull(decision.note)
    }

    @Test
    fun `wifi calling as an ordinary call is recorded like a cellular one`() {
        assertEquals(CapturePlan.ScrcpyVoiceCall, plan(CallRoute.WifiCalling, scrcpy, android14))
        assertEquals(CapturePlan.DirectSplit, plan(CallRoute.WifiCalling, directSplit, android11))
    }

    @Test
    fun `wifi calling as a messenger needs Android 14 and otherwise goes as cellular`() {
        val asMessenger = direct.copy(wifiCallingSource = WifiCallingSource.Messenger)
        assertEquals(CapturePlan.DirectMessenger, plan(CallRoute.WifiCalling, asMessenger, android14))
        val old = CapturePolicy.decide(CallRoute.WifiCalling, asMessenger, android13)
        assertEquals(CapturePlan.DirectVoiceCall, (old as Record).plan)
        assertNotNull(old.note)
        assertEquals(CapturePlan.DirectMessenger, plan(CallRoute.WifiCalling, scrcpy.copy(wifiCallingSource = WifiCallingSource.Messenger), android14))
    }

    @Test
    fun `messenger call uses its own plan with any engine from Android 14`() {
        assertEquals(CapturePlan.DirectMessenger, plan(CallRoute.Messenger, scrcpy, android14))
        assertEquals(CapturePlan.DirectMessenger, plan(CallRoute.Messenger, directSplit, android14))
        assertTrue(CapturePolicy.tracks(CallRoute.Messenger, scrcpy, android14))
    }

    @Test
    fun `messenger call below Android 14 is skipped for the version`() {
        assertEquals(Skip(SkipReason.NeedsAndroid14), CapturePolicy.decide(CallRoute.Messenger, direct, android13))
        assertEquals(Skip(SkipReason.NeedsAndroid14), CapturePolicy.decide(CallRoute.Messenger, scrcpy, android11))
        assertFalse(CapturePolicy.tracks(CallRoute.Messenger, direct, android13))
    }

    @Test
    fun `by default calls go to the own capture and messengers are recorded`() {
        assertEquals(CapturePlan.DirectVoiceCall, plan(CallRoute.Cellular, CapturePrefs(), android14))
        assertEquals(CapturePlan.DirectMessenger, plan(CallRoute.Messenger, CapturePrefs(), android14))
    }

    @Test
    fun `messengers turned off are skipped, below Android 14 for the version`() {
        val off = direct.copy(recordMessengers = false)
        assertEquals(Skip(SkipReason.MessengersOff), CapturePolicy.decide(CallRoute.Messenger, off, android14))
        assertEquals(Skip(SkipReason.NeedsAndroid14), CapturePolicy.decide(CallRoute.Messenger, off, android11))
        assertFalse(CapturePolicy.tracks(CallRoute.Messenger, off, android14))
        assertTrue(CapturePolicy.tracks(CallRoute.Cellular, off, android14))
    }
}
