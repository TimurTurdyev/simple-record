package dev.timurt.simplerecord.detection

import org.junit.Assert.assertEquals
import org.junit.Test

class CallActivityTrackerTest {
    private val events = mutableListOf<CallEvent>()
    private val tracker = CallActivityTracker { events += it }
    private val a = CallInfo("+7001", CallDirection.Incoming, 1L)
    private val b = CallInfo("+7002", CallDirection.Incoming, 2L)

    private val started get() = events.filterIsInstance<CallEvent.ActivityStarted>()
    private val ended get() = events.count { it == CallEvent.ActivityEnded }

    @Test
    fun `single call starts on active and ends on removal`() {
        tracker.update("a", a, CallPhase.Ringing)
        assertEquals(0, events.size)
        tracker.update("a", a, CallPhase.Active)
        tracker.update("a", a, CallPhase.Active)
        assertEquals(listOf(CallEvent.ActivityStarted(a)), events)
        tracker.remove("a")
        assertEquals(1, ended)
    }

    @Test
    fun `second call keeps the activity after the first one ends`() {
        tracker.update("a", a, CallPhase.Active)
        tracker.update("b", b, CallPhase.Ringing)
        tracker.update("a", a, CallPhase.Holding)
        tracker.update("b", b, CallPhase.Active)
        tracker.update("a", a, CallPhase.Ended)
        assertEquals(0, ended)
        tracker.remove("b")
        assertEquals(1, started.size)
        assertEquals(1, ended)
    }

    @Test
    fun `conference merge does not end the activity`() {
        tracker.update("a", a, CallPhase.Active)
        tracker.update("b", b, CallPhase.Holding)
        tracker.update("conf", a, CallPhase.Active)
        tracker.remove("a")
        tracker.remove("b")
        assertEquals(0, ended)
        tracker.remove("conf")
        assertEquals(1, ended)
    }

    @Test
    fun `call that never became active produces nothing`() {
        tracker.update("a", a, CallPhase.Ringing)
        tracker.update("a", a, CallPhase.Ended)
        assertEquals(emptyList<CallEvent>(), events)
    }

    @Test
    fun `only a ringing call left ends the activity`() {
        tracker.update("a", a, CallPhase.Active)
        tracker.update("b", b, CallPhase.Ringing)
        tracker.remove("a")
        assertEquals(1, ended)
        tracker.update("b", b, CallPhase.Active)
        assertEquals(listOf(a, b), started.map { it.call })
    }

    @Test
    fun `parties count the calls of one activity but not the conference over them`() {
        tracker.update("a", a, CallPhase.Active)
        assertEquals(1, tracker.parties)
        tracker.update("b", b, CallPhase.Holding)
        tracker.update("conf", CallInfo(null, CallDirection.Unknown, 3L), CallPhase.Active, conference = true)
        tracker.update("a", a, CallPhase.Active)
        assertEquals(2, tracker.parties)
        listOf("a", "b", "conf").forEach(tracker::remove)
        assertEquals(2, tracker.parties)
        tracker.update("c", a, CallPhase.Active)
        assertEquals(1, tracker.parties)
    }

    @Test
    fun `untracked call opens no activity and is reported once`() {
        val events = mutableListOf<CallEvent>()
        val tracker = CallActivityTracker(isTracked = { it.route != CallRoute.Messenger }) { events += it }
        val chat = CallInfo(null, CallDirection.Incoming, 3L, CallRoute.Messenger, "com.whatsapp")
        tracker.update("chat", chat, CallPhase.Ringing)
        tracker.update("chat", chat, CallPhase.Active)
        tracker.update("chat", chat, CallPhase.Active)
        assertEquals(listOf(CallEvent.Ignored(chat)), events)
        assertEquals(false, tracker.isInActivity)
        tracker.remove("chat")
        assertEquals(listOf(CallEvent.Ignored(chat)), events)
    }

    @Test
    fun `cellular call over an untracked one is recorded and ends on its own`() {
        val events = mutableListOf<CallEvent>()
        val tracker = CallActivityTracker(isTracked = { it.route != CallRoute.Messenger }) { events += it }
        val chat = CallInfo(null, CallDirection.Incoming, 3L, CallRoute.Messenger, "com.whatsapp")
        tracker.update("chat", chat, CallPhase.Active)
        tracker.update("a", a, CallPhase.Active)
        tracker.update("chat", chat, CallPhase.Holding)
        assertEquals(listOf(CallEvent.Ignored(chat), CallEvent.ActivityStarted(a)), events)
        assertEquals(1, tracker.parties)
        tracker.remove("a")
        assertEquals(CallEvent.ActivityEnded, events.last())
        tracker.update("chat", chat, CallPhase.Active)
        assertEquals(3, events.size)
    }

    @Test
    fun `activity starts over when a messenger call leaves a cellular one behind`() {
        val messenger = CallInfo(null, CallDirection.Unknown, 3L, CallRoute.Messenger, "com.whatsapp")
        tracker.update("voip", messenger, CallPhase.Active)
        tracker.update("b", b, CallPhase.Active)
        tracker.remove("voip")
        assertEquals(listOf(CallEvent.ActivityStarted(messenger), CallEvent.ActivityEnded, CallEvent.ActivityStarted(b)), events)
        tracker.remove("b")
        assertEquals(2, ended)
    }
}
