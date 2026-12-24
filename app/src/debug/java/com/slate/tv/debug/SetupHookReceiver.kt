package com.slate.tv.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.slate.tv.SlateApp

/**
 * Debug and benchmark builds only (this source set is not in release): lets adb run the setup server
 * with a known access code so a script can add a playlist.
 *
 * `adb shell am broadcast -a com.slate.tv.SETUP_SERVER -n com.slate.tv/.debug.SetupHookReceiver --es code testcode`
 * then POST to `http://127.0.0.1:8765/testcode/setup` over `adb forward tcp:8765 tcp:8765`.
 * Broadcast again without `code` to stop it.
 */
class SetupHookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val server = (context.applicationContext as SlateApp).qrSetupServer
        val code = intent.getStringExtra("code")
        if (code.isNullOrBlank()) server.close() else server.start(code)
    }
}
