package com.example.myapplication.data

import kotlin.math.abs

object CrashParsers {

    val DROPBOX_CRASH_TAGS = listOf(
        "data_app_crash",
        "system_app_crash",
        "system_server_crash",
        "data_app_anr",
        "system_app_anr",
        "system_server_anr",
        "data_app_native_crash",
        "system_app_native_crash",
        "system_server_native_crash",
        "SYSTEM_TOMBSTONE",
        "SYSTEM_TOMBSTONE_PROTO",
        "system_server_watchdog",
        "system_server_lowmem",
        "data_app_wtf",
        "system_app_wtf",
        "system_server_wtf",
    )

    private val LOGCAT_EPOCH_REGEX = Regex(
        """^\s*(\d+(?:\.\d+)?)\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+([^:]+?)\s*:\s?(.*)$"""
    )
    private val DROPBOX_KV_REGEX = Regex("""^([A-Za-z-]+):\s*(.+)$""")
    private val TOMBSTONE_PID_REGEX = Regex(
        """pid:\s*(\d+)(?:,\s*tid:\s*(\d+))?(?:,\s*name:\s*([^>]+?))?\s*>>>\s*(.+?)\s*<<<"""
    )
    private val SIGNAL_REGEX = Regex(
        """(?:Fatal\s+)?signal\s+\d+\s*\([^)]+\)(?:,\s*code\s+[^\s,]+(?:\s*\([^)]+\))?)?""",
        RegexOption.IGNORE_CASE,
    )
    private val ABORT_MSG_REGEX = Regex("""Abort message:\s*'?(.+?)'?$""")
    private val FATAL_SIGNAL_PROC_REGEX = Regex("""pid\s+(\d+)\s*\(([^)]+)\)""")
    private val ANR_IN_REGEX = Regex("""ANR in\s+([^\s(]+)(?:\s*\(([^)]+)\))?""")
    private val EXCEPTION_LINE_REGEX = Regex(
        """^(?:Caused by:\s*)?([a-zA-Z0-9_.$]*(?:Exception|Error|Throwable|AssertionError)(?::.*)?)"""
    )
    private val PROCESS_LINE_REGEX = Regex("""Process:\s*([^\s,]+)(?:,\s*PID:\s*(\d+))?""")

    fun typeForDropBoxTag(tag: String): CrashType = when (tag) {
        "data_app_crash", "system_app_crash", "system_server_crash" -> CrashType.JAVA_CRASH
        "data_app_anr", "system_app_anr", "system_server_anr" -> CrashType.ANR
        "data_app_native_crash", "system_app_native_crash", "system_server_native_crash" ->
            CrashType.NATIVE_CRASH
        "SYSTEM_TOMBSTONE", "SYSTEM_TOMBSTONE_PROTO" -> CrashType.TOMBSTONE
        "system_server_watchdog" -> CrashType.WATCHDOG
        "system_server_lowmem" -> CrashType.LOW_MEMORY
        "data_app_wtf", "system_app_wtf", "system_server_wtf" -> CrashType.WTF
        else -> CrashType.OTHER
    }

    fun parseDropBoxText(
        tag: String,
        timestampMillis: Long,
        rawText: String,
    ): CrashEvent {
        val type = typeForDropBoxTag(tag)
        val lines = rawText.lineSequence().map { it.trimEnd() }.toList()

        var processName: String? = null
        var packageName: String? = null
        var pid: Int? = null
        var subject: String? = null
        var signal: String? = null
        var abortMessage: String? = null

        val headerScanLimit = minOf(lines.size, 80)
        for (i in 0 until headerScanLimit) {
            val line = lines[i].trim()
            if (line.isEmpty()) continue

            DROPBOX_KV_REGEX.matchEntire(line)?.let { match ->
                val key = match.groupValues[1]
                val value = match.groupValues[2].trim()
                when (key) {
                    "Process" -> if (processName == null) processName = value
                    "Package" -> if (packageName == null) {
                        packageName = value.substringBefore(' ').trim()
                    }
                    "PID" -> if (pid == null) pid = value.toIntOrNull()
                    "Subject" -> if (subject == null) subject = value
                }
            }

            if (processName == null || pid == null) {
                TOMBSTONE_PID_REGEX.find(line)?.let { match ->
                    if (pid == null) pid = match.groupValues[1].toIntOrNull()
                    if (processName == null) processName = match.groupValues[4].trim()
                }
            }
            if (signal == null) {
                SIGNAL_REGEX.find(line)?.let { signal = it.value.trim() }
            }
            if (abortMessage == null) {
                ABORT_MSG_REGEX.find(line)?.let { abortMessage = it.groupValues[1].trim() }
            }
        }

        val resolvedProcess = processName
            ?: packageName
            ?: if (tag.startsWith("system_server")) "system_server" else tag
        val resolvedPackage = packageName
            ?: resolvedProcess.takeIf { it.contains('.') && !it.startsWith('/') }?.substringBefore(':')

        val (extractedSignal, snippet) = extractSnippet(
            type = type,
            rawText = rawText,
            subject = subject,
            signal = signal,
            abortMessage = abortMessage,
        )

        return CrashEvent(
            id = "dropbox:$tag:$timestampMillis:$resolvedProcess:${pid ?: 0}",
            timestampMillis = timestampMillis,
            type = type,
            primarySource = CrashSource.DROPBOX,
            sources = listOf(CrashSource.DROPBOX),
            processName = resolvedProcess,
            packageName = resolvedPackage,
            pid = pid,
            signalOrException = extractedSignal,
            snippet = snippet,
            fullDetails = rawText.trim(),
            tags = listOf(tag),
        )
    }

    fun parseDropBoxBinaryTombstone(
        tag: String,
        timestampMillis: Long,
        byteSize: Long,
    ): CrashEvent {
        return CrashEvent(
            id = "dropbox:$tag:$timestampMillis:proto",
            timestampMillis = timestampMillis,
            type = CrashType.TOMBSTONE,
            primarySource = CrashSource.DROPBOX,
            sources = listOf(CrashSource.DROPBOX),
            processName = "native tombstone",
            signalOrException = "Binary protobuf tombstone",
            snippet = "Tombstone recorded in DropBox ($byteSize bytes). Text trace unavailable in proto entry.",
            fullDetails = "Tag: $tag\nTimestamp: $timestampMillis\nSize: $byteSize bytes\n\n" +
                "This DropBox entry is stored as a protobuf tombstone (SYSTEM_TOMBSTONE_PROTO). " +
                "Inspect the matching Logcat/ExitInfo entry or pull via `adb shell dumpsys dropbox --print $tag`.",
            tags = listOf(tag),
        )
    }

    private data class LogcatLine(
        val timestampMillis: Long,
        val pid: Int,
        val tid: Int,
        val level: String,
        val tag: String,
        val message: String,
        val raw: String,
    )

    fun parseLogcatCrashOutput(output: String): List<CrashEvent> {
        if (output.isBlank()) return emptyList()

        val parsedLines = mutableListOf<LogcatLine>()
        for (rawLine in output.lineSequence()) {
            val trimmed = rawLine.trimEnd()
            if (trimmed.isEmpty() || trimmed.startsWith("---------")) continue
            val match = LOGCAT_EPOCH_REGEX.matchEntire(trimmed) ?: continue
            val epochSeconds = match.groupValues[1].toDoubleOrNull() ?: continue
            val pid = match.groupValues[2].toIntOrNull() ?: continue
            val tid = match.groupValues[3].toIntOrNull() ?: continue
            val level = match.groupValues[4]
            val tag = match.groupValues[5].trim()
            val message = match.groupValues[6]
            parsedLines.add(
                LogcatLine(
                    timestampMillis = (epochSeconds * 1000.0).toLong(),
                    pid = pid,
                    tid = tid,
                    level = level,
                    tag = tag,
                    message = message,
                    raw = trimmed,
                )
            )
        }

        if (parsedLines.isEmpty()) return emptyList()

        // Group contiguous crash lines by PID and tight timestamp window.
        val groups = mutableListOf<MutableList<LogcatLine>>()
        for (line in parsedLines) {
            val startsNewCrash = line.message.startsWith("FATAL EXCEPTION") ||
                line.message.startsWith("*** *** ***") ||
                ANR_IN_REGEX.containsMatchIn(line.message)

            val lastGroup = groups.lastOrNull()
            val canAppend = lastGroup != null &&
                !startsNewCrash &&
                lastGroup.last().pid == line.pid &&
                abs(line.timestampMillis - lastGroup.last().timestampMillis) <= 2_000L

            if (canAppend) {
                lastGroup.add(line)
            } else {
                groups.add(mutableListOf(line))
            }
        }

        return groups.mapIndexed { index, group ->
            buildEventFromLogcatGroup(index, group)
        }
    }

    private fun buildEventFromLogcatGroup(index: Int, group: List<LogcatLine>): CrashEvent {
        val first = group.first()
        val combinedMessages = group.joinToString("\n") { it.message }
        val combinedRaw = group.joinToString("\n") { it.raw }

        val type = when {
            combinedMessages.contains("*** *** ***") ||
                group.any { it.tag == "DEBUG" && it.message.contains("backtrace:") } ->
                CrashType.TOMBSTONE
            combinedMessages.contains("Fatal signal", ignoreCase = true) ||
                group.any { it.tag == "libc" && it.level == "F" } ||
                group.any { it.tag == "DEBUG" && it.level == "F" } ->
                CrashType.NATIVE_CRASH
            ANR_IN_REGEX.containsMatchIn(combinedMessages) ->
                CrashType.ANR
            combinedMessages.contains("FATAL EXCEPTION") ||
                EXCEPTION_LINE_REGEX.containsMatchIn(combinedMessages) ->
                CrashType.JAVA_CRASH
            else -> CrashType.OTHER
        }

        var processName: String? = null
        var pid: Int? = first.pid
        var signal: String? = null
        var abortMessage: String? = null
        var subject: String? = null

        for (line in group) {
            val msg = line.message.trim()
            if (processName == null) {
                PROCESS_LINE_REGEX.find(msg)?.let {
                    processName = it.groupValues[1].trim()
                    if (it.groupValues[2].isNotEmpty()) {
                        pid = it.groupValues[2].toIntOrNull() ?: pid
                    }
                }
            }
            if (processName == null) {
                TOMBSTONE_PID_REGEX.find(msg)?.let {
                    pid = it.groupValues[1].toIntOrNull() ?: pid
                    processName = it.groupValues[4].trim()
                }
            }
            if (processName == null) {
                FATAL_SIGNAL_PROC_REGEX.find(msg)?.let {
                    pid = it.groupValues[1].toIntOrNull() ?: pid
                    processName = it.groupValues[2].trim()
                }
            }
            if (processName == null) {
                ANR_IN_REGEX.find(msg)?.let {
                    processName = it.groupValues[1].trim()
                    if (it.groupValues[2].isNotEmpty()) subject = it.groupValues[2].trim()
                }
            }
            if (signal == null) {
                SIGNAL_REGEX.find(msg)?.let { signal = it.value.trim() }
            }
            if (abortMessage == null) {
                ABORT_MSG_REGEX.find(msg)?.let { abortMessage = it.groupValues[1].trim() }
            }
        }

        val resolvedProcess = processName ?: "${first.tag} (pid ${first.pid})"
        val resolvedPackage = resolvedProcess
            .takeIf { it.contains('.') && !it.startsWith('/') && !it.contains(' ') }
            ?.substringBefore(':')

        val (extractedSignal, snippet) = extractSnippet(
            type = type,
            rawText = combinedMessages,
            subject = subject,
            signal = signal,
            abortMessage = abortMessage,
        )

        return CrashEvent(
            id = "logcat:${first.timestampMillis}:${first.pid}:$index",
            timestampMillis = first.timestampMillis,
            type = type,
            primarySource = CrashSource.LOGCAT,
            sources = listOf(CrashSource.LOGCAT),
            processName = resolvedProcess,
            packageName = resolvedPackage,
            pid = pid,
            signalOrException = extractedSignal,
            snippet = snippet,
            fullDetails = combinedRaw,
            tags = group.map { it.tag }.distinct(),
        )
    }

    fun extractSnippet(
        type: CrashType,
        rawText: String,
        subject: String? = null,
        signal: String? = null,
        abortMessage: String? = null,
    ): Pair<String?, String> {
        val lines = rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        return when (type) {
            CrashType.JAVA_CRASH, CrashType.WTF -> {
                val exceptionLine = lines.firstOrNull { EXCEPTION_LINE_REGEX.matches(it) }
                val causedByLine = lines.lastOrNull { it.startsWith("Caused by:") }
                val topFrame = lines.firstOrNull { it.startsWith("at ") }
                val headline = (causedByLine?.removePrefix("Caused by:")?.trim() ?: exceptionLine)
                    ?.substringBefore(':')
                    ?.substringAfterLast('.')
                val snippetParts = buildList {
                    if (exceptionLine != null) add(exceptionLine)
                    if (causedByLine != null && causedByLine != exceptionLine) add(causedByLine)
                    if (topFrame != null && size < 2) add(topFrame)
                    if (isEmpty()) addAll(lines.take(2))
                }
                headline to snippetParts.joinToString("\n").truncateSnippet()
            }

            CrashType.ANR -> {
                val reasonLine = subject
                    ?: lines.firstOrNull { it.startsWith("Reason:", ignoreCase = true) }
                        ?.removePrefix("Reason:")?.trim()
                    ?: lines.firstOrNull { it.contains("timed out", ignoreCase = true) }
                val detailLine = lines.firstOrNull {
                    it != reasonLine &&
                        (it.startsWith("Activity:") || it.startsWith("at ") || it.contains("main\" prio="))
                }
                val snippetParts = buildList {
                    if (!reasonLine.isNullOrBlank()) add(reasonLine)
                    if (!detailLine.isNullOrBlank()) add(detailLine)
                    if (isEmpty()) addAll(lines.take(2))
                }
                val headline = reasonLine?.substringBefore('(')?.trim() ?: "Application Not Responding"
                headline to snippetParts.joinToString("\n").truncateSnippet()
            }

            CrashType.NATIVE_CRASH, CrashType.TOMBSTONE -> {
                val fortifyLine = lines.firstOrNull { it.contains("FORTIFY:") }
                val firstFrame = lines.firstOrNull { it.startsWith("#00 ") || it.startsWith("#01 ") }
                val headline = signal
                    ?.replace(Regex("^Fatal\\s+", RegexOption.IGNORE_CASE), "")
                    ?.substringBefore(',')
                    ?: if (fortifyLine != null) "FORTIFY abort" else "Native crash"
                val snippetParts = buildList {
                    if (!abortMessage.isNullOrBlank()) add(abortMessage)
                    else if (!fortifyLine.isNullOrBlank()) add(fortifyLine)
                    if (!signal.isNullOrBlank()) add(signal)
                    if (!firstFrame.isNullOrBlank() && size < 2) add(firstFrame)
                    if (isEmpty()) addAll(lines.take(2))
                }
                headline to snippetParts.joinToString("\n").truncateSnippet()
            }

            CrashType.WATCHDOG -> {
                val headline = subject ?: lines.firstOrNull { it.contains("Blocked in") } ?: "Watchdog timeout"
                headline.truncateSnippet(60) to lines.take(3).joinToString("\n").truncateSnippet()
            }

            CrashType.LOW_MEMORY -> {
                val headline = "Low memory kill"
                headline to (subject ?: lines.firstOrNull() ?: "Terminated due to low memory").truncateSnippet()
            }

            CrashType.OTHER -> {
                val headline = subject ?: signal
                val snippet = lines.take(2).joinToString("\n").ifBlank { "Process exited abnormally" }
                headline to snippet.truncateSnippet()
            }
        }
    }

    fun mergeAndDeduplicate(events: List<CrashEvent>): List<CrashEvent> {
        if (events.isEmpty()) return emptyList()

        val sorted = events.sortedByDescending { it.timestampMillis }
        val merged = mutableListOf<CrashEvent>()

        for (candidate in sorted) {
            val matchIndex = merged.indexOfFirst { existing ->
                areSameCrash(existing, candidate)
            }
            if (matchIndex == -1) {
                merged.add(candidate)
            } else {
                val existing = merged[matchIndex]
                merged[matchIndex] = mergePair(existing, candidate)
            }
        }

        return merged.sortedByDescending { it.timestampMillis }
    }

    private fun areSameCrash(a: CrashEvent, b: CrashEvent): Boolean {
        if (abs(a.timestampMillis - b.timestampMillis) > DEDUP_WINDOW_MS) return false
        if (!areTypesCompatible(a.type, b.type)) return false

        val samePid = a.pid != null && b.pid != null && a.pid == b.pid
        val normA = normalizeProcess(a.packageName ?: a.processName)
        val normB = normalizeProcess(b.packageName ?: b.processName)
        val sameProcess = normA.isNotEmpty() && normA == normB

        return samePid || sameProcess
    }

    private fun areTypesCompatible(a: CrashType, b: CrashType): Boolean {
        if (a == b) return true
        val nativePair = setOf(CrashType.NATIVE_CRASH, CrashType.TOMBSTONE)
        return a in nativePair && b in nativePair
    }

    private fun normalizeProcess(value: String): String {
        return value.trim().lowercase().substringAfterLast('/')
    }

    private fun mergePair(a: CrashEvent, b: CrashEvent): CrashEvent {
        val preferred = if (priorityScore(a) >= priorityScore(b)) a else b
        val other = if (preferred === a) b else a

        val combinedSources = (a.sources + b.sources).distinct()
        val combinedTags = (a.tags + b.tags).distinct()
        val richerDetails = if (preferred.fullDetails.length >= other.fullDetails.length) {
            preferred.fullDetails
        } else {
            other.fullDetails
        }

        // Prefer TOMBSTONE label when merged with NATIVE_CRASH if tombstone detail exists
        val mergedType = if (
            CrashType.TOMBSTONE in listOf(a.type, b.type) &&
            CrashType.NATIVE_CRASH in listOf(a.type, b.type)
        ) {
            CrashType.TOMBSTONE
        } else {
            preferred.type
        }

        return preferred.copy(
            type = mergedType,
            sources = combinedSources,
            tags = combinedTags,
            packageName = preferred.packageName ?: other.packageName,
            appLabel = preferred.appLabel ?: other.appLabel,
            pid = preferred.pid ?: other.pid,
            signalOrException = preferred.signalOrException ?: other.signalOrException,
            snippet = if (preferred.snippet.length >= other.snippet.length &&
                !preferred.snippet.contains("unavailable")
            ) {
                preferred.snippet
            } else {
                other.snippet
            },
            fullDetails = richerDetails,
            timestampMillis = minOf(a.timestampMillis, b.timestampMillis),
        )
    }

    private fun priorityScore(event: CrashEvent): Int {
        val sourceScore = when (event.primarySource) {
            CrashSource.DROPBOX -> 300
            CrashSource.BUGREPORT -> 250
            CrashSource.LOGCAT -> 200
            CrashSource.EXIT_INFO -> 100
        }
        val lengthBonus = (event.fullDetails.length / 200).coerceAtMost(99)
        return sourceScore + lengthBonus
    }

    private fun String.truncateSnippet(maxLength: Int = 220): String {
        val clean = trim()
        if (clean.length <= maxLength) return clean
        return clean.take(maxLength - 1).trimEnd() + "…"
    }

    private const val DEDUP_WINDOW_MS = 5_000L
}
