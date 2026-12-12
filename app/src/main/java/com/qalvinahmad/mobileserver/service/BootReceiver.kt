package com.qalvinahmad.mobileserver.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.qalvinahmad.mobileserver.MobileServerApp

/**
 * Brings the server back after a reboot. Android 15 bars several foreground service types from
 * starting here; specialUse is not one of them.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        (context.applicationContext as MobileServerApp).controller.resumeInterrupted()
    }
}
