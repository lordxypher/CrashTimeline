package com.example.myapplication.ui

import com.example.myapplication.data.CrashEvent
import com.example.myapplication.data.CrashSource
import com.example.myapplication.data.CrashType
import com.example.myapplication.data.PermissionStatus
import java.util.concurrent.TimeUnit

internal object SampleCrashData {
    private val now = System.currentTimeMillis()

    val events: List<CrashEvent> = listOf(
        CrashEvent(
            id = "sample-1",
            timestampMillis = now - TimeUnit.MINUTES.toMillis(12),
            type = CrashType.JAVA_CRASH,
            primarySource = CrashSource.DROPBOX,
            sources = listOf(CrashSource.DROPBOX, CrashSource.LOGCAT, CrashSource.EXIT_INFO),
            processName = "com.example.shop",
            packageName = "com.example.shop",
            appLabel = "ShopDemo",
            pid = 14822,
            signalOrException = "NullPointerException",
            snippet = "java.lang.NullPointerException: Attempt to invoke virtual method 'getPrice()' on a null object reference\nCaused by: at CartViewModel.kt:84",
            fullDetails = """
                Process: com.example.shop
                PID: 14822
                Package: com.example.shop v24 (2.4.0)

                java.lang.NullPointerException: Attempt to invoke virtual method 'double CartItem.getPrice()' on a null object reference
                    at com.example.shop.cart.CartViewModel.computeTotal(CartViewModel.kt:84)
                    at com.example.shop.cart.CartScreenKt.CartContent(CartScreen.kt:132)
            """.trimIndent(),
            tags = listOf("data_app_crash", "REASON_CRASH"),
        ),
        CrashEvent(
            id = "sample-2",
            timestampMillis = now - TimeUnit.HOURS.toMillis(2),
            type = CrashType.ANR,
            primarySource = CrashSource.DROPBOX,
            sources = listOf(CrashSource.DROPBOX, CrashSource.EXIT_INFO),
            processName = "com.android.systemui",
            packageName = "com.android.systemui",
            appLabel = "System UI",
            pid = 1934,
            signalOrException = "Input dispatching timed out",
            snippet = "Input dispatching timed out (NotificationShade did not respond within 5000ms)\n\"main\" prio=5 tid=1 Blocked",
            fullDetails = """
                Process: com.android.systemui
                PID: 1934
                Subject: Input dispatching timed out (NotificationShade did not respond within 5000ms)

                "main" prio=5 tid=1 Blocked
                  at com.android.systemui.shade.ShadeController.collapse(ShadeController.java:211)
            """.trimIndent(),
            tags = listOf("system_app_anr", "REASON_ANR"),
        ),
        CrashEvent(
            id = "sample-3",
            timestampMillis = now - TimeUnit.DAYS.toMillis(1) - TimeUnit.HOURS.toMillis(3),
            type = CrashType.TOMBSTONE,
            primarySource = CrashSource.LOGCAT,
            sources = listOf(CrashSource.LOGCAT, CrashSource.DROPBOX),
            processName = "/system/bin/bootanimation",
            pid = 676,
            signalOrException = "signal 6 (SIGABRT)",
            snippet = "FORTIFY: pthread_mutex_lock called on a destroyed mutex (0x752b10f9a0f0)\nFatal signal 6 (SIGABRT), code -1 (SI_QUEUE)",
            fullDetails = """
                *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
                pid: 676, tid: 684, name: binder:676_2  >>> /system/bin/bootanimation <<<
                signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------
                Abort message: 'FORTIFY: pthread_mutex_lock called on a destroyed mutex'
                backtrace:
                      #00 pc 000000000005a12c  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164)
            """.trimIndent(),
            tags = listOf("libc", "SYSTEM_TOMBSTONE"),
        ),
        CrashEvent(
            id = "sample-4",
            timestampMillis = now - TimeUnit.DAYS.toMillis(1) - TimeUnit.HOURS.toMillis(5),
            type = CrashType.LOW_MEMORY,
            primarySource = CrashSource.EXIT_INFO,
            sources = listOf(CrashSource.EXIT_INFO),
            processName = "com.google.android.apps.maps",
            packageName = "com.google.android.apps.maps",
            appLabel = "Maps",
            pid = 9021,
            signalOrException = "Low memory killer (LMK)",
            snippet = "REASON_LOW_MEMORY · status 0 · PSS 342180 KB",
            fullDetails = "Process: com.google.android.apps.maps\nPID: 9021\nReason: REASON_LOW_MEMORY\nPSS: 342180 KB",
            tags = listOf("REASON_LOW_MEMORY"),
        ),
    )

    val limitedPermissionStatus = PermissionStatus(
        packageName = "com.example.myapplication",
        isFullFlavor = true,
        hasReadLogs = false,
        hasDump = false,
        hasUsageStats = false,
        hasReadDropboxData = false,
    )

    val fullPermissionStatus = PermissionStatus(
        packageName = "com.example.myapplication",
        isFullFlavor = true,
        hasReadLogs = true,
        hasDump = true,
        hasUsageStats = true,
        hasReadDropboxData = false,
    )

    val playPermissionStatus = PermissionStatus(
        packageName = "com.example.myapplication",
        isFullFlavor = false,
        hasReadLogs = false,
        hasDump = false,
        hasUsageStats = false,
        hasReadDropboxData = false,
    )

    fun uiState(fullAccess: Boolean = false, isFullFlavor: Boolean = true): CrashTimelineUiState = CrashTimelineUiState(
        isLoading = false,
        isFullFlavor = isFullFlavor,
        editionLabel = if (isFullFlavor) "Full Edition" else "Play Edition",
        allEvents = events,
        filteredEvents = events,
        daySections = CrashTimelineViewModel.groupEventsByDay(events),
        typeCounts = events.groupingBy { it.type }.eachCount(),
        sourceCounts = mapOf(
            CrashSource.DROPBOX to 3,
            CrashSource.EXIT_INFO to 3,
            CrashSource.LOGCAT to 2,
        ),
        permissionStatus = when {
            !isFullFlavor -> playPermissionStatus
            fullAccess -> fullPermissionStatus
            else -> limitedPermissionStatus
        },
        lastUpdatedMillis = now,
    )
}
