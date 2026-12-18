package dev.timurt.simplerecord.core.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import dev.timurt.simplerecord.App
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.ShellContract

/** Receives the shell process binder. Only shell (2000) and root may call it. */
class ShellBinderProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val caller = Binder.getCallingUid()
        if (caller != SHELL_UID && caller != ROOT_UID) {
            log.w { "rejected $method from uid $caller" }
            throw SecurityException("only shell may call this provider")
        }
        if (method != ShellContract.METHOD_ATTACH && method != ShellContract.METHOD_VOIP_CALL) return null
        val app = context?.applicationContext as? App ?: return null
        val container = app.awaitContainer(CONTAINER_WAIT_MS) ?: run {
            log.w { "app not started in time, shell will retry" }
            return null
        }
        if (method == ShellContract.METHOD_VOIP_CALL) {
            extras ?: return null
            container.shell.onVoipCall(
                VoipCall(
                    started = extras.getInt(ShellContract.EXTRA_VOIP_STATE) == ShellContract.VOIP_STARTED,
                    pkg = extras.getString(ShellContract.EXTRA_VOIP_PACKAGE),
                    startedAtMs = extras.getLong(ShellContract.EXTRA_VOIP_STARTED_AT),
                    peer = extras.getString(ShellContract.EXTRA_VOIP_PEER),
                ),
            )
            return null
        }
        val binder = extras?.getBinder(ShellContract.EXTRA_BINDER) ?: return null
        val token = container.shell.attach(binder)
        return Bundle().apply { putBinder(ShellContract.EXTRA_BINDER, token) }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        val log = Logger("ShellProvider")
        const val SHELL_UID = 2000
        const val ROOT_UID = 0
        const val CONTAINER_WAIT_MS = 5_000L
    }
}
