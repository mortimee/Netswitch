package com.example.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restarts the NetSwitch firewall automatically after device boot or app update
 * whenever continuous enforcement was previously enabled by the user.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isBootOrUpdate = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_QUICKBOOT_POWERON

        if (!isBootOrUpdate) return
        if (!EnforcementPrefs.isAutoRestartOnBootEnabled(context)) return

        EnforcementPrefs.ensureVpnRunningIfDesired(context)
        if (EnforcementPrefs.isShieldDesired(context)) {
            EnforcementPrefs.scheduleWatchdog(context)
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
