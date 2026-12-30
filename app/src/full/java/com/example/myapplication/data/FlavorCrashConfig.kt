package com.example.myapplication.data

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.DropBoxManager
import android.os.Process
import java.util.concurrent.TimeUnit

/**
 * Power-user implementation (GitHub Releases / F-Droid): reads DropBoxManager,
 * cross-app ApplicationExitInfo (via per-package queries with DUMP), and the
 * system crash logcat buffer.
 */
object FlavorCrashConfig {
    const val IS_FULL_FLAVOR = true
    const val EDITION_LABEL = "Full Edition"

    fun checkPermissionStatus(context: Context): PermissionStatus {
        val pkg = context.packageName
        val hasReadLogs = context.checkSelfPermission(Manifest.permission.READ_LOGS) ==
            PackageManager.PERMISSION_GRANTED
        val hasDump = context.checkSelfPermission(Manifest.permission.DUMP) ==
            PackageManager.PERMISSION_GRANTED
        val hasReadDropboxData = context.checkSelfPermission("android.permission.READ_DROPBOX_DATA") ==
            PackageManager.PERMISSION_GRANTED
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val hasUsageStats = appOps?.let {
            it.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                pkg,
            ) == AppOpsManager.MODE_ALLOWED
        } ?: false

        return PermissionStatus(
            packageName = pkg,
            isFullFlavor = true,
            hasReadLogs = hasReadLogs,
            hasDump = hasDump,
            hasUsageStats = hasUsageStats,
            hasReadDropboxData = hasReadDropboxData,
        )
    }

    fun loadSystemSources(
        context: Context,
        permissionStatus: PermissionStatus,
        notes: MutableList<String>,
    ): Pair<List<CrashEvent>, Map<CrashSource, Int>> {
        val events = mutableListOf<CrashEvent>()
        val counts = mutableMapOf<CrashSource, Int>()

        val dropBoxEvents = readDropBoxEvents(context, notes)
        events.addAll(dropBoxEvents)
        counts[CrashSource.DROPBOX] = dropBoxEvents.size

        if (permissionStatus.hasDump) {
            val crossAppExitEvents = readCrossAppExitReasons(context, notes)
            events.addAll(crossAppExitEvents)
            counts[CrashSource.EXIT_INFO] = crossAppExitEvents.size
        }

        val logcatEvents = readLogcatCrashBuffer(notes)
        events.addAll(logcatEvents)
        counts[CrashSource.LOGCAT] = logcatEvents.size

        return events to counts
    }

    private fun readDropBoxEvents(
        context: Context,
        notes: MutableList<String>,
    ): List<CrashEvent> {
        val dropBox = context.getSystemService(Context.DROPBOX_SERVICE) as? DropBoxManager
            ?: return emptyList()

        val events = mutableListOf<CrashEvent>()
        val startTime = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(LOOKBACK_DAYS)
        var securityDenied = false

        for (tag in CrashParsers.DROPBOX_CRASH_TAGS) {
            if (securityDenied) break
            var cursor = startTime
            var countForTag = 0

            while (countForTag < MAX_ENTRIES_PER_TAG) {
                val entry = try {
                    dropBox.getNextEntry(tag, cursor)
                } catch (e: SecurityException) {
                    securityDenied = true
                    val detail = e.message?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    notes.add("DropBox access denied$detail. Import a bugreport.zip to inspect DropBox & tombstones on Android 14+.")
                    break
                } catch (e: Exception) {
                    notes.add("DropBox read error for $tag: ${e.message ?: e.javaClass.simpleName}")
                    break
                } ?: break

                entry.use { current ->
                    val ts = current.timeMillis
                    cursor = ts
                    countForTag++

                    val isText = (current.flags and DropBoxManager.IS_TEXT) != 0
                    val event = if (isText) {
                        val text = current.getText(MAX_DROPBOX_TEXT_BYTES) ?: ""
                        if (text.isNotBlank()) CrashParsers.parseDropBoxText(tag, ts, text) else null
                    } else if (tag.contains("TOMBSTONE")) {
                        val size = current.inputStream?.use { CrashRepository.readStreamSize(it) } ?: 0L
                        CrashParsers.parseDropBoxBinaryTombstone(tag, ts, size)
                    } else {
                        null
                    }
                    if (event != null) events.add(event)
                }
            }
        }
        return events
    }

    private fun readCrossAppExitReasons(
        context: Context,
        notes: MutableList<String>,
    ): List<CrashEvent> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return emptyList()

        val packages = try {
            context.packageManager.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
                .map { it.packageName }
                .distinct()
        } catch (_: Exception) {
            return emptyList()
        }

        val reasons = mutableListOf<ApplicationExitInfo>()
        for (pkg in packages) {
            try {
                reasons.addAll(am.getHistoricalProcessExitReasons(pkg, 0, MAX_EXIT_INFO_PER_PACKAGE))
            } catch (e: SecurityException) {
                notes.add("ExitInfo cross-app denied (${e.message ?: "DUMP required"}). Showing this app only.")
                break
            } catch (_: Exception) {
                // Skip unreadable package
            }
        }
        return reasons.mapNotNull { CrashRepository.mapExitInfoToEvent(it) }
    }

    private fun readLogcatCrashBuffer(notes: MutableList<String>): List<CrashEvent> {
        var process: java.lang.Process? = null
        return try {
            process = ProcessBuilder("logcat", "-b", "crash", "-d", "-v", "epoch")
                .redirectErrorStream(true)
                .start()

            // Drain stream before waitFor so large buffers never deadlock the pipe.
            val output = process.inputStream.bufferedReader().use { reader ->
                val buffer = StringBuilder()
                var totalBytes = 0
                val deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(LOGCAT_TIMEOUT_SECONDS)
                while (System.currentTimeMillis() < deadline) {
                    val line = reader.readLine() ?: break
                    if (totalBytes + line.length > MAX_LOGCAT_BYTES) break
                    buffer.appendLine(line)
                    totalBytes += line.length + 1
                }
                buffer.toString()
            }

            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }

            CrashParsers.parseLogcatCrashOutput(output)
        } catch (e: Exception) {
            process?.destroyForcibly()
            notes.add("Logcat unavailable: ${e.message ?: e.javaClass.simpleName}")
            emptyList()
        }
    }

    private const val LOOKBACK_DAYS = 30L
    private const val MAX_ENTRIES_PER_TAG = 100
    private const val MAX_DROPBOX_TEXT_BYTES = 65_536
    private const val MAX_EXIT_INFO_PER_PACKAGE = 10
    private const val MAX_LOGCAT_BYTES = 512_000
    private const val LOGCAT_TIMEOUT_SECONDS = 5L
}
