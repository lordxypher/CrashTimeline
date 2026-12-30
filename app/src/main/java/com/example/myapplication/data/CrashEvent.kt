package com.example.myapplication.data

enum class CrashType(
    val label: String,
    val shortLabel: String,
    val isHighPriority: Boolean = true,
) {
    JAVA_CRASH("Java Crash", "Java"),
    ANR("ANR", "ANR"),
    NATIVE_CRASH("Native Crash", "Native"),
    TOMBSTONE("Tombstone", "Tombstone"),
    WATCHDOG("Watchdog", "Watchdog"),
    LOW_MEMORY("Low Memory", "LMK", isHighPriority = false),
    WTF("WTF Error", "WTF", isHighPriority = false),
    OTHER("System Exit", "Exit", isHighPriority = false),
}

enum class CrashSource(val label: String) {
    DROPBOX("DropBox"),
    EXIT_INFO("ExitInfo"),
    LOGCAT("Logcat"),
    BUGREPORT("Import"),
}

data class CrashEvent(
    val id: String,
    val timestampMillis: Long,
    val type: CrashType,
    val primarySource: CrashSource,
    val sources: List<CrashSource> = listOf(primarySource),
    val processName: String,
    val packageName: String? = null,
    val appLabel: String? = null,
    val pid: Int? = null,
    val signalOrException: String? = null,
    val snippet: String,
    val fullDetails: String,
    val tags: List<String> = emptyList(),
) {
    val displayTitle: String
        get() = appLabel?.takeIf { it.isNotBlank() }
            ?: packageName?.substringAfterLast('.')?.takeIf { it.isNotBlank() }
            ?: processName.substringAfterLast('/').ifBlank { "Unknown process" }
}

data class CrashLoadResult(
    val events: List<CrashEvent>,
    val permissionStatus: PermissionStatus,
    val sourceCounts: Map<CrashSource, Int>,
    val sourceNotes: List<String>,
    val loadedAtMillis: Long,
)
