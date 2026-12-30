package com.example.myapplication.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.CrashEvent
import com.example.myapplication.data.CrashRepository
import com.example.myapplication.data.CrashSource
import com.example.myapplication.data.CrashType
import com.example.myapplication.data.FlavorCrashConfig
import com.example.myapplication.data.PermissionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class TimeRange(val label: String, val durationMillis: Long?) {
    ALL("All time", null),
    LAST_24H("24h", TimeUnit.HOURS.toMillis(24)),
    LAST_7D("7d", TimeUnit.DAYS.toMillis(7)),
    LAST_30D("30d", TimeUnit.DAYS.toMillis(30)),
}

data class TimelineDaySection(
    val dateKey: String,
    val label: String,
    val events: List<CrashEvent>,
)

data class CrashTimelineUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isImporting: Boolean = false,
    val isFullFlavor: Boolean = FlavorCrashConfig.IS_FULL_FLAVOR,
    val editionLabel: String = FlavorCrashConfig.EDITION_LABEL,
    val allEvents: List<CrashEvent> = emptyList(),
    val filteredEvents: List<CrashEvent> = emptyList(),
    val daySections: List<TimelineDaySection> = emptyList(),
    val importedFileSummaries: List<String> = emptyList(),
    val typeCounts: Map<CrashType, Int> = emptyMap(),
    val sourceCounts: Map<CrashSource, Int> = emptyMap(),
    val sourceNotes: List<String> = emptyList(),
    val permissionStatus: PermissionStatus? = null,
    val selectedTypes: Set<CrashType> = emptySet(),
    val selectedSource: CrashSource? = null,
    val timeRange: TimeRange = TimeRange.ALL,
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val selectedEvent: CrashEvent? = null,
    val showSetupSheet: Boolean = false,
    val showPermissionBanner: Boolean = true,
    val lastUpdatedMillis: Long? = null,
    val statusBannerMessage: String? = null,
    val errorMessage: String? = null,
) {
    val hasActiveFilters: Boolean
        get() = selectedTypes.isNotEmpty() ||
            selectedSource != null ||
            timeRange != TimeRange.ALL ||
            searchQuery.isNotBlank()
}

class CrashTimelineViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CrashRepository(application.applicationContext)
    private val importedEvents = mutableListOf<CrashEvent>()

    private val _uiState = MutableStateFlow(CrashTimelineUiState())
    val uiState: StateFlow<CrashTimelineUiState> = _uiState.asStateFlow()

    init {
        refresh(isInitialLoad = true)
    }

    fun refresh(isInitialLoad: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = isInitialLoad,
                    isRefreshing = !isInitialLoad,
                    errorMessage = null,
                )
            }
            try {
                val result = repository.loadTimeline(importedEvents = importedEvents.toList())
                _uiState.update { state ->
                    val next = state.copy(
                        isLoading = false,
                        isRefreshing = false,
                        allEvents = result.events,
                        permissionStatus = result.permissionStatus,
                        sourceCounts = result.sourceCounts,
                        sourceNotes = result.sourceNotes,
                        lastUpdatedMillis = result.loadedAtMillis,
                        typeCounts = result.events.groupingBy { it.type }.eachCount(),
                    )
                    applyFilters(next)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = e.message ?: "Failed to load crash timeline",
                    )
                }
            }
        }
    }

    fun importFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, errorMessage = null) }
            try {
                val imported = repository.importFromUri(uri)
                importedEvents.addAll(imported.events)
                val summary = "${imported.fileName} · ${imported.sectionSummary}"
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        importedFileSummaries = (it.importedFileSummaries + summary).distinct(),
                        statusBannerMessage = "Imported ${imported.sectionSummary}",
                    )
                }
                refresh(isInitialLoad = false)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = "Import failed: ${e.message ?: e.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun clearImportedFiles() {
        importedEvents.clear()
        _uiState.update {
            it.copy(
                importedFileSummaries = emptyList(),
                statusBannerMessage = "Cleared imported files",
            )
        }
        refresh(isInitialLoad = false)
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun toggleTypeFilter(type: CrashType) {
        _uiState.update { state ->
            val updated = state.selectedTypes.toMutableSet()
            if (!updated.add(type)) {
                updated.remove(type)
            }
            applyFilters(state.copy(selectedTypes = updated))
        }
    }

    fun selectSingleType(type: CrashType?) {
        _uiState.update { state ->
            val updated = if (type == null || state.selectedTypes == setOf(type)) {
                emptySet()
            } else {
                setOf(type)
            }
            applyFilters(state.copy(selectedTypes = updated))
        }
    }

    fun selectSourceFilter(source: CrashSource?) {
        _uiState.update { state ->
            val nextSource = if (state.selectedSource == source) null else source
            applyFilters(state.copy(selectedSource = nextSource))
        }
    }

    fun cycleTimeRange() {
        val values = TimeRange.entries
        _uiState.update { state ->
            val next = values[(values.indexOf(state.timeRange) + 1) % values.size]
            applyFilters(state.copy(timeRange = next))
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { state ->
            applyFilters(state.copy(searchQuery = query))
        }
    }

    fun toggleSearchVisibility() {
        _uiState.update { state ->
            val nextVisible = !state.isSearchVisible
            val nextQuery = if (nextVisible) state.searchQuery else ""
            applyFilters(state.copy(isSearchVisible = nextVisible, searchQuery = nextQuery))
        }
    }

    fun clearFilters() {
        _uiState.update { state ->
            applyFilters(
                state.copy(
                    selectedTypes = emptySet(),
                    selectedSource = null,
                    timeRange = TimeRange.ALL,
                    searchQuery = "",
                )
            )
        }
    }

    fun selectEvent(event: CrashEvent?) {
        _uiState.update { it.copy(selectedEvent = event) }
    }

    fun setSetupSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showSetupSheet = visible) }
    }

    fun dismissPermissionBanner() {
        _uiState.update { it.copy(showPermissionBanner = false) }
    }

    fun buildExportText(): String {
        val state = _uiState.value
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
        return buildString {
            appendLine("Android Crash Timeline Export (${state.filteredEvents.size} events · ${state.editionLabel})")
            appendLine("Generated: ${df.format(Date())}")
            state.permissionStatus?.let { appendLine("Access: ${it.summaryLabel}") }
            appendLine("=".repeat(60))
            appendLine()
            for (event in state.filteredEvents) {
                appendLine(
                    "[${df.format(Date(event.timestampMillis))}] ${event.type.label.uppercase()} · ${event.processName}" +
                        (event.pid?.let { " (PID $it)" } ?: "")
                )
                appendLine("Sources: ${event.sources.joinToString { it.label }}")
                event.signalOrException?.let { appendLine("Error: $it") }
                appendLine("Snippet: ${event.snippet.replace('\n', ' ')}")
                appendLine("-".repeat(40))
            }
        }.trimEnd()
    }

    private fun applyFilters(state: CrashTimelineUiState): CrashTimelineUiState {
        val now = System.currentTimeMillis()
        val cutoff = state.timeRange.durationMillis?.let { now - it }
        val query = state.searchQuery.trim().lowercase(Locale.getDefault())

        val filtered = state.allEvents.filter { event ->
            val matchesType = state.selectedTypes.isEmpty() || event.type in state.selectedTypes
            val matchesSource = state.selectedSource == null || state.selectedSource in event.sources
            val matchesTime = cutoff == null || event.timestampMillis >= cutoff
            val matchesQuery = query.isEmpty() ||
                event.processName.lowercase(Locale.getDefault()).contains(query) ||
                (event.packageName?.lowercase(Locale.getDefault())?.contains(query) == true) ||
                (event.appLabel?.lowercase(Locale.getDefault())?.contains(query) == true) ||
                (event.signalOrException?.lowercase(Locale.getDefault())?.contains(query) == true) ||
                event.snippet.lowercase(Locale.getDefault()).contains(query) ||
                event.fullDetails.lowercase(Locale.getDefault()).contains(query) ||
                event.tags.any { it.lowercase(Locale.getDefault()).contains(query) }

            matchesType && matchesSource && matchesTime && matchesQuery
        }

        return state.copy(
            filteredEvents = filtered,
            daySections = groupEventsByDay(filtered),
        )
    }

    companion object {
        fun groupEventsByDay(events: List<CrashEvent>): List<TimelineDaySection> {
            if (events.isEmpty()) return emptyList()
            val keyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            val displayFormat = SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
            val todayKey = keyFormat.format(Date())
            val yesterdayKey = keyFormat.format(Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)))

            return events.groupBy { keyFormat.format(Date(it.timestampMillis)) }
                .entries
                .map { (key, dayEvents) ->
                    val label = when (key) {
                        todayKey -> "Today"
                        yesterdayKey -> "Yesterday"
                        else -> displayFormat.format(Date(dayEvents.first().timestampMillis))
                    }
                    TimelineDaySection(
                        dateKey = key,
                        label = label,
                        events = dayEvents.sortedByDescending { it.timestampMillis },
                    )
                }
        }
    }
}
