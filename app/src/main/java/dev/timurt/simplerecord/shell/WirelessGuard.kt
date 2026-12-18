package dev.timurt.simplerecord.shell

import dev.timurt.simplerecord.core.logging.Logger

/**
 * Runs in the shell process. Android turns wireless debugging off on every Wi-Fi change;
 * the guard turns it back on, optionally only in networks where the user enabled it once.
 */
internal class WirelessGuard(private val onLearned: (String) -> Unit) {
    @Volatile var enabled = false
        private set
    @Volatile var restores = 0
        private set
    @Volatile var lastRestoreAt = 0L
        private set
    val knownCount: Int get() = synchronized(known) { known.size }
    /** Connected to Wi-Fi, but neither `cmd wifi status` nor `dumpsys wifi` said which network: debugging stays off. */
    @Volatile var networkUnknown = false
        private set
    private val warned = HashSet<String>()
    private var lastDumpAt = 0L
    private var lastDump: String? = null
    @Volatile private var knownOnly = true
    private val known = HashSet<String>()
    private var lastOn: Boolean? = null
    private var selfEnabled = false
    private var started = false

    fun configure(enabled: Boolean, knownOnly: Boolean, networks: Array<String>) {
        synchronized(known) {
            known.clear()
            known.addAll(networks)
        }
        this.knownOnly = knownOnly
        this.enabled = enabled
        log.i { "guard enabled=$enabled knownOnly=$knownOnly networks=${networks.size}" }
        // Started only once the app has sent its list, so a learned network always has someone to report to.
        synchronized(this) {
            if (!started) {
                started = true
                Thread({ loop() }, "wireless-guard").apply { isDaemon = true }.start()
            }
        }
    }

    private fun loop() {
        while (true) {
            runCatching { tick() }.onFailure { log.w(it) { "guard check failed" } }
            Thread.sleep(POLL_MS)
        }
    }

    private fun tick() {
        val on = readSetting() == "1"
        val previous = lastOn
        lastOn = on
        if (on) {
            // On at start or switched on by the user (not by us): remember this network as trusted.
            if ((previous == null || previous == false) && !selfEnabled) learnCurrentNetwork()
            selfEnabled = false
            return
        }
        if (!enabled) return
        val ssid = currentSsid()
        // Not on Wi-Fi: nothing to restore. On Wi-Fi we could not name: only "any network" allows it.
        if (ssid == null && (!networkUnknown || knownOnly)) {
            if (networkUnknown && previous != false) log.i { "network not recognized, leaving wireless debugging off" }
            return
        }
        val trusted = ssid != null && synchronized(known) { ssid in known }
        if (knownOnly && !trusted) {
            if (previous != false) log.i { "wireless debugging off in an unknown network, leaving it off" }
            return
        }
        // A cached dump may still name the network from before the switch that turned debugging off.
        if (currentSsid(fresh = true) != ssid) {
            log.i { "network changed while checking, deciding on the next tick" }
            return
        }
        log.i { "wireless debugging was turned off, turning it back on" }
        selfEnabled = true
        writeSetting("1")
        restores++
        lastRestoreAt = System.currentTimeMillis()
    }

    // A provider call costs a binder transaction; spawning `settings` cost a whole process every 10 s.
    private fun readSetting(): String? = runCatching { ProviderCall.getGlobal(ADB_WIFI) }
        .getOrElse { ShellCommands.runQuiet("settings", "get", "global", ADB_WIFI)?.trim() }

    private fun writeSetting(value: String) {
        runCatching { ProviderCall.putGlobal(ADB_WIFI, value) }
            .onFailure { ShellCommands.runQuiet("settings", "put", "global", ADB_WIFI, value) }
    }

    private fun learnCurrentNetwork() {
        val ssid = currentSsid(fresh = true) ?: return
        val added = synchronized(known) { known.add(ssid) }
        if (added) {
            log.i { "network learned as trusted" }
            onLearned(ssid)
        }
    }

    private fun currentSsid(fresh: Boolean = false): String? {
        val status = ShellCommands.runQuiet("cmd", "wifi", "status")
        status?.let(WifiStatus::ssidFromCmd)?.let { networkUnknown = false; return it }
        if (status != null && WifiStatus.saysDisconnected(status)) {
            networkUnknown = false
            return null
        }
        warnOnce(if (status == null) "cmd wifi status failed" else "cmd wifi status has no network line")
        val dump = dumpsysWifi(fresh)
        dump?.let(WifiStatus::ssidFromDumpsys)?.let { networkUnknown = false; return it }
        if (dump != null && WifiStatus.dumpsysSaysDisconnected(dump)) {
            networkUnknown = false
            return null
        }
        warnOnce(if (dump == null) "dumpsys wifi failed" else "dumpsys wifi has no network line")
        networkUnknown = true
        return null
    }

    /** Heavy: at most once a minute unless [fresh], only on firmwares where `cmd wifi status` says nothing usable. */
    private fun dumpsysWifi(fresh: Boolean): String? {
        val now = System.currentTimeMillis()
        if (!fresh && now - lastDumpAt < DUMP_INTERVAL_MS) return lastDump
        lastDumpAt = now
        lastDump = ShellCommands.runQuiet("dumpsys", "wifi")
        return lastDump
    }

    private fun warnOnce(kind: String) {
        if (warned.add(kind)) log.w { "$kind, the network is not recognized" }
    }

    private companion object {
        val log = Logger("WirelessGuard")
        const val ADB_WIFI = "adb_wifi_enabled"
        const val POLL_MS = 10_000L
        const val DUMP_INTERVAL_MS = 60_000L
    }
}
