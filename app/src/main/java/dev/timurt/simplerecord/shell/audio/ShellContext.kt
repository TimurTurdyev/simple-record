package dev.timurt.simplerecord.shell.audio

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi

/**
 * Context of the shell process: package com.android.shell, uid 2000, over the system context.
 * Ported from scrcpy v4.0 FakeContext.java (Apache-2.0, Genymobile and Romain Vimont). Get it from [ShellWorkarounds.context].
 */
internal class ShellContext(base: Context?) : ContextWrapper(base) {
    // The system context's own AudioManager would name package "android" in its calls.
    private val audioManager: AudioManager by lazy {
        AudioManager::class.java.getConstructor(Context::class.java).newInstance(this)
    }

    override fun getPackageName(): String = PACKAGE_NAME

    override fun getOpPackageName(): String = PACKAGE_NAME

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(PACKAGE_NAME).build()

    override fun getDeviceId(): Int = 0

    override fun getApplicationContext(): Context = this

    override fun createPackageContext(packageName: String, flags: Int): Context = this

    override fun getSystemService(name: String): Any? =
        if (name == AUDIO_SERVICE) audioManager else super.getSystemService(name)

    companion object {
        const val PACKAGE_NAME = "com.android.shell"
    }
}
