package com.example.myapplication.data

data class PermissionStatus(
    val packageName: String,
    val isFullFlavor: Boolean,
    val hasReadLogs: Boolean,
    val hasDump: Boolean,
    val hasUsageStats: Boolean,
    val hasReadDropboxData: Boolean = false,
) {
    val hasFullAccess: Boolean
        get() = !isFullFlavor || (hasReadLogs && hasDump && hasUsageStats)

    val hasAnySystemAccess: Boolean
        get() = hasReadLogs || hasDump || hasUsageStats || hasReadDropboxData

    val grantedCount: Int
        get() = listOf(hasReadLogs, hasDump, hasUsageStats, hasReadDropboxData).count { it }

    val adbGrantCommand: String
        get() = buildString {
            appendLine("adb shell pm grant $packageName android.permission.READ_LOGS")
            appendLine("adb shell pm grant $packageName android.permission.DUMP")
            appendLine("adb shell pm grant $packageName android.permission.READ_DROPBOX_DATA")
            append("adb shell appops set $packageName GET_USAGE_STATS allow")
        }

    val summaryLabel: String
        get() = when {
            !isFullFlavor -> "Bugreport & own-app mode"
            hasReadLogs && hasDump && hasUsageStats && hasReadDropboxData -> "Full system access"
            hasReadLogs && hasDump && hasUsageStats -> "System access (3/4)"
            hasAnySystemAccess -> "Partial access ($grantedCount/4)"
            else -> "App-only access"
        }
}
