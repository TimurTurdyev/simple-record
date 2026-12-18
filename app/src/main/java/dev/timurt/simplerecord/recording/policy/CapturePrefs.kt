package dev.timurt.simplerecord.recording.policy

/** Who captures call audio: scrcpy-server or our own AudioRecord in the shell process. */
enum class CaptureEngine { Scrcpy, Direct }

/** [Split] records each side from its own source; on some phones the second source mutes the first. */
enum class CellularSource { VoiceCall, Split }

enum class WifiCallingSource { VoiceCall, Messenger }

data class CapturePrefs(
    val engine: CaptureEngine = CaptureEngine.Direct,
    val cellularSource: CellularSource = CellularSource.VoiceCall,
    val wifiCallingSource: WifiCallingSource = WifiCallingSource.VoiceCall,
    val recordMessengers: Boolean = true,
)
