package com.example.myapplication

import com.example.myapplication.data.CrashEvent
import com.example.myapplication.data.CrashParsers
import com.example.myapplication.data.CrashSource
import com.example.myapplication.data.CrashType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashParsersTest {

    @Test
    fun parseDropBoxJavaCrash_extractsMetadataAndSnippet() {
        val raw = """
            Process: com.example.shop
            PID: 14822
            UID: 10244
            Package: com.example.shop v24 (2.4.0)
            Foreground: Yes

            java.lang.NullPointerException: Attempt to invoke virtual method 'double getPrice()' on a null object reference
                at com.example.shop.CartViewModel.computeTotal(CartViewModel.kt:84)
                at com.example.shop.CartScreen.render(CartScreen.kt:42)
        """.trimIndent()

        val event = CrashParsers.parseDropBoxText("data_app_crash", 1_700_000_000_000L, raw)

        assertEquals(CrashType.JAVA_CRASH, event.type)
        assertEquals("com.example.shop", event.processName)
        assertEquals("com.example.shop", event.packageName)
        assertEquals(14822, event.pid)
        assertEquals("NullPointerException", event.signalOrException)
        assertTrue(event.snippet.contains("NullPointerException"))
        assertTrue(event.snippet.contains("CartViewModel.kt:84"))
    }

    @Test
    fun parseDropBoxAnr_extractsSubjectAndPid() {
        val raw = """
            Process: com.android.systemui
            PID: 1934
            Package: com.android.systemui v37 (17)
            Subject: Input dispatching timed out (NotificationShade did not respond within 5000ms)

            "main" prio=5 tid=1 Blocked
              at com.android.systemui.shade.ShadeController.collapse(ShadeController.java:211)
        """.trimIndent()

        val event = CrashParsers.parseDropBoxText("system_app_anr", 1_700_000_100_000L, raw)

        assertEquals(CrashType.ANR, event.type)
        assertEquals("com.android.systemui", event.packageName)
        assertEquals(1934, event.pid)
        assertEquals("Input dispatching timed out", event.signalOrException)
        assertTrue(event.snippet.contains("Input dispatching timed out"))
    }

    @Test
    fun parseLogcatCrashOutput_parsesNativeAbortAndGroupsByPid() {
        val output = """
            --------- beginning of crash
                     1798568364.229   676   684 F libc    : FORTIFY: pthread_mutex_lock called on a destroyed mutex (0x752b10f9a0f0)
                     1798568364.238   676   684 F libc    : Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 684 (binder:676_2), pid 676 (bootanimation)
        """.trimIndent()

        val events = CrashParsers.parseLogcatCrashOutput(output)

        assertEquals(1, events.size)
        val event = events.first()
        assertEquals(CrashType.NATIVE_CRASH, event.type)
        assertEquals(CrashSource.LOGCAT, event.primarySource)
        assertEquals(676, event.pid)
        assertEquals("bootanimation", event.processName)
        assertNotNull(event.signalOrException)
        assertTrue(event.signalOrException!!.contains("SIGABRT"))
        assertTrue(event.snippet.contains("FORTIFY"))
    }

    @Test
    fun mergeAndDeduplicate_mergesSameCrashAcrossSources() {
        val ts = 1_700_000_000_000L
        val dropBoxEvent = CrashEvent(
            id = "db1",
            timestampMillis = ts + 500,
            type = CrashType.TOMBSTONE,
            primarySource = CrashSource.DROPBOX,
            processName = "/system/bin/bootanimation",
            pid = 676,
            signalOrException = "signal 6 (SIGABRT)",
            snippet = "Abort message: FORTIFY destroyed mutex",
            fullDetails = "Full tombstone text with backtrace...",
            tags = listOf("SYSTEM_TOMBSTONE"),
        )
        val logcatEvent = CrashEvent(
            id = "lc1",
            timestampMillis = ts,
            type = CrashType.NATIVE_CRASH,
            primarySource = CrashSource.LOGCAT,
            processName = "bootanimation",
            pid = 676,
            signalOrException = "signal 6 (SIGABRT)",
            snippet = "FORTIFY destroyed mutex",
            fullDetails = "Short logcat line",
            tags = listOf("libc"),
        )
        val otherEvent = CrashEvent(
            id = "anr1",
            timestampMillis = ts + 60_000,
            type = CrashType.ANR,
            primarySource = CrashSource.DROPBOX,
            processName = "com.android.systemui",
            packageName = "com.android.systemui",
            pid = 1934,
            snippet = "Input dispatching timed out",
            fullDetails = "ANR trace",
            tags = listOf("system_app_anr"),
        )

        val merged = CrashParsers.mergeAndDeduplicate(listOf(logcatEvent, otherEvent, dropBoxEvent))

        assertEquals(2, merged.size)
        // Newest first
        assertEquals(CrashType.ANR, merged[0].type)
        // Merged native + tombstone prefers TOMBSTONE and preserves both sources
        assertEquals(CrashType.TOMBSTONE, merged[1].type)
        assertTrue(merged[1].sources.containsAll(listOf(CrashSource.DROPBOX, CrashSource.LOGCAT)))
        assertEquals("Full tombstone text with backtrace...", merged[1].fullDetails)
    }
}
