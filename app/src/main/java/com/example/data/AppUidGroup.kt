package com.example.data

import android.graphics.drawable.Drawable

data class AppUidGroup(
    val uid: Int,
    val primaryLabel: String,
    val primaryPackageName: String,
    val icon: Drawable?,
    val isSystem: Boolean,
    val packages: List<SubPackageInfo>,
    var isBlocked: Boolean,
)

data class SubPackageInfo(
    val label: String,
    val packageName: String,
)
