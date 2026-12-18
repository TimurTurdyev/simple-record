package dev.timurt.simplerecord.shell.voip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallNotificationTest {
    private fun record(pkg: String, category: String, title: String, style: String = if (category == "msg") "MessagingStyle" else "CallStyle") = """
    NotificationRecord(0x0a1b2c3d: pkg=$pkg user=UserHandle{0} id=7 tag=null importance=4 key=0|$pkg|7|null|10398: Notification(channel=calls shortcut=null contentView=null vibrate=null sound=null defaults=0 flags=ONGOING_EVENT|NO_CLEAR color=0xff25d366 category=$category actions=2 vis=PRIVATE))
          uid=10398 userId=0
          extras={
            android.title=String ($title)
            android.text=String (Ongoing voice call)
            android.template=String (android.app.Notification${'$'}$style)
          }
    """.trimIndent()

    @Test
    fun `takes the title of the call notification of that app`() {
        val dump = record("com.whatsapp", "msg", "Group chat") + "\n" + record("com.whatsapp", "call", "Иван Петров")
        assertEquals("Иван Петров", CallNotification.title(dump, "com.whatsapp"))
    }

    @Test
    fun `ignores other apps and message notifications`() {
        assertNull(CallNotification.title(record("org.telegram.messenger", "call", "Мария"), "com.whatsapp"))
        assertNull(CallNotification.title(record("com.whatsapp", "msg", "Мария"), "com.whatsapp"))
    }

    @Test
    fun `call template counts without the category`() {
        assertEquals("Мария", CallNotification.title(record("org.thoughtcrime.securesms", "status", "Мария"), "org.thoughtcrime.securesms"))
    }

    @Test
    fun `a title with brackets keeps them`() {
        assertEquals("Иван (работа)", CallNotification.title(record("com.whatsapp", "call", "Иван (работа)"), "com.whatsapp"))
    }
}
