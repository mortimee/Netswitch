package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_rules")
data class AppRuleEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val mode: String,
    val isPinned: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val uid: Int = -1,
    val allowLan: Boolean = true,
    val allowWifi: Boolean = true,
    val allowData: Boolean = true,
    val bypassVpn: Boolean = false,
) {
    val networkMode: NetworkMode
        get() = NetworkMode.fromKey(mode)

    companion object {
        fun computeMode(
            allowWifi: Boolean,
            allowData: Boolean,
            bypassVpn: Boolean,
        ): NetworkMode = when {
            bypassVpn -> NetworkMode.AUTO
            allowWifi && allowData -> NetworkMode.AUTO
            allowWifi && !allowData -> NetworkMode.WIFI_ONLY
            !allowWifi && allowData -> NetworkMode.MOBILE_ONLY
            else -> NetworkMode.BLOCKED
        }

        fun flagsForMode(mode: NetworkMode): Triple<Boolean, Boolean, Boolean> = when (mode) {
            NetworkMode.AUTO -> Triple(true, true, false)
            NetworkMode.WIFI_ONLY -> Triple(true, false, false)
            NetworkMode.MOBILE_ONLY -> Triple(false, true, false)
            NetworkMode.BLOCKED -> Triple(false, false, false)
        }
    }
}
