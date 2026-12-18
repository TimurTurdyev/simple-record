package dev.timurt.simplerecord.shell.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import androidx.annotation.RequiresApi
import android.os.Build
import dev.timurt.simplerecord.core.logging.Logger

/**
 * What messengers play as USAGE_VOICE_COMMUNICATION, captured through a hidden AudioPolicy, mono at 48 kHz.
 * The policy reroutes that playback, so it is removed on every way out. Follows scrcpy v4.0 AudioPlaybackCapture (Apache-2.0).
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal class PlaybackSource private constructor(record: AudioRecord, private val policy: Any) : PcmSource(record, 1, "playback") {

    override fun close() {
        try {
            super.close()
        } finally {
            unregister(policy)
        }
    }

    companion object {
        private val log = Logger("ShellAudio")
        private val ruleClass by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule") }
        private val ruleBuilderClass by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder") }
        private val mixClass by lazy { Class.forName("android.media.audiopolicy.AudioMix") }
        private val mixBuilderClass by lazy { Class.forName("android.media.audiopolicy.AudioMix\$Builder") }
        private val policyClass by lazy { Class.forName("android.media.audiopolicy.AudioPolicy") }
        private val policyBuilderClass by lazy { Class.forName("android.media.audiopolicy.AudioPolicy\$Builder") }

        fun open(): PlaybackSource {
            val context = ShellWorkarounds.context
            val mix = buildMix()
            val policy = policyBuilderClass.getConstructor(Context::class.java).newInstance(context)
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policy, mix)
            val built = policyBuilderClass.getMethod("build").invoke(policy)!!
            val result = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", policyClass)
                .apply { isAccessible = true }.invoke(null, built) as Int
            check(result == 0) { "registerAudioPolicy returned $result" }
            try {
                val record = policyClass.getMethod("createAudioRecordSink", mixClass).invoke(built, mix) as AudioRecord
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    throw UnsupportedOperationException("playback AudioRecord not initialized")
                }
                return PlaybackSource(record, built)
            } catch (e: Throwable) {
                unregister(built)
                throw e
            }
        }

        private fun buildMix(): Any {
            val rule = ruleBuilderClass.getConstructor().newInstance()
            ruleBuilderClass.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                .invoke(rule, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null))
            // Messengers play the other side as VOICE_COMMUNICATION, some as MEDIA: scrcpy's MEDIA rule heard WhatsApp.
            val addRule = ruleBuilderClass.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
            val byUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
            for (usage in intArrayOf(AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_MEDIA)) {
                addRule.invoke(rule, byUsage, AudioAttributes.Builder().setUsage(usage).build())
            }
            // No allowPrivilegedPlaybackCapture: AudioService refuses such a mix above 16 kHz mono.
            ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", Boolean::class.javaPrimitiveType).invoke(rule, true)
            val builtRule = ruleBuilderClass.getMethod("build").invoke(rule)

            val mix = mixBuilderClass.getConstructor(ruleClass).newInstance(builtRule)
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(VoiceSource.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mix, format)
            // LOOP_BACK alone would take the other side's voice away from the earpiece.
            mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
                .invoke(mix, mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null))
            return mixBuilderClass.getMethod("build").invoke(mix)!!
        }

        private fun unregister(policy: Any) {
            runCatching {
                AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass)
                    .apply { isAccessible = true }.invoke(null, policy)
            }.recoverCatching {
                val manager = ShellWorkarounds.context.getSystemService(AudioManager::class.java)
                AudioManager::class.java.getMethod("unregisterAudioPolicy", policyClass).invoke(manager, policy)
            }.onSuccess { log.d { "playback policy removed" } }
                .onFailure { log.e(it) { "playback policy not removed" } }
        }
    }
}
