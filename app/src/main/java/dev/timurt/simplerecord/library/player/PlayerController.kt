package dev.timurt.simplerecord.library.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.library.data.CallParts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Positions are on the joined timeline of all parts of a call. */
data class PlayerState(
    val key: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val error: Boolean = false,
)

/**
 * One player for the list; plays the parts of a call back to back, in mono. With a headset the phone
 * records the two sides into separate channels, which in stereo puts each voice into one ear.
 * Call from the main thread.
 */
class PlayerController(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var player: ExoPlayer? = null
    private var ticker: Job? = null
    private var durations: MutableList<Long?> = mutableListOf()
    private var speed = 1f
    private var skipSilence = false
    private var silences: List<LongRange> = emptyList()
    private var silencesKey: String? = null
    private var loop: LongRange? = null
    private var loopRestart: Job? = null

    /** Applies to the current and next playback. */
    fun setPlayback(speed: Float, skipSilence: Boolean) {
        this.speed = speed
        this.skipSilence = skipSilence
        player?.playbackParameters = PlaybackParameters(speed)
    }

    /** Pauses of the call [key] to jump over when skipping silence; on the joined timeline. */
    fun setSilences(key: String, ranges: List<LongRange>) {
        silencesKey = key
        silences = ranges
    }

    /** Plays [range] of the call over and over, with a breath between rounds, until [endLoop] or another command. */
    fun loop(key: String, parts: List<Uri>, partDurations: List<Long?>, range: LongRange) {
        playFrom(key, parts, partDurations, range.first)
        loop = range
    }

    /** Pauses a running loop; playback without one is left alone. */
    fun endLoop() {
        if (loop == null) return
        clearLoop()
        player?.pause()
    }

    private fun clearLoop() {
        loop = null
        loopRestart?.cancel()
    }

    fun skipBy(deltaMs: Long) {
        clearLoop()
        val s = _state.value
        if (s.key == null) return
        seekTo((s.positionMs + deltaMs).coerceIn(0, maxOf(0, s.durationMs - 1)))
    }

    fun toggle(key: String, parts: List<Uri>, partDurations: List<Long?>) {
        clearLoop()
        val current = _state.value
        when {
            current.key != key -> start(key, parts, partDurations, 0, autoplay = true)
            current.playing -> player?.pause()
            else -> resume()
        }
    }

    /** Starts the call at [positionMs] if another call is loaded, otherwise seeks and plays. */
    fun playFrom(key: String, parts: List<Uri>, partDurations: List<Long?>, positionMs: Long) {
        clearLoop()
        if (_state.value.key != key) {
            start(key, parts, partDurations, positionMs, autoplay = true)
            return
        }
        seekTo(positionMs)
        if (!_state.value.playing) resume()
    }

    /** Moves to [positionMs] without starting playback; loads the call first if another one is loaded. */
    fun cue(key: String, parts: List<Uri>, partDurations: List<Long?>, positionMs: Long) {
        clearLoop()
        if (_state.value.key != key) start(key, parts, partDurations, positionMs, autoplay = false) else seekTo(positionMs)
    }

    fun seekTo(positionMs: Long) {
        val target = CallParts.locate(durations, positionMs)
        player?.seekTo(target.index, target.offsetMs)
        _state.value = _state.value.copy(positionMs = positionMs)
    }

    fun stop() {
        clearLoop()
        ticker?.cancel()
        player?.release()
        player = null
        _state.value = PlayerState()
    }

    private fun start(key: String, parts: List<Uri>, partDurations: List<Long?>, fromMs: Long, autoplay: Boolean) {
        val p = player ?: create().also { player = it }
        durations = partDurations.toMutableList()
        _state.value = PlayerState(key = key, durationMs = durations.sumOf { it ?: 0 }, positionMs = fromMs)
        log.d { "play call with ${parts.size} part(s)" }
        val target = CallParts.locate(durations, fromMs)
        p.setMediaItems(parts.map(MediaItem::fromUri), target.index, target.offsetMs)
        p.playbackParameters = PlaybackParameters(speed)
        p.playWhenReady = autoplay
        p.prepare()
        startTicker()
    }

    private fun resume() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    @OptIn(UnstableApi::class)
    private fun create(): ExoPlayer = ExoPlayer.Builder(context, MonoRenderers(context))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
        .also { it.addListener(listener) }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(playing = isPlaying)
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            val window = Timeline.Window()
            var changed = false
            for (i in 0 until minOf(timeline.windowCount, durations.size)) {
                val ms = timeline.getWindow(i, window).durationMs
                if (ms != C.TIME_UNSET && ms > 0 && durations[i] != ms) {
                    durations[i] = ms
                    changed = true
                }
            }
            if (changed) _state.value = _state.value.copy(durationMs = durations.sumOf { it ?: 0 })
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return
            val p = player ?: return
            loop?.let { range ->
                restartLoop(p, range)
                return
            }
            p.pause()
            p.seekTo(0, 0)
            _state.value = _state.value.copy(playing = false, positionMs = 0)
        }

        override fun onPlayerError(error: PlaybackException) {
            log.w(error) { "playback error ${error.errorCodeName}" }
            _state.value = _state.value.copy(playing = false, error = true)
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                player?.let { p ->
                    val position = CallParts.joined(durations, p.currentMediaItemIndex, p.currentPosition)
                    if (p.playbackState != Player.STATE_ENDED) _state.value = _state.value.copy(positionMs = position)
                    if (p.isPlaying && skipSilence && silencesKey == _state.value.key) {
                        silences.firstOrNull { gap -> position in gap }?.let { gap -> seekTo(gap.last + 1) }
                    }
                    loop?.let { range -> if (p.isPlaying && position >= range.last && loopRestart?.isActive != true) restartLoop(p, range) }
                }
                delay(TICK_MS)
            }
        }
    }

    private fun restartLoop(p: ExoPlayer, range: LongRange) {
        p.pause()
        loopRestart = scope.launch {
            delay(LOOP_BREATH_MS)
            if (loop != range) return@launch
            seekTo(range.first)
            p.play()
        }
    }

    /** Both channels are mixed into one, which Android plays in both ears. */
    @OptIn(UnstableApi::class)
    private class MonoRenderers(context: Context) : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
            return DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(MonoProcessor()))
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
        }
    }

    private companion object {
        val log = Logger("Player")
        // Often enough to catch a pause before much of it plays.
        const val TICK_MS = 100L
        const val LOOP_BREATH_MS = 600L
    }
}
