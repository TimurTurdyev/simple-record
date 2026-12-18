package dev.timurt.simplerecord.ui

/** Separator between facts on one line: time, length, number. */
const val SEP = "  \u00b7  "

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * A title the Mac made up, like "Созвон 19.10.2026 15:00 (Телемост)", without the date and time the screen shows anyway:
 * "Созвон · Телемост". A title the user wrote stays as it is.
 */
fun shortTitle(title: String): String {
    val bare = title.replace(AUTO_STAMP, "").trim()
    if (bare == title.trim()) return title
    val app = AUTO_APP.matchEntire(bare)
    val short = if (app != null) listOf(app.groupValues[1].trim(), app.groupValues[2].trim()).filter(String::isNotEmpty).joinToString(SEP) else bare
    return short.ifEmpty { title }
}

private val AUTO_STAMP = Regex("""\s*\d{1,2}\.\d{1,2}\.\d{4}\s+\d{1,2}:\d{2}""")
private val AUTO_APP = Regex("""(.*?)\s*\((.+)\)""")
