package dev.timurt.simplerecord.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiStatusTest {
    @Test
    fun `aosp status names the network`() {
        val status = """
            Wifi is enabled
            Wifi scanning is only available when wifi is enabled
            ==== Primary ClientModeManager instance ====
            Wifi is connected to "Home 5G"
            WifiInfo: SSID: "Home 5G", BSSID: 02:00:00:00:00:00, MAC: 02:00:00:00:00:00, Supplicant state: COMPLETED
        """.trimIndent()
        assertEquals("Home 5G", WifiStatus.ssidFromCmd(status))
        assertFalse(WifiStatus.saysDisconnected(status))
    }

    @Test
    fun `disconnected status has no network and says so`() {
        val status = "Wifi is enabled\nWifi is not connected"
        assertNull(WifiStatus.ssidFromCmd(status))
        assertTrue(WifiStatus.saysDisconnected(status))
        assertTrue(WifiStatus.saysDisconnected("Wifi is disabled"))
    }

    @Test
    fun `garbage and hidden names give nothing`() {
        assertNull(WifiStatus.ssidFromCmd("cmd: Can't find service: wifi"))
        assertNull(WifiStatus.ssidFromCmd(""))
        assertNull(WifiStatus.ssidFromCmd("Wifi is connected to \"<unknown ssid>\""))
        assertFalse(WifiStatus.saysDisconnected("cmd: Can't find service: wifi"))
    }

    @Test
    fun `dumpsys fallback`() {
        val dump = "mNetworkInfo [type: WIFI]\nmWifiInfo SSID: \"Dacha\", BSSID: 1c:2b:3a:4d:5e:6f, MAC: 02:00:00:00:00:00, Supplicant state: COMPLETED"
        assertEquals("Dacha", WifiStatus.ssidFromDumpsys(dump))
        val off = "mWifiInfo SSID: <unknown ssid>, BSSID: <none>, Supplicant state: DISCONNECTED"
        assertNull(WifiStatus.ssidFromDumpsys(off))
        assertTrue(WifiStatus.dumpsysSaysDisconnected(off))
    }
}
