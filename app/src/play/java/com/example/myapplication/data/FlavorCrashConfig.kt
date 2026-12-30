package com.example.myapplication.data

import android.content.Context

/**
 * Google Play-compliant implementation: zero restricted permissions, zero
 * DropBoxManager/logcat calls. Uses own-app ExitInfo plus user-imported
 * bugreport.zip, logcat, ANR trace, and tombstone files.
 */
object FlavorCrashConfig {
    const val IS_FULL_FLAVOR = false
    const val EDITION_LABEL = "Play Edition"

    fun checkPermissionStatus(context: Context): PermissionStatus = PermissionStatus(
        packageName = context.packageName,
        isFullFlavor = false,
        hasReadLogs = false,
        hasDump = false,
        hasUsageStats = false,
        hasReadDropboxData = false,
    )

    fun loadSystemSources(
        context: Context,
        permissionStatus: PermissionStatus,
        notes: MutableList<String>,
    ): Pair<List<CrashEvent>, Map<CrashSource, Int>> {
        return emptyList<CrashEvent>() to emptyMap()
    }
}
