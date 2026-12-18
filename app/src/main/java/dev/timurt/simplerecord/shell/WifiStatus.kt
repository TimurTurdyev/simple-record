package dev.timurt.simplerecord.shell

/** Reads the current network from `cmd wifi status` or, where that is missing or different, `dumpsys wifi`. */
internal object WifiStatus {
    private val CMD_SSID = Regex("""Wifi is connected to "([^"]*)"""")
    private val CMD_DISCONNECTED = Regex("""Wifi is (disconnected|not connected|disabled)""", RegexOption.IGNORE_CASE)
    private val DUMPSYS_SSID = Regex("""mWifiInfo SSID: "([^"]*)"""")
    private val DUMPSYS_DISCONNECTED = Regex("""mWifiInfo SSID: <unknown ssid>""")
    private const val UNKNOWN_SSID = "<unknown ssid>"

    /** SSID of the connected network, or null when the text names none. */
    fun ssidFromCmd(status: String): String? = CMD_SSID.find(status)?.groupValues?.get(1)?.takeIf(::usable)

    fun saysDisconnected(status: String): Boolean = CMD_DISCONNECTED.containsMatchIn(status)

    fun ssidFromDumpsys(dump: String): String? = DUMPSYS_SSID.find(dump)?.groupValues?.get(1)?.takeIf(::usable)

    fun dumpsysSaysDisconnected(dump: String): Boolean = DUMPSYS_DISCONNECTED.containsMatchIn(dump)

    private fun usable(ssid: String) = ssid.isNotBlank() && ssid != UNKNOWN_SSID
}
