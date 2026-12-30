package com.example.myapplication

import com.example.myapplication.data.BugreportParser
import com.example.myapplication.data.CrashSource
import com.example.myapplication.data.CrashType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BugreportParserTest {

    @Test
    fun parseZipStream_extractsDropBoxExitInfoLogcatTombstoneAndAnr() {
        val bugreportTxt = """
            ------ DROPBOX (dumpsys dropbox -p) ------
            2026-12-29 22:23:32 system_server_crash (text, 1128 bytes)
            Process: system_server
            PID: 726

            java.lang.IllegalStateException: System watchdog failure
                at com.android.server.am.ActivityManagerService.run(ActivityManagerService.java:100)
            2026-12-29 22:55:58 system_app_anr (compressed text, 7186 bytes)
            Process: com.google.android.googlequicksearchbox:interactor
            PID: 1976
            Subject: Broadcast of Intent timeout
            ------ 0.050s was the duration of dumpsys dropbox -p ------
            ------ ACTIVITY MANAGER EXIT INFO (dumpsys activity exit-info) ------
                  timestamp=2026-12-29 22:57:08.704 pid=3305 realUid=10176
                  process=com.google.android.apps.photos reason=6 (ANR) subreason=34 status=0
                  description=[BIND APPLICATION ANR] bg anr: Photos failed to bind
            ------ 0.012s was the duration of dumpsys activity exit-info ------
            ------ CRASH LOG (logcat -b crash -v threadtime) ------
            12-29 22:55:03.482   692   694 F libc    : FORTIFY: pthread_mutex_lock called on a destroyed mutex
            12-29 22:55:03.483   692   694 F libc    : Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 694 (binder:692_2), pid 692 (bootanimation)
            ------ 0.005s was the duration of CRASH LOG ------
        """.trimIndent()

        val tombstoneTxt = """
            *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
            Timestamp: 2026-12-29 22:55:03.482000000+0100
            pid: 692, tid: 694, name: binder:692_2  >>> /system/bin/bootanimation <<<
            signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------
            Abort message: 'FORTIFY: pthread_mutex_lock called on a destroyed mutex'
            backtrace:
                  #00 pc 000000000005a12c  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164)
        """.trimIndent()

        val anrTraceTxt = """
            ----- pid 3022 at 2026-12-29 22:56:54.123 -----
            Cmd line: com.android.vending
            Subject: Input dispatching timed out (MainActivity)
            "main" prio=5 tid=1 Blocked
        """.trimIndent()

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("bugreport-pixel10-2026-12-29.txt"))
                zos.write(bugreportTxt.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("FS/data/tombstones/tombstone_01"))
                zos.write(tombstoneTxt.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("FS/data/anr/anr_2026-12-29-22-56-54-123"))
                zos.write(anrTraceTxt.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val result = BugreportParser.parseZipStream(
            fileName = "bugreport-pixel10.zip",
            inputStream = ByteArrayInputStream(zipBytes),
        )

        // Expected: system_server_crash, googlequicksearchbox ANR, Photos ANR, Vending ANR,
        // and deduplicated bootanimation (Logcat + Tombstone merged into 1 TOMBSTONE!)
        assertEquals(5, result.events.size)
        assertTrue(result.events.any { it.type == CrashType.JAVA_CRASH && it.processName == "system_server" })
        assertTrue(result.events.any { it.type == CrashType.ANR && it.packageName == "com.google.android.apps.photos" })
        assertTrue(result.events.any { it.type == CrashType.ANR && it.packageName == "com.android.vending" })
        val mergedNative = result.events.firstOrNull { it.pid == 692 }
        assertEquals(CrashType.TOMBSTONE, mergedNative?.type)
        assertTrue(mergedNative!!.sources.contains(CrashSource.BUGREPORT))
    }

    @Test
    fun parseStandaloneText_parsesTombstoneFile() {
        val tombstone = """
            *** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***
            Timestamp: 2026-12-29 21:00:00.000000000+0100
            pid: 1234, tid: 1235, name: RenderThread  >>> com.example.game <<<
            signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0
            backtrace:
                  #00 pc 00001234  /data/app/com.example.game/lib/arm64/libgame.so
        """.trimIndent()

        val events = BugreportParser.parseStandaloneText("tombstone_00", tombstone, 1_700_000_000_000L)
        assertEquals(1, events.size)
        assertEquals(CrashType.TOMBSTONE, events[0].type)
        assertEquals(1234, events[0].pid)
        assertTrue(events[0].signalOrException!!.contains("SIGSEGV"))
    }
}
