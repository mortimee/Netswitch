package com.example.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Lightweight watchdog invoked after task removal or periodic idle alarm to keep
 * background firewall rules continuously enforced.
 */
class VpnWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_WATCHDOG_CHECK) return
        EnforcementPrefs.ensureVpnRunningIfDesired(context)
    }

    companion object {
        const val ACTION_WATCHDOG_CHECK = "com.example.vpn.ACTION_WATCHDOG_CHECK"
    }
}
