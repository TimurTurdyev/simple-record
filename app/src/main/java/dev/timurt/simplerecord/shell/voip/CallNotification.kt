package dev.timurt.simplerecord.shell.voip

/**
 * The name a messenger's call notification shows, read from `dumpsys notification --noredact --package <pkg>`.
 * Only a call notification of that package counts; nothing else in the dump is looked at.
 */
object CallNotification {
    private val RECORD = Regex("""^\s*NotificationRecord\(.*\bpkg=(\S+)""")
    private val TITLE = Regex("""^\s*android\.title=\S+ \((.*)\)\s*$""")
    private const val MAX_LENGTH = 80

    private class Record(val ours: Boolean, var call: Boolean) {
        var title: String? = null
        val name: String? get() = title?.takeIf { ours && call }
    }

    fun title(dump: String, pkg: String): String? {
        var record: Record? = null
        for (line in dump.lineSequence()) {
            val header = RECORD.find(line)
            if (header != null) {
                record?.name?.let { return it }
                // WhatsApp and Telegram mark it as a call; some apps only use the call template.
                record = Record(header.groupValues[1] == pkg, "category=call" in line)
                continue
            }
            val r = record?.takeIf { it.ours } ?: continue
            if ("android.template=" in line && "CallStyle" in line) r.call = true
            if (r.title == null) TITLE.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { r.title = it.take(MAX_LENGTH) }
        }
        return record?.name
    }
}
