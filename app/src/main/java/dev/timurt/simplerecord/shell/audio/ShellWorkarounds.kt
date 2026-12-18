package dev.timurt.simplerecord.shell.audio

import android.annotation.SuppressLint
import android.app.Application
import android.app.Instrumentation
import android.content.AttributionSource
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import dev.timurt.simplerecord.core.logging.Logger
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What AudioRecord and AudioPolicy expect from an app process, faked for app_process.
 * Ported from scrcpy v4.0 Workarounds.java (Apache-2.0, Genymobile and Romain Vimont).
 * Applied once, on the first use of [context]: the messenger watcher needs it from the shell's start.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
internal object ShellWorkarounds {
    private val log = Logger("ShellAudio")

    private val threadClass: Class<*> by lazy { Class.forName("android.app.ActivityThread") }
    private val activityThread: Any by lazy { createActivityThread() }
    private val shellContext: ShellContext by lazy { ShellContext(systemContext()) }

    @Volatile private var applied = false

    /** The shell's Context; the first call puts the workarounds in place. */
    val context: ShellContext
        get() {
            ensureApplied()
            return shellContext
        }

    // ActivityThread makes a Handler for the current thread's Looper: only the main thread has one here.
    private fun ensureApplied() {
        if (applied) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyNow()
            return
        }
        val done = CountDownLatch(1)
        var error: Throwable? = null
        // An exception thrown out of the main Looper would end the whole shell process.
        Handler(Looper.getMainLooper()).post {
            try {
                applyNow()
            } catch (e: Throwable) {
                error = e
            } finally {
                done.countDown()
            }
        }
        check(done.await(APPLY_TIMEOUT_S, TimeUnit.SECONDS)) { "workarounds did not run on the main thread" }
        error?.let { throw it }
    }

    @Synchronized
    private fun applyNow() {
        if (applied) return
        // Android 12+: the system context needs a ConfigurationController, so it goes first.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) step("configuration controller", ::fillConfigurationController)
        // scrcpy: on ONYX devices filling the app info breaks things.
        if (!Build.BRAND.equals("ONYX", ignoreCase = true)) step("app info", ::fillAppInfo)
        shellContext
        step("app context", ::fillAppContext)
        applied = true
        log.i { "workarounds applied sdk=${Build.VERSION.SDK_INT}" }
    }

    private fun step(name: String, block: () -> Unit) {
        runCatching(block).onFailure { log.w(it) { "workaround '$name' failed" } }
    }

    private fun createActivityThread(): Any {
        val thread = threadClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        threadClass.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, thread)
        threadClass.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(thread, true)
        return thread
    }

    private fun systemContext(): Context =
        threadClass.getDeclaredMethod("getSystemContext").invoke(activityThread) as Context

    private fun fillConfigurationController() {
        val controllerClass = Class.forName("android.app.ConfigurationController")
        val internalClass = Class.forName("android.app.ActivityThreadInternal")
        val controller = controllerClass.getDeclaredConstructor(internalClass).apply { isAccessible = true }.newInstance(activityThread)
        threadClass.getDeclaredField("mConfigurationController").apply { isAccessible = true }.set(activityThread, controller)
    }

    private fun fillAppInfo() {
        val bindDataClass = Class.forName("android.app.ActivityThread\$AppBindData")
        val bindData = bindDataClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val info = ApplicationInfo().apply { packageName = ShellContext.PACKAGE_NAME }
        bindDataClass.getDeclaredField("appInfo").apply { isAccessible = true }.set(bindData, info)
        threadClass.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(activityThread, bindData)
    }

    private fun fillAppContext() {
        val app = Instrumentation.newApplication(Application::class.java, shellContext)
        threadClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(activityThread, app)
    }

    /**
     * AudioRecord without AudioRecord.Builder: Vivo's Builder wants the Context of a real app and fails with
     * NullPointerException. Makes an empty instance and sets it up the way the public constructor does.
     */
    @SuppressLint("WrongConstant")
    fun createAudioRecord(source: Int, sampleRate: Int, channelConfig: Int, channels: Int, channelMask: Int, encoding: Int): AudioRecord {
        val cls = AudioRecord::class.java
        fun field(name: String) = cls.getDeclaredField(name).apply { isAccessible = true }
        fun method(name: String, vararg types: Class<*>) = cls.getDeclaredMethod(name, *types).apply { isAccessible = true }
        val int = Int::class.javaPrimitiveType!!
        val long = Long::class.javaPrimitiveType!!

        val record = cls.getDeclaredConstructor(long).apply { isAccessible = true }.newInstance(0L)
        field("mRecordingState").set(record, AudioRecord.RECORDSTATE_STOPPED)
        field("mInitializationLooper").set(record, Looper.myLooper() ?: Looper.getMainLooper())

        val attributesBuilder = AudioAttributes.Builder()
        AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", int).invoke(attributesBuilder, source)
        val attributes = attributesBuilder.build()
        field("mAudioAttributes").set(record, attributes)

        method("audioParamCheck", int, int, int).invoke(record, source, sampleRate, encoding)
        field("mChannelCount").set(record, channels)
        field("mChannelMask").set(record, channelMask)
        val bufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding) * 8
        method("audioBuffSizeCheck", int).invoke(record, bufferSize)

        val rates = intArrayOf(sampleRate)
        val session = intArrayOf(AudioManager.AUDIO_SESSION_ID_GENERATE)
        val self = WeakReference(record)
        val obj = Any::class.java
        val result = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            method("native_setup", obj, obj, IntArray::class.java, int, int, int, int, IntArray::class.java, String::class.java, long)
                .invoke(record, self, attributes, rates, channelMask, 0, record.audioFormat, bufferSize, session, ShellContext.PACKAGE_NAME, 0L)
        } else {
            val attribution = context.attributionSource
            val state = AttributionSource::class.java.getDeclaredMethod("asScopedParcelState").apply { isAccessible = true }
                .invoke(attribution) as AutoCloseable
            state.use {
                val parcel = it.javaClass.getDeclaredMethod("getParcel").apply { isAccessible = true }.invoke(it) as Parcel
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    method("native_setup", obj, obj, IntArray::class.java, int, int, int, int, IntArray::class.java, Parcel::class.java, long, int)
                        .invoke(record, self, attributes, rates, channelMask, 0, record.audioFormat, bufferSize, session, parcel, 0L, 0)
                } else {
                    // Android 14 added halInputFlags.
                    method("native_setup", obj, obj, IntArray::class.java, int, int, int, int, IntArray::class.java, Parcel::class.java, long, int, int)
                        .invoke(record, self, attributes, rates, channelMask, 0, record.audioFormat, bufferSize, session, parcel, 0L, 0, 0)
                }
            }
        } as Int
        check(result == AudioRecord.SUCCESS) { "native AudioRecord setup failed: $result" }

        field("mSampleRate").set(record, rates[0])
        field("mSessionId").set(record, session[0])
        field("mState").set(record, AudioRecord.STATE_INITIALIZED)
        return record
    }

    private const val APPLY_TIMEOUT_S = 5L
}
