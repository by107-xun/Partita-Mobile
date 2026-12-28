package com.partita.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.partita.phone.Pairing

class WatchBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val act = intent.action
        if ((act == Intent.ACTION_BOOT_COMPLETED || act == Intent.ACTION_MY_PACKAGE_REPLACED) && Pairing.load(context) != null) {
            try { WatchService.start(context) } catch (_: Exception) {}
        }
    }
}
