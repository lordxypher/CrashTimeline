package com.example.myapplication.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.myapplication.R
import com.example.myapplication.data.CrashEvent
import com.example.myapplication.data.CrashType
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.StatusGrantedGreen
import com.example.myapplication.ui.theme.StatusWarningAmber
import kotlinx.coroutines.launch

@Composable
fun CrashTimelineRoute(viewModel: CrashTimelineViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var hasPausedOnce by remember { mutableStateOf(false) }
    var showCrashLab by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importFile(uri)
        }
    }

    fun launchImportPicker() {
        filePicker.launch(
            arrayOf(
                "application/zip",
                "application/x-zip-compressed",
                "text/plain",
                "text/x-log",
                "application/octet-stream",
            )
        )
    }

    // Automatically refresh after returning from the Android 13+ one-time log access prompt.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> hasPausedOnce = true
                Lifecycle.Event.ON_RESUME -> if (hasPausedOnce && state.isFullFlavor) {
                    viewModel.refresh()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.statusBannerMessage) {
        val msg = state.statusBannerMessage ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeStatusMessage()
    }

    fun copyAndNotify(label: String, text: String, toastMessage: String) {
        copyToClipboard(context, label, text)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(toastMessage)
        }
    }

    CrashTimelineScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onRefresh = { viewModel.refresh() },
        onImportFile = ::launchImportPicker,
        onClearImported = { viewModel.clearImportedFiles() },
        onToggleSearch = { viewModel.toggleSearchVisibility() },
        onSearchQueryChange = { viewModel.onSearchQueryChange(it) },
        onToggleType = { viewModel.toggleTypeFilter(it) },
        onSelectSingleType = { viewModel.selectSingleType(it) },
        onClearFilters = { viewModel.clearFilters() },
        onClearTypes = { viewModel.selectSingleType(null) },
        onCycleTimeRange = { viewModel.cycleTimeRange() },
        onSelectEvent = { viewModel.selectEvent(it) },
        onOpenSetup = { viewModel.setSetupSheetVisible(true) },
        onDismissBanner = { viewModel.dismissPermissionBanner() },
        onCopyAdbCommand = {
            val cmd = state.permissionStatus?.adbGrantCommand ?: return@CrashTimelineScreen
            copyAndNotify("ADB Grant Commands", cmd, "Copied ADB grant commands")
        },
        onOpenCrashLab = { showCrashLab = true },
        onShareTimeline = {
            shareText(context, "Android Crash Timeline", viewModel.buildExportText())
        },
    )

    CrashLabHost(
        visible = showCrashLab,
        onDismiss = { showCrashLab = false },
        onCopyText = { label, text -> copyAndNotify(label, text, "Copied $label") },
    )

    state.selectedEvent?.let { event ->
        CrashDetailBottomSheet(
            event = event,
            onDismiss = { viewModel.selectEvent(null) },
            onCopySnippet = {
                copyAndNotify("Crash Snippet", event.snippet, "Snippet copied")
            },
            onCopyFullLog = {
                copyAndNotify("Crash Log", event.fullDetails.ifBlank { event.snippet }, "Full log copied")
            },
            onShare = {
                val shareBody = buildString {
                    appendLine("[${event.type.label}] ${event.processName}")
                    appendLine("Time: ${formatFullTimestamp(event.timestampMillis)}")
                    event.pid?.let { appendLine("PID: $it") }
                    event.signalOrException?.let { appendLine("Error: $it") }
                    appendLine()
                    appendLine(event.fullDetails.ifBlank { event.snippet })
                }
                shareText(context, "${event.type.label} - ${event.displayTitle}", shareBody)
            },
        )
    }

    if (state.showSetupSheet) {
        state.permissionStatus?.let { status ->
            PermissionsSetupBottomSheet(
                permissionStatus = status,
                editionLabel = state.editionLabel,
                sourceCounts = state.sourceCounts,
                sourceNotes = state.sourceNotes,
                importedFileSummaries = state.importedFileSummaries,
                onDismiss = { viewModel.setSetupSheetVisible(false) },
                onImportFile = {
                    viewModel.setSetupSheetVisible(false)
                    launchImportPicker()
                },
                onClearImported = { viewModel.clearImportedFiles() },
                onCopyAdbCommand = {
                    copyAndNotify("ADB Grant Commands", status.adbGrantCommand, "Copied ADB grant commands")
                },
                onRecheckRefresh = {
                    viewModel.setSetupSheetVisible(false)
                    viewModel.refresh()
                },
                onTriggerTestJavaCrash = {
                    throw RuntimeException("Crash Timeline verification test crash")
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrashTimelineScreen(
    state: CrashTimelineUiState,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onRefresh: () -> Unit,
    onImportFile: () -> Unit,
    onClearImported: () -> Unit,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleType: (CrashType) -> Unit,
    onSelectSingleType: (CrashType?) -> Unit,
    onClearFilters: () -> Unit,
    onClearTypes: () -> Unit,
    onCycleTimeRange: () -> Unit,
    onSelectEvent: (CrashEvent) -> Unit,
    onOpenSetup: () -> Unit,
    onDismissBanner: () -> Unit,
    onCopyAdbCommand: () -> Unit,
    onOpenCrashLab: () -> Unit = {},
    onShareTimeline: () -> Unit,
) {
    val permissions = state.permissionStatus
    val showFullAccessWarning = state.isFullFlavor && permissions != null && !permissions.hasFullAccess

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                title = {
                    Column {
                        Text(
                            text = "Crash Timeline",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = buildString {
                            append("${state.filteredEvents.size}")
                            if (state.hasActiveFilters && state.filteredEvents.size != state.allEvents.size) {
                                append(" of ${state.allEvents.size}")
                            }
                            append(if (state.allEvents.size == 1) " event" else " events")
                            append(" · ")
                            append(
                                if (!state.isFullFlavor) {
                                    if (state.importedFileSummaries.isNotEmpty()) "Imported" else "Play Edition"
                                } else {
                                    permissions?.summaryLabel ?: "Full Edition"
                                }
                            )
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (!showFullAccessWarning && (permissions?.hasFullAccess == true || state.importedFileSummaries.isNotEmpty())) {
                                StatusGrantedGreen
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    var menuExpanded by remember { mutableStateOf(false) }

                    CrashLabTopBarAction(onClick = onOpenCrashLab)
                    IconButton(onClick = onToggleSearch) {
                        Icon(
                            painter = painterResource(
                                if (state.isSearchVisible) R.drawable.ic_close else R.drawable.ic_search
                            ),
                            contentDescription = "Search crashes",
                        )
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = "Refresh timeline",
                        )
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            BadgedBox(
                                badge = {
                                    if (showFullAccessWarning) {
                                        Badge(containerColor = StatusWarningAmber)
                                    }
                                }
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_more_vert),
                                    contentDescription = "More options",
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Import Bugreport / Log") },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_upload_file),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onImportFile()
                                },
                            )
                            if (state.filteredEvents.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Share Timeline") },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_share),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onShareTimeline()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Data Sources & Setup") },
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_shield),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSetup()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (state.isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = if (state.isFullFlavor) {
                                "Scanning DropBox, ExitInfo, and Logcat…"
                            } else {
                                "Loading crash timeline…"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    if (state.isImporting) {
                        item(key = "import_progress") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "Parsing bugreport / crash log…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Expandable search bar
                    item(key = "search_bar") {
                        AnimatedVisibility(visible = state.isSearchVisible) {
                            OutlinedTextField(
                                value = state.searchQuery,
                                onValueChange = onSearchQueryChange,
                                placeholder = { Text("Search process, exception, SIGABRT, trace…") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                trailingIcon = {
                                    if (state.searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { onSearchQueryChange("") }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_close),
                                                contentDescription = "Clear search",
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Play Edition: clean import prompt card (zero ADB/restricted permission wording)
                    if (!state.isFullFlavor && state.importedFileSummaries.isEmpty()) {
                        item(key = "play_import_card") {
                            ImportBugreportCard(
                                onImportClick = onImportFile,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }

                    // Full Edition: permission notice banner when system access not yet granted
                    if (showFullAccessWarning && state.showPermissionBanner) {
                        item(key = "permission_banner") {
                            PermissionBanner(
                                permissionStatus = permissions,
                                onCopyAdbCommand = onCopyAdbCommand,
                                onOpenSetup = onOpenSetup,
                                onDismiss = onDismissBanner,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }

                    // Imported files summary strip
                    if (state.importedFileSummaries.isNotEmpty()) {
                        item(key = "imported_strip") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_upload_file),
                                        contentDescription = null,
                                        tint = StatusGrantedGreen,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = state.importedFileSummaries.last(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = onClearImported) {
                                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }

                    // Summary KPI strip
                    item(key = "summary_strip") {
                        SummaryMetricStrip(
                            typeCounts = state.typeCounts,
                            selectedTypes = state.selectedTypes,
                            onTypeClick = { onSelectSingleType(it) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }

                    // Filter chips row
                    item(key = "filter_chips") {
                        FilterChipsRow(
                            selectedTypes = state.selectedTypes,
                            typeCounts = state.typeCounts,
                            timeRange = state.timeRange,
                            onToggleType = onToggleType,
                            onClearTypes = onClearTypes,
                            onCycleTimeRange = onCycleTimeRange,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }

                    // Error banner if load/import threw unexpectedly
                    state.errorMessage?.let { msg ->
                        item(key = "error_banner") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }

                    // Empty state or day-grouped timeline
                    if (state.daySections.isEmpty()) {
                        item(key = "empty_state") {
                            TimelineEmptyState(
                                hasActiveFilters = state.hasActiveFilters,
                                isFullFlavor = state.isFullFlavor,
                                hasLimitedAccess = showFullAccessWarning,
                                onClearFilters = onClearFilters,
                                onImportFile = onImportFile,
                                onOpenSetup = onOpenSetup,
                                onRefresh = onRefresh,
                            )
                        }
                    } else {
                        for (section in state.daySections) {
                            item(key = "header_${section.dateKey}") {
                                DaySectionHeader(
                                    label = section.label,
                                    count = section.events.size,
                                )
                            }
                            itemsIndexed(
                                items = section.events,
                                key = { _, event -> event.id },
                            ) { index, event ->
                                CrashTimelineItem(
                                    event = event,
                                    isFirstInSection = index == 0,
                                    isLastInSection = index == section.events.lastIndex,
                                    onClick = { onSelectEvent(event) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineEmptyState(
    hasActiveFilters: Boolean,
    isFullFlavor: Boolean,
    hasLimitedAccess: Boolean,
    onClearFilters: () -> Unit,
    onImportFile: () -> Unit,
    onOpenSetup: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(
                        when {
                            hasActiveFilters -> R.drawable.ic_search
                            !isFullFlavor -> R.drawable.ic_upload_file
                            else -> R.drawable.ic_check_circle
                        }
                    ),
                    contentDescription = null,
                    tint = when {
                        hasActiveFilters || !isFullFlavor -> MaterialTheme.colorScheme.primary
                        else -> StatusGrantedGreen
                    },
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Text(
            text = if (hasActiveFilters) "No matching crashes" else "No crashes recorded",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = when {
                hasActiveFilters -> "Try clearing your type, time range, or search filters."
                !isFullFlavor -> "Import an Android bugreport.zip, tombstone, ANR trace, or logcat crash file to build a full timeline."
                hasLimitedAccess -> "Grant ADB permissions for live cross-app crashes, or import a bugreport.zip right away."
                else -> "Everything looks clean across live sources. Pull down to refresh or import a bugreport.zip."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        when {
            hasActiveFilters -> Button(onClick = onClearFilters) { Text("Clear filters") }
            !isFullFlavor -> Button(onClick = onImportFile) { Text("Import Bugreport / Log") }
            hasLimitedAccess -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenSetup) { Text("ADB Setup") }
                    OutlinedButton(onClick = onImportFile) { Text("Import File") }
                }
            }
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRefresh) { Text("Refresh") }
                    Button(onClick = onImportFile) { Text("Import File") }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, subject: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Share crash info"))
}

@Preview(name = "Timeline - Play Edition (Light)", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun CrashTimelinePlayLightPreview() {
    MyApplicationTheme(darkTheme = false, dynamicColor = false) {
        CrashTimelineScreen(
            state = SampleCrashData.uiState(fullAccess = false, isFullFlavor = false),
            onRefresh = {},
            onImportFile = {},
            onClearImported = {},
            onToggleSearch = {},
            onSearchQueryChange = {},
            onToggleType = {},
            onSelectSingleType = {},
            onClearFilters = {},
            onClearTypes = {},
            onCycleTimeRange = {},
            onSelectEvent = {},
            onOpenSetup = {},
            onDismissBanner = {},
            onCopyAdbCommand = {},
            onShareTimeline = {},
        )
    }
}

@Preview(name = "Timeline - Full Edition (Dark)", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun CrashTimelineDarkPreview() {
    MyApplicationTheme(darkTheme = true, dynamicColor = false) {
        CrashTimelineScreen(
            state = SampleCrashData.uiState(fullAccess = true, isFullFlavor = true),
            onRefresh = {},
            onImportFile = {},
            onClearImported = {},
            onToggleSearch = {},
            onSearchQueryChange = {},
            onToggleType = {},
            onSelectSingleType = {},
            onClearFilters = {},
            onClearTypes = {},
            onCycleTimeRange = {},
            onSelectEvent = {},
            onOpenSetup = {},
            onDismissBanner = {},
            onCopyAdbCommand = {},
            onShareTimeline = {},
        )
    }
}
