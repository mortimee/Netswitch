package com.example.vpn

import android.app.job.JobParameters
import android.app.job.JobService

/**
 * Persisted periodic JobScheduler watchdog that keeps NetSwitch's local VPN firewall
 * alive across deep Doze, process kills, and device reboots.
 */
class VpnWatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        runCatching {
            EnforcementPrefs.ensureVpnRunningIfDesired(applicationContext)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
