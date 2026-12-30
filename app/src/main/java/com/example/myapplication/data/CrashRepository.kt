package com.example.myapplication.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

class CrashRepository(private val context: Context) {

    private val appLabelCache = mutableMapOf<String, String?>()

    suspend fun loadTimeline(importedEvents: List<CrashEvent> = emptyList()): CrashLoadResult =
        withContext(Dispatchers.IO) {
            val permissions = FlavorCrashConfig.checkPermissionStatus(context)
            val rawEvents = mutableListOf<CrashEvent>()
            val sourceCounts = mutableMapOf<CrashSource, Int>()
            val sourceNotes = mutableListOf<String>()

            // Flavor-specific system sources (empty no-op on Play flavor; live DropBox/ExitInfo/Logcat on Full flavor)
            val (systemEvents, systemCounts) = FlavorCrashConfig.loadSystemSources(
                context = context,
                permissionStatus = permissions,
                notes = sourceNotes,
            )
            rawEvents.addAll(systemEvents)
            sourceCounts.putAll(systemCounts)

            // Always include this app's own ApplicationExitInfo (requires zero permissions)
            val ownExitEvents = readOwnExitReasons(sourceNotes)
            rawEvents.addAll(ownExitEvents)
            if (!sourceCounts.containsKey(CrashSource.EXIT_INFO)) {
                sourceCounts[CrashSource.EXIT_INFO] = ownExitEvents.size
            }

            // Include user-imported bugreport.zip / log / tombstone events
            if (importedEvents.isNotEmpty()) {
                rawEvents.addAll(importedEvents)
                sourceCounts[CrashSource.BUGREPORT] = importedEvents.size
            }

            val merged = CrashParsers.mergeAndDeduplicate(rawEvents).map { event ->
                val pkg = event.packageName
                if (pkg != null && event.appLabel == null) {
                    event.copy(appLabel = resolveAppLabel(pkg))
                } else {
                    event
                }
            }

            CrashLoadResult(
                events = merged,
                permissionStatus = permissions,
                sourceCounts = sourceCounts,
                sourceNotes = sourceNotes,
                loadedAtMillis = System.currentTimeMillis(),
            )
        }

    suspend fun importFromUri(uri: Uri): ImportedCrashResult = withContext(Dispatchers.IO) {
        val fileName = resolveDisplayName(uri) ?: "imported_log"
        val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val lowerName = fileName.lowercase(Locale.US)
        val isZip = mimeType.contains("zip") || lowerName.endsWith(".zip")

        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open selected file.")

        val result = stream.use { input ->
            if (isZip) {
                BugreportParser.parseZipStream(fileName, input)
            } else {
                BugreportParser.parsePlainTextStream(fileName, input)
            }
        }

        // Resolve human-readable labels for imported events when available
        result.copy(
            events = result.events.map { event ->
                val pkg = event.packageName
                if (pkg != null && event.appLabel == null) {
                    event.copy(appLabel = resolveAppLabel(pkg))
                } else {
                    event
                }
            }
        )
    }

    private fun readOwnExitReasons(notes: MutableList<String>): List<CrashEvent> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return emptyList()
        return try {
            am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXIT_INFO_RECORDS)
                .mapNotNull { mapExitInfoToEvent(it) }
        } catch (e: Exception) {
            notes.add("Own-app ExitInfo error: ${e.message ?: e.javaClass.simpleName}")
            emptyList()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    private fun resolveAppLabel(packageName: String): String? {
        if (appLabelCache.containsKey(packageName)) return appLabelCache[packageName]
        val label = try {
            val appInfo = context.packageManager.getApplicationInfo(
                packageName,
                PackageManager.ApplicationInfoFlags.of(0),
            )
            context.packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            null
        }
        appLabelCache[packageName] = label
        return label
    }

    companion object {
        private const val MAX_EXIT_INFO_RECORDS = 100
        private const val MAX_TRACE_BYTES = 32_768

        fun mapExitInfoToEvent(info: ApplicationExitInfo): CrashEvent? {
            val type = mapExitReasonToType(info.reason) ?: return null
            val processName = info.processName.ifBlank { "unknown" }
            val packageName = processName
                .takeIf { it.contains('.') && !it.startsWith('/') }
                ?.substringBefore(':')
            val traceText = readTraceSafely(info)
            val description = info.description?.trim().orEmpty()

            val detailBuilder = buildString {
                appendLine("Process: $processName")
                appendLine("PID: ${info.pid}")
                appendLine("Reason: ${reasonName(info.reason)} (${info.reason})")
                appendLine("Status: ${info.status}")
                appendLine("Importance: ${info.importance}")
                if (info.pss > 0) appendLine("PSS: ${info.pss} KB")
                if (info.rss > 0) appendLine("RSS: ${info.rss} KB")
                if (description.isNotEmpty()) appendLine("Description: $description")
                if (!traceText.isNullOrBlank()) {
                    appendLine()
                    appendLine(traceText)
                }
            }.trim()

            val signalOrReason = when (info.reason) {
                ApplicationExitInfo.REASON_SIGNALED -> "Signal ${info.status}"
                ApplicationExitInfo.REASON_ANR -> description.ifBlank { "Application Not Responding" }
                ApplicationExitInfo.REASON_CRASH -> description.ifBlank { "Uncaught Java exception" }
                ApplicationExitInfo.REASON_CRASH_NATIVE ->
                    description.ifBlank { "Native crash (status ${info.status})" }
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory killer (LMK)"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
                    description.ifBlank { "Excessive resource usage" }
                else -> description.ifBlank { reasonName(info.reason) }
            }

            val snippet = when {
                description.isNotEmpty() -> description
                !traceText.isNullOrBlank() && type == CrashType.ANR -> {
                    traceText.lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.isNotEmpty() }
                        ?: signalOrReason
                }
                else -> "${reasonName(info.reason)} · status ${info.status} · PSS ${info.pss} KB"
            }.take(220)

            return CrashEvent(
                id = "exit:${info.timestamp}:${info.pid}:${info.reason}",
                timestampMillis = info.timestamp,
                type = type,
                primarySource = CrashSource.EXIT_INFO,
                sources = listOf(CrashSource.EXIT_INFO),
                processName = processName,
                packageName = packageName,
                pid = info.pid,
                signalOrException = signalOrReason,
                snippet = snippet,
                fullDetails = detailBuilder,
                tags = listOf(reasonName(info.reason)),
            )
        }

        private fun readTraceSafely(info: ApplicationExitInfo): String? {
            return try {
                info.traceInputStream?.use { input ->
                    if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                        val size = readStreamSize(input)
                        "[Binary native tombstone trace: $size bytes]"
                    } else {
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        var total = 0
                        while (total < MAX_TRACE_BYTES) {
                            val read = input.read(buffer, 0, minOf(buffer.size, MAX_TRACE_BYTES - total))
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            total += read
                        }
                        val text = out.toString(Charsets.UTF_8.name())
                        if (text.any { it.code < 9 && it != '\n' && it != '\r' && it != '\t' }) {
                            "[Binary trace data: $total bytes]"
                        } else {
                            text.trim()
                        }
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        fun readStreamSize(input: InputStream): Long {
            val buffer = ByteArray(4096)
            var total = 0L
            while (total < 10_000_000L) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
            }
            return total
        }

        private fun mapExitReasonToType(reason: Int): CrashType? = when (reason) {
            ApplicationExitInfo.REASON_CRASH -> CrashType.JAVA_CRASH
            ApplicationExitInfo.REASON_ANR -> CrashType.ANR
            ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashType.NATIVE_CRASH
            ApplicationExitInfo.REASON_LOW_MEMORY -> CrashType.LOW_MEMORY
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> CrashType.OTHER
            ApplicationExitInfo.REASON_SIGNALED -> CrashType.NATIVE_CRASH
            else -> null
        }

        private fun reasonName(reason: Int): String = when (reason) {
            ApplicationExitInfo.REASON_CRASH -> "REASON_CRASH"
            ApplicationExitInfo.REASON_ANR -> "REASON_ANR"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "REASON_EXCESSIVE_RESOURCE_USAGE"
            ApplicationExitInfo.REASON_SIGNALED -> "REASON_SIGNALED"
            else -> "REASON_$reason"
        }
    }
}
