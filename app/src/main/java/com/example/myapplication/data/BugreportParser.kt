package com.example.myapplication.data

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.zip.ZipInputStream

data class ImportedCrashResult(
    val fileName: String,
    val events: List<CrashEvent>,
    val sectionSummary: String,
)

/**
 * Pure-JVM streaming parser for Android `bugreport-*.zip`, text bugreports,
 * DropBox dumps, ANR trace files, tombstones, and logcat crash logs.
 */
object BugreportParser {

    private val DROPBOX_HEADER_REGEX = Regex(
        """^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})\s+([A-Za-z0-9_]+)\s+\(([^)]*)\)$"""
    )
    private val TOMBSTONE_TS_REGEX = Regex(
        """^Timestamp:\s*(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})(?:\.\d+)?"""
    )
    private val ANR_PID_HEADER_REGEX = Regex(
        """^----- pid (\d+) at (\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})"""
    )
    private val ANR_FILENAME_TS_REGEX = Regex(
        """anr_(\d{4}-\d{2}-\d{2})-(\d{2}-\d{2}-\d{2})"""
    )
    private val EXIT_TS_REGEX = Regex(
        """timestamp=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})(?:\.(\d+))?\s+pid=(\d+)"""
    )
    private val EXIT_PROC_REGEX = Regex(
        """process=([^\s]+)\s+reason=(\d+)\s*\(([^)]+)\)(?:.*?status=(-?\d+))?"""
    )
    private val LOGCAT_THREADTIME_REGEX = Regex(
        """^(\d{2}-\d{2} \d{2}:\d{2}:\d{2})\.(\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+([^:]+?)\s*:\s?(.*)$"""
    )
    private val LOGCAT_EPOCH_REGEX = Regex(
        """^\s*(\d+(?:\.\d+)?)\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+([^:]+?)\s*:\s?(.*)$"""
    )

    private val FULL_TS_FORMAT
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val THREADTIME_TS_FORMAT
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun parseZipStream(fileName: String, inputStream: InputStream): ImportedCrashResult {
        val events = mutableListOf<CrashEvent>()
        var tombstoneCount = 0
        var anrFileCount = 0
        var textReportCount = 0

        ZipInputStream(inputStream).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val lower = name.lowercase(Locale.US)

                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }

                val fallbackTime = entry.time.takeIf { it > 0L } ?: System.currentTimeMillis()
                when {
                    // Main bugreport text file (stream line-by-line to stay memory-safe on 40MB+ dumps)
                    lower.startsWith("bugreport-") && lower.endsWith(".txt") ||
                        lower == "bugreport.txt" -> {
                        textReportCount++
                        val reader = BufferedReader(InputStreamReader(zip, Charsets.UTF_8))
                        events.addAll(parseBugreportTextReader(reader, fallbackTime, name))
                    }

                    // Individual text tombstones inside FS/data/tombstones/
                    lower.contains("tombstones/tombstone_") && !lower.endsWith(".pb") -> {
                        val text = readCappedText(zip, MAX_ENTRY_BYTES)
                        if (text.isNotBlank()) {
                            tombstoneCount++
                            val ts = extractTombstoneTimestamp(text) ?: fallbackTime
                            val parsed = CrashParsers.parseDropBoxText("SYSTEM_TOMBSTONE", ts, text)
                            events.add(
                                parsed.copy(
                                    id = "import:tombstone:$name:$ts",
                                    primarySource = CrashSource.BUGREPORT,
                                    sources = listOf(CrashSource.BUGREPORT),
                                    tags = (parsed.tags + name.substringAfterLast('/')).distinct(),
                                )
                            )
                        }
                    }

                    // Individual ANR traces inside FS/data/anr/
                    lower.contains("data/anr/") && !lower.endsWith(".gz") -> {
                        val text = readCappedText(zip, MAX_ENTRY_BYTES)
                        if (text.isNotBlank()) {
                            anrFileCount++
                            events.add(parseAnrTraceFile(name, text, fallbackTime))
                        }
                    }
                }
                zip.closeEntry()
            }
        }

        val merged = CrashParsers.mergeAndDeduplicate(events)
        val summary = buildString {
            append("${merged.size} events")
            val parts = buildList {
                if (textReportCount > 0) add("$textReportCount report")
                if (tombstoneCount > 0) add("$tombstoneCount tombstone${if (tombstoneCount > 1) "s" else ""}")
                if (anrFileCount > 0) add("$anrFileCount ANR trace${if (anrFileCount > 1) "s" else ""}")
            }
            if (parts.isNotEmpty()) {
                append(" from ")
                append(parts.joinToString(", "))
            }
        }

        return ImportedCrashResult(
            fileName = fileName,
            events = merged,
            sectionSummary = summary,
        )
    }

    fun parsePlainTextStream(fileName: String, inputStream: InputStream): ImportedCrashResult {
        val text = readCappedText(inputStream, MAX_STANDALONE_TEXT_BYTES)
        val events = parseStandaloneText(fileName, text, System.currentTimeMillis())
        val merged = CrashParsers.mergeAndDeduplicate(events)
        return ImportedCrashResult(
            fileName = fileName,
            events = merged,
            sectionSummary = "${merged.size} event${if (merged.size == 1) "" else "s"} from $fileName",
        )
    }

    fun parseStandaloneText(
        fileName: String,
        text: String,
        fallbackTimeMillis: Long,
    ): List<CrashEvent> {
        if (text.isBlank()) return emptyList()

        // Full dumpsys/bugreport text dump
        if (text.contains("------ DROPBOX") ||
            text.contains("------ ACTIVITY MANAGER EXIT INFO") ||
            text.contains("------ CRASH LOG")
        ) {
            return parseBugreportTextReader(text.reader().buffered(), fallbackTimeMillis, fileName)
        }

        // Tombstone / native crash dump
        if (text.contains("*** *** ***") ||
            (text.contains("signal ", ignoreCase = true) && text.contains("backtrace:"))
        ) {
            val ts = extractTombstoneTimestamp(text) ?: fallbackTimeMillis
            val parsed = CrashParsers.parseDropBoxText("SYSTEM_TOMBSTONE", ts, text)
            return listOf(
                parsed.copy(
                    id = "import:file:$fileName:$ts",
                    primarySource = CrashSource.BUGREPORT,
                    sources = listOf(CrashSource.BUGREPORT),
                    tags = (parsed.tags + fileName).distinct(),
                )
            )
        }

        // ANR trace file
        if (text.contains("----- pid ") || text.contains("Cmd line:") && text.contains("Subject:")) {
            return listOf(parseAnrTraceFile(fileName, text, fallbackTimeMillis))
        }

        // Epoch logcat crash log
        val epochLines = CrashParsers.parseLogcatCrashOutput(text)
        if (epochLines.isNotEmpty()) {
            return epochLines.map {
                it.copy(
                    id = "import:${it.id}",
                    primarySource = CrashSource.BUGREPORT,
                    sources = listOf(CrashSource.BUGREPORT, CrashSource.LOGCAT),
                )
            }
        }

        // Threadtime logcat crash log
        val threadtimeEvents = parseThreadtimeLogcat(
            lines = text.lineSequence().toList(),
            year = Calendar.getInstance().get(Calendar.YEAR),
        )
        if (threadtimeEvents.isNotEmpty()) {
            return threadtimeEvents
        }

        // Fallback: treat entire file as one generic imported crash snippet
        val parsed = CrashParsers.parseDropBoxText("data_app_crash", fallbackTimeMillis, text)
        return listOf(
            parsed.copy(
                id = "import:generic:$fileName:$fallbackTimeMillis",
                primarySource = CrashSource.BUGREPORT,
                sources = listOf(CrashSource.BUGREPORT),
                tags = listOf(fileName),
            )
        )
    }

    private enum class BugreportSection {
        NONE,
        DROPBOX,
        EXIT_INFO,
        CRASH_LOG,
    }

    /**
     * Streams a `bugreport-*.txt` reader line-by-line, extracting only DropBox crash entries,
     * ActivityManager exit-info crash records, and the logcat crash buffer.
     */
    fun parseBugreportTextReader(
        reader: BufferedReader,
        fallbackTimeMillis: Long,
        sourceName: String,
    ): List<CrashEvent> {
        val events = mutableListOf<CrashEvent>()
        var section = BugreportSection.NONE
        val defaultYear = Calendar.getInstance().apply {
            timeInMillis = fallbackTimeMillis
        }.get(Calendar.YEAR)

        // DropBox state
        var dbTag: String? = null
        var dbTimeMillis = fallbackTimeMillis
        var dbBody = StringBuilder()

        // ExitInfo state
        var exitTsMillis: Long? = null
        var exitPid: Int? = null
        var exitProcess: String? = null
        var exitReasonCode: Int? = null
        var exitReasonName: String? = null
        var exitStatus: Int? = null
        var exitDesc: String? = null

        // Crash log lines
        val crashLogLines = mutableListOf<String>()

        fun flushDropBox() {
            val tag = dbTag ?: return
            if (tag in CrashParsers.DROPBOX_CRASH_TAGS) {
                val body = dbBody.toString().trim()
                if (body.isNotEmpty()) {
                    val parsed = CrashParsers.parseDropBoxText(tag, dbTimeMillis, body)
                    events.add(
                        parsed.copy(
                            id = "import:db:$tag:$dbTimeMillis:${parsed.pid ?: 0}",
                            primarySource = CrashSource.BUGREPORT,
                            sources = listOf(CrashSource.BUGREPORT, CrashSource.DROPBOX),
                        )
                    )
                }
            }
            dbTag = null
            dbBody = StringBuilder()
        }

        fun flushExitInfo() {
            val proc = exitProcess
            val reason = exitReasonCode
            val ts = exitTsMillis
            if (proc != null && reason != null && ts != null) {
                val type = mapExitReasonCode(reason)
                if (type != null) {
                    val desc = exitDesc?.trim().orEmpty()
                    val reasonLabel = exitReasonName?.trim().orEmpty()
                    val pkg = proc.takeIf { it.contains('.') && !it.startsWith('/') }?.substringBefore(':')
                    val snippet = desc.ifBlank {
                        "REASON_$reasonLabel · status ${exitStatus ?: 0}"
                    }.take(220)
                    events.add(
                        CrashEvent(
                            id = "import:exit:$ts:${exitPid ?: 0}:$reason",
                            timestampMillis = ts,
                            type = type,
                            primarySource = CrashSource.BUGREPORT,
                            sources = listOf(CrashSource.BUGREPORT, CrashSource.EXIT_INFO),
                            processName = proc,
                            packageName = pkg,
                            pid = exitPid,
                            signalOrException = when {
                                reason == EXIT_REASON_SIGNALED -> "Signal ${exitStatus ?: 0}"
                                desc.isNotBlank() -> desc.take(80)
                                else -> reasonLabel.ifBlank { "Exit $reason" }
                            },
                            snippet = snippet,
                            fullDetails = buildString {
                                appendLine("Source: $sourceName")
                                appendLine("Process: $proc")
                                appendLine("PID: ${exitPid ?: 0}")
                                appendLine("Reason: $reason ($reasonLabel)")
                                appendLine("Status: ${exitStatus ?: 0}")
                                if (desc.isNotBlank()) appendLine("Description: $desc")
                            }.trim(),
                            tags = listOf("REASON_$reasonLabel"),
                        )
                    )
                }
            }
            exitTsMillis = null
            exitPid = null
            exitProcess = null
            exitReasonCode = null
            exitReasonName = null
            exitStatus = null
            exitDesc = null
        }

        while (true) {
            val rawLine = reader.readLine() ?: break
            val line = rawLine.trimEnd()

            // Detect top-level bugreport section boundaries
            if (line.startsWith("------ ")) {
                when (section) {
                    BugreportSection.DROPBOX -> flushDropBox()
                    BugreportSection.EXIT_INFO -> flushExitInfo()
                    BugreportSection.CRASH_LOG -> {
                        events.addAll(parseThreadtimeLogcat(crashLogLines, defaultYear))
                        crashLogLines.clear()
                    }
                    BugreportSection.NONE -> Unit
                }

                val upper = line.uppercase(Locale.US)
                section = when {
                    upper.contains("DROPBOX") && !upper.contains("DURATION") -> BugreportSection.DROPBOX
                    upper.contains("ACTIVITY MANAGER EXIT INFO") -> BugreportSection.EXIT_INFO
                    (upper.contains("CRASH LOG") || upper.contains("SYSTEM LOG") && upper.contains("CRASH")) &&
                        !upper.contains("DURATION") -> BugreportSection.CRASH_LOG
                    else -> BugreportSection.NONE
                }
                continue
            }

            when (section) {
                BugreportSection.DROPBOX -> {
                    val headerMatch = DROPBOX_HEADER_REGEX.matchEntire(line.trim())
                    if (headerMatch != null) {
                        flushDropBox()
                        val tsStr = headerMatch.groupValues[1]
                        val tag = headerMatch.groupValues[2]
                        if (tag in CrashParsers.DROPBOX_CRASH_TAGS) {
                            dbTag = tag
                            dbTimeMillis = parseFullTimestamp(tsStr) ?: fallbackTimeMillis
                        }
                    } else if (dbTag != null && dbBody.length < MAX_ENTRY_BYTES) {
                        dbBody.appendLine(rawLine)
                    }
                }

                BugreportSection.EXIT_INFO -> {
                    val trimmed = line.trim()
                    EXIT_TS_REGEX.find(trimmed)?.let { match ->
                        flushExitInfo()
                        val base = parseFullTimestamp(match.groupValues[1]) ?: fallbackTimeMillis
                        val ms = match.groupValues[2].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                        exitTsMillis = base + ms
                        exitPid = match.groupValues[3].toIntOrNull()
                    }
                    EXIT_PROC_REGEX.find(trimmed)?.let { match ->
                        exitProcess = match.groupValues[1]
                        exitReasonCode = match.groupValues[2].toIntOrNull()
                        exitReasonName = match.groupValues[3]
                        exitStatus = match.groupValues[4].toIntOrNull()
                    }
                    if (trimmed.startsWith("description=")) {
                        exitDesc = trimmed.removePrefix("description=").trim()
                    }
                }

                BugreportSection.CRASH_LOG -> {
                    if (crashLogLines.size < MAX_CRASH_LOG_LINES) {
                        crashLogLines.add(rawLine)
                    }
                }

                BugreportSection.NONE -> Unit
            }
        }

        // Flush trailing active section
        when (section) {
            BugreportSection.DROPBOX -> flushDropBox()
            BugreportSection.EXIT_INFO -> flushExitInfo()
            BugreportSection.CRASH_LOG -> events.addAll(parseThreadtimeLogcat(crashLogLines, defaultYear))
            BugreportSection.NONE -> Unit
        }

        return events
    }

    private fun parseAnrTraceFile(
        entryName: String,
        text: String,
        fallbackTimeMillis: Long,
    ): CrashEvent {
        var pid: Int? = null
        var processName: String? = null
        var subject: String? = null
        var timestampMillis: Long? = null

        val lines = text.lineSequence().take(60).toList()
        for (raw in lines) {
            val line = raw.trim()
            if (pid == null || timestampMillis == null) {
                ANR_PID_HEADER_REGEX.find(line)?.let { match ->
                    if (pid == null) pid = match.groupValues[1].toIntOrNull()
                    if (timestampMillis == null) timestampMillis = parseFullTimestamp(match.groupValues[2])
                }
            }
            if (processName == null && line.startsWith("Cmd line:")) {
                processName = line.removePrefix("Cmd line:").trim()
            }
            if (subject == null && line.startsWith("Subject:")) {
                subject = line.removePrefix("Subject:").trim()
            }
        }

        if (timestampMillis == null) {
            ANR_FILENAME_TS_REGEX.find(entryName)?.let { match ->
                val formatted = "${match.groupValues[1]} ${match.groupValues[2].replace('-', ':')}"
                timestampMillis = parseFullTimestamp(formatted)
            }
        }

        val resolvedTs = timestampMillis ?: fallbackTimeMillis
        val resolvedProc = processName ?: entryName.substringAfterLast('/')
        val resolvedPkg = resolvedProc.takeIf { it.contains('.') && !it.startsWith('/') }?.substringBefore(':')
        val (headline, snippet) = CrashParsers.extractSnippet(
            type = CrashType.ANR,
            rawText = text,
            subject = subject,
        )

        return CrashEvent(
            id = "import:anr:$entryName:$resolvedTs",
            timestampMillis = resolvedTs,
            type = CrashType.ANR,
            primarySource = CrashSource.BUGREPORT,
            sources = listOf(CrashSource.BUGREPORT, CrashSource.DROPBOX),
            processName = resolvedProc,
            packageName = resolvedPkg,
            pid = pid,
            signalOrException = headline,
            snippet = snippet,
            fullDetails = text.trim(),
            tags = listOf(entryName.substringAfterLast('/')),
        )
    }

    private fun parseThreadtimeLogcat(lines: List<String>, year: Int): List<CrashEvent> {
        if (lines.isEmpty()) return emptyList()
        val epochConverted = StringBuilder()
        for (raw in lines) {
            val trimmed = raw.trimEnd()
            if (trimmed.isEmpty() || trimmed.startsWith("---------")) continue
            if (LOGCAT_EPOCH_REGEX.matches(trimmed)) {
                epochConverted.appendLine(trimmed)
                continue
            }
            val match = LOGCAT_THREADTIME_REGEX.matchEntire(trimmed) ?: continue
            val tsStr = "$year-${match.groupValues[1]}"
            val ms = match.groupValues[2].toLongOrNull() ?: 0L
            val baseMillis = parseThreadtimeTimestamp(tsStr) ?: continue
            val epochSeconds = (baseMillis + ms) / 1000.0
            val pid = match.groupValues[3]
            val tid = match.groupValues[4]
            val level = match.groupValues[5]
            val tag = match.groupValues[6]
            val msg = match.groupValues[7]
            epochConverted.appendLine(
                String.format(Locale.US, "%.3f %s %s %s %s: %s", epochSeconds, pid, tid, level, tag, msg)
            )
        }
        return CrashParsers.parseLogcatCrashOutput(epochConverted.toString()).map {
            it.copy(
                id = "import:${it.id}",
                primarySource = CrashSource.BUGREPORT,
                sources = listOf(CrashSource.BUGREPORT, CrashSource.LOGCAT),
            )
        }
    }

    private fun extractTombstoneTimestamp(text: String): Long? {
        for (line in text.lineSequence().take(30)) {
            TOMBSTONE_TS_REGEX.find(line.trim())?.let { match ->
                return parseFullTimestamp(match.groupValues[1])
            }
        }
        return null
    }

    private fun parseFullTimestamp(value: String): Long? = try {
        FULL_TS_FORMAT.parse(value)?.time
    } catch (_: Exception) {
        null
    }

    private fun parseThreadtimeTimestamp(value: String): Long? = try {
        THREADTIME_TS_FORMAT.parse(value)?.time
    } catch (_: Exception) {
        null
    }

    private fun mapExitReasonCode(reason: Int): CrashType? = when (reason) {
        EXIT_REASON_CRASH -> CrashType.JAVA_CRASH
        EXIT_REASON_ANR -> CrashType.ANR
        EXIT_REASON_CRASH_NATIVE -> CrashType.NATIVE_CRASH
        EXIT_REASON_SIGNALED -> CrashType.NATIVE_CRASH
        EXIT_REASON_LOW_MEMORY -> CrashType.LOW_MEMORY
        EXIT_REASON_EXCESSIVE_RESOURCE_USAGE -> CrashType.OTHER
        else -> null
    }

    private fun readCappedText(input: InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private const val MAX_ENTRY_BYTES = 65_536
    private const val MAX_STANDALONE_TEXT_BYTES = 2_000_000
    private const val MAX_CRASH_LOG_LINES = 5_000

    private const val EXIT_REASON_SIGNALED = 2
    private const val EXIT_REASON_LOW_MEMORY = 3
    private const val EXIT_REASON_CRASH = 4
    private const val EXIT_REASON_CRASH_NATIVE = 5
    private const val EXIT_REASON_ANR = 6
    private const val EXIT_REASON_EXCESSIVE_RESOURCE_USAGE = 9
}
