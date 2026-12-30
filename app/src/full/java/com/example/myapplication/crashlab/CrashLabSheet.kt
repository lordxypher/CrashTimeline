package com.example.myapplication.crashlab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.R
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.StatusGrantedGreen
import com.example.myapplication.ui.theme.StatusWarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CrashLabBottomSheet(
    onDismiss: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    nativeLoadedOverride: Boolean? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val nativeLoaded = nativeLoadedOverride ?: NativeCrashBridge.isLoaded
    val privStatus by PrivilegedExecutor.status.collectAsState()

    val ownPackage = context.packageName
    var targetPackage by remember { mutableStateOf(ownPackage) }
    var targetLabel by remember { mutableStateOf("This App (Crash Timeline Full)") }
    val isTargetingSelf = targetPackage == ownPackage

    var selectedType by remember { mutableStateOf(CrashLabType.JAVA) }
    var selectedJavaPreset by remember { mutableStateOf(JavaCrashPreset.NULL_POINTER) }
    var runOnBackground by remember { mutableStateOf(false) }
    var customMessage by remember { mutableStateOf("") }

    var selectedAnrPreset by remember { mutableStateOf(AnrPreset.MAIN_THREAD_SLEEP) }
    var selectedSignal by remember { mutableStateOf(PosixSignalPreset.SIGABRT) }
    var selectedNativePreset by remember { mutableStateOf(NativeFaultPreset.NULL_DEREF) }
    var exitCodeText by remember { mutableStateOf("42") }

    // External-app execution state
    var executionMode by remember { mutableStateOf(ExecutionMode.SHIZUKU) }
    var isRunningCommand by remember { mutableStateOf(false) }
    var lastCommandResult by remember { mutableStateOf<ShellCommandResult?>(null) }
    var showAdbFallback by remember { mutableStateOf(false) }

    // App picker state
    var showAppPicker by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var appFilterQuery by remember { mutableStateOf("") }

    // Confirmation dialog
    var pendingConfirmTitle by remember { mutableStateOf<String?>(null) }
    var pendingConfirmBody by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(Unit) {
        if (nativeLoadedOverride == null) {
            PrivilegedExecutor.initialize(context)
            PrivilegedExecutor.probeRoot()
        }
    }

    LaunchedEffect(privStatus.shizukuPermissionGranted, privStatus.shizukuAvailable) {
        if (nativeLoadedOverride == null &&
            privStatus.shizukuAvailable &&
            privStatus.shizukuPermissionGranted &&
            !privStatus.shizukuServiceBound
        ) {
            PrivilegedExecutor.bindShizukuService(context)
        }
    }

    LaunchedEffect(showAppPicker) {
        if (showAppPicker && installedApps.isEmpty()) {
            installedApps = withContext(Dispatchers.IO) {
                PrivilegedExecutor.listInstalledApps(context)
            }
        }
    }

    fun confirm(title: String, body: String, action: () -> Unit) {
        pendingConfirmTitle = title
        pendingConfirmBody = body
        pendingAction = action
    }

    fun runPrivileged(block: suspend () -> ShellCommandResult) {
        scope.launch {
            isRunningCommand = true
            lastCommandResult = try {
                block()
            } catch (t: Throwable) {
                ShellCommandResult(-1, t.message ?: t.javaClass.simpleName, executionMode)
            }
            isRunningCommand = false
        }
    }

    val modeReady = when (executionMode) {
        ExecutionMode.SHIZUKU -> privStatus.shizukuReady
        ExecutionMode.ROOT -> privStatus.rootAvailable
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_science),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Crash Lab",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Pick target app, crash type, and specific trigger",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 1. TARGET APP CARD (defaults to this app!)
            SectionLabel("TARGET APP")
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isTargetingSelf) {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAppPicker = true },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = targetLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isTargetingSelf) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = StatusGrantedGreen.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = "DEFAULT",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = StatusGrantedGreen,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = targetPackage,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = { showAppPicker = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text("Change")
                    }
                }
            }

            // When targeting ANOTHER app, show Shizuku / Root backend strip
            if (!isTargetingSelf) {
                PrivilegedBackendCard(
                    executionMode = executionMode,
                    onModeChange = { executionMode = it },
                    privStatus = privStatus,
                    isRunning = isRunningCommand,
                    onAuthorizeShizuku = { PrivilegedExecutor.requestShizukuPermissionAndBind(context) },
                    onRecheckRoot = { scope.launch { PrivilegedExecutor.probeRoot() } },
                    onGrantPerms = {
                        runPrivileged { PrivilegedExecutor.grantOwnCrashPermissions(context, executionMode) }
                    },
                )
            }

            // 2. CRASH TYPE SELECTOR
            SectionLabel("CRASH TYPE")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CrashLabType.entries.forEach { type ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = { selectedType = type },
                        label = { Text(type.label) },
                    )
                }
            }

            // 3. SPECIFIC TRIGGER CONTROLS (unified for both self & external apps!)
            SectionLabel("TRIGGER")
            when (selectedType) {
                CrashLabType.JAVA -> {
                    if (isTargetingSelf) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            JavaCrashPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = selectedJavaPreset == preset,
                                    onClick = { selectedJavaPreset = preset },
                                    label = { Text(preset.title) },
                                )
                            }
                        }
                        Text(
                            text = selectedJavaPreset.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Run on background thread", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    if (runOnBackground) "Throws on CrashLab-Worker thread" else "Throws on Main (UI) thread",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = runOnBackground, onCheckedChange = { runOnBackground = it })
                        }
                        OutlinedTextField(
                            value = customMessage,
                            onValueChange = { customMessage = it },
                            label = { Text("Custom message (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                confirm(
                                    title = "Trigger ${selectedJavaPreset.title}?",
                                    body = "Crashes this app immediately on the ${if (runOnBackground) "background" else "main"} thread. Reopen afterward to inspect it in the timeline.",
                                ) {
                                    CrashLabEngine.triggerJavaCrash(selectedJavaPreset, runOnBackground, customMessage)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Trigger ${selectedJavaPreset.title}")
                        }
                    } else {
                        Text(
                            text = "Android lets you request a crash in another app via `am crash <package>` (works on emulators, userdebug, or debuggable apps). Specific Java exception types can only be thrown inside our own process.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    confirm(
                                        title = "Run am crash on $targetPackage?",
                                        body = "Uses ${executionMode.label} to run `am crash $targetPackage`.",
                                    ) {
                                        runPrivileged { PrivilegedExecutor.crashPackage(targetPackage, executionMode) }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Send am crash")
                            }
                            OutlinedButton(
                                onClick = {
                                    confirm(
                                        title = "Force-stop $targetPackage?",
                                        body = "Uses ${executionMode.label} to stop $targetPackage.",
                                    ) {
                                        runPrivileged { PrivilegedExecutor.forceStopPackage(targetPackage, executionMode) }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                            ) {
                                Text("Force Stop")
                            }
                        }
                    }
                }

                CrashLabType.ANR -> {
                    if (isTargetingSelf) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnrPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = selectedAnrPreset == preset,
                                    onClick = { selectedAnrPreset = preset },
                                    label = { Text(preset.title) },
                                )
                            }
                        }
                        Text(
                            text = selectedAnrPreset.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                confirm(
                                    title = "Trigger ${selectedAnrPreset.title}?",
                                    body = "Freezes the UI thread. Tap the screen a few times so Android generates a real ANR trace.",
                                ) {
                                    onDismiss()
                                    CrashLabEngine.triggerAnr(context, selectedAnrPreset)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Trigger ANR")
                        }
                    } else {
                        Text(
                            text = "Android has no direct remote-ANR command for another app. You can send SIGQUIT (3) to dump its thread traces or run a Monkey stress test from ADB:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    confirm(
                                        title = "Send SIGQUIT (3) to $targetPackage?",
                                        body = "Dumps thread traces for $targetPackage via ${executionMode.label}.",
                                    ) {
                                        runPrivileged {
                                            PrivilegedExecutor.sendSignalToPackage(
                                                targetPackage,
                                                PosixSignalPreset.SIGQUIT,
                                                executionMode,
                                            )
                                        }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Dump Traces (SIGQUIT)")
                            }
                        }
                        val monkeyCmd = "adb shell monkey -p $targetPackage --throttle 50 -v 500"
                        OutlinedButton(
                            onClick = { onCopyText("ADB Monkey Command", monkeyCmd) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_copy),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Monkey Stress Test Cmd")
                        }
                    }
                }

                CrashLabType.SIGNAL -> {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PosixSignalPreset.entries.forEach { sig ->
                            FilterChip(
                                selected = selectedSignal == sig,
                                onClick = { selectedSignal = sig },
                                label = { Text("${sig.signalName} (${sig.signalNumber})") },
                            )
                        }
                    }
                    Text(
                        text = selectedSignal.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (isTargetingSelf) {
                        Button(
                            onClick = {
                                confirm(
                                    title = "Send ${selectedSignal.signalName} (${selectedSignal.signalNumber})?",
                                    body = if (selectedSignal.usuallyFatal) {
                                        "Calls Process.sendSignal(myPid, ${selectedSignal.signalNumber}). Terminates this app and records the signal/tombstone."
                                    } else {
                                        "Sends ${selectedSignal.signalName} to dump thread traces without terminating the app."
                                    },
                                ) {
                                    onDismiss()
                                    CrashLabEngine.sendPosixSignal(selectedSignal)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Send ${selectedSignal.signalName} to This App")
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = exitCodeText,
                                onValueChange = { if (it.length <= 3) exitCodeText = it.filter(Char::isDigit) },
                                label = { Text("Exit code") },
                                singleLine = true,
                                modifier = Modifier.width(120.dp),
                            )
                            OutlinedButton(
                                onClick = {
                                    val code = exitCodeText.toIntOrNull() ?: 42
                                    confirm(
                                        title = "Call exitProcess($code)?",
                                        body = "Terminates this process with status code $code.",
                                    ) {
                                        CrashLabEngine.triggerProcessExit(code)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Exit With Code")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    confirm(
                                        title = "Send ${selectedSignal.signalName} to $targetPackage?",
                                        body = "Uses ${executionMode.label} to run `kill -${selectedSignal.signalNumber}` on running PID(s) of $targetPackage.",
                                    ) {
                                        runPrivileged {
                                            PrivilegedExecutor.sendSignalToPackage(
                                                targetPackage,
                                                selectedSignal,
                                                executionMode,
                                            )
                                        }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Send ${selectedSignal.signalName}")
                            }
                            OutlinedButton(
                                onClick = {
                                    confirm(
                                        title = "Force-stop $targetPackage?",
                                        body = "Uses ${executionMode.label} to stop $targetPackage.",
                                    ) {
                                        runPrivileged { PrivilegedExecutor.forceStopPackage(targetPackage, executionMode) }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                            ) {
                                Text("Force Stop")
                            }
                        }
                    }
                }

                CrashLabType.NATIVE -> {
                    if (isTargetingSelf) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (nativeLoaded) R.drawable.ic_check_circle else R.drawable.ic_warning
                                    ),
                                    contentDescription = null,
                                    tint = if (nativeLoaded) StatusGrantedGreen else StatusWarningAmber,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (nativeLoaded) {
                                        "libcrashlab.so loaded — authentic C++ tombstones ready"
                                    } else {
                                        "libcrashlab.so unavailable (${NativeCrashBridge.loadError ?: "install NDK"})"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            NativeFaultPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = selectedNativePreset == preset,
                                    onClick = { selectedNativePreset = preset },
                                    label = { Text(preset.title) },
                                )
                            }
                        }
                        Text(
                            text = "${selectedNativePreset.description} · Expected: ${selectedNativePreset.signalHint}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (selectedNativePreset == NativeFaultPreset.ABORT_MSG) {
                            OutlinedTextField(
                                value = customMessage,
                                onValueChange = { customMessage = it },
                                label = { Text("Custom Abort message") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (selectedNativePreset == NativeFaultPreset.RAISE_SELECTED_SIGNAL) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PosixSignalPreset.entries.forEach { sig ->
                                    FilterChip(
                                        selected = selectedSignal == sig,
                                        onClick = { selectedSignal = sig },
                                        label = { Text(sig.signalName) },
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = {
                                confirm(
                                    title = "Trigger native ${selectedNativePreset.title}?",
                                    body = "Calls libcrashlab.so to produce an authentic C++ fault and debuggerd tombstone.",
                                ) {
                                    onDismiss()
                                    CrashLabEngine.triggerNativeFault(
                                        preset = selectedNativePreset,
                                        selectedSignal = selectedSignal,
                                        customMessage = customMessage,
                                    )
                                }
                            },
                            enabled = nativeLoaded,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Trigger Native Fault")
                        }
                    } else {
                        Text(
                            text = "Custom C++ faults can only run inside this app's process. To trigger a native tombstone on $targetPackage, send SIGSEGV (11) or SIGABRT (6) instead:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    confirm(
                                        title = "Send SIGSEGV (11) to $targetPackage?",
                                        body = "Sends SIGSEGV via ${executionMode.label} to trigger a native crash/tombstone.",
                                    ) {
                                        runPrivileged {
                                            PrivilegedExecutor.sendSignalToPackage(
                                                targetPackage,
                                                PosixSignalPreset.SIGSEGV,
                                                executionMode,
                                            )
                                        }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Send SIGSEGV")
                            }
                            OutlinedButton(
                                onClick = {
                                    confirm(
                                        title = "Send SIGABRT (6) to $targetPackage?",
                                        body = "Sends SIGABRT via ${executionMode.label} to trigger a native crash/tombstone.",
                                    ) {
                                        runPrivileged {
                                            PrivilegedExecutor.sendSignalToPackage(
                                                targetPackage,
                                                PosixSignalPreset.SIGABRT,
                                                executionMode,
                                            )
                                        }
                                    }
                                },
                                enabled = modeReady && !isRunningCommand,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Send SIGABRT")
                            }
                        }
                    }
                }
            }

            // Live command output for external-app triggers
            if (isRunningCommand) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Running via ${executionMode.label}…", style = MaterialTheme.typography.bodySmall)
                }
            }

            lastCommandResult?.let { result ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (result.isSuccess) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${result.mode.label} · exit ${result.exitCode}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (result.isSuccess) StatusGrantedGreen else MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = result.output.ifBlank { "(no output)" },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            ),
                        )
                    }
                }
            }

            // Collapsible ADB commands helper for any selected external app
            if (!isTargetingSelf) {
                TextButton(
                    onClick = { showAdbFallback = !showAdbFallback },
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text(if (showAdbFallback) "Hide ADB Commands" else "Show ADB Commands (from PC)")
                }
                if (showAdbFallback) {
                    val cmds = CrashLabEngine.buildAdbCommandsForPackage(targetPackage, selectedSignal)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp),
                        ) {
                            Text(
                                text = cmds,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                ),
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onCopyText("ADB Crash Commands", cmds) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Copy ADB Commands")
                    }
                }
            }
        }
    }

    // Searchable App Picker (with "This App" pinned first!)
    if (showAppPicker) {
        val filtered = remember(installedApps, appFilterQuery, ownPackage) {
            val q = appFilterQuery.trim().lowercase()
            installedApps
                .filter { it.packageName != ownPackage }
                .filter {
                    q.isEmpty() ||
                        it.label.lowercase().contains(q) ||
                        it.packageName.lowercase().contains(q)
                }
        }
        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            title = { Text("Select Target App") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = appFilterQuery,
                        onValueChange = { appFilterQuery = it },
                        placeholder = { Text("Filter by name or package…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                    ) {
                        item(key = "self_app") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        targetPackage = ownPackage
                                        targetLabel = "This App (Crash Timeline Full)"
                                        lastCommandResult = null
                                        showAppPicker = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            ) {
                                Text(
                                    text = "This App (default — full lab)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = StatusGrantedGreen,
                                )
                                Text(
                                    text = ownPackage,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider()
                        }
                        items(filtered, key = { it.packageName }) { app ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        targetPackage = app.packageName
                                        targetLabel = app.label
                                        lastCommandResult = null
                                        showAppPicker = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            ) {
                                Text(
                                    text = if (app.isSystemApp) "${app.label} (system)" else app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPicker = false }) { Text("Close") }
            },
        )
    }

    // Safety confirmation dialog
    val confirmTitle = pendingConfirmTitle
    val confirmBody = pendingConfirmBody
    val action = pendingAction
    if (confirmTitle != null && confirmBody != null && action != null) {
        AlertDialog(
            onDismissRequest = {
                pendingConfirmTitle = null
                pendingConfirmBody = null
                pendingAction = null
            },
            title = { Text(confirmTitle) },
            text = { Text(confirmBody) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirmTitle = null
                        pendingConfirmBody = null
                        pendingAction = null
                        action()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Fire")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingConfirmTitle = null
                    pendingConfirmBody = null
                    pendingAction = null
                }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PrivilegedBackendCard(
    executionMode: ExecutionMode,
    onModeChange: (ExecutionMode) -> Unit,
    privStatus: PrivilegedStatus,
    isRunning: Boolean,
    onAuthorizeShizuku: () -> Unit,
    onRecheckRoot: () -> Unit,
    onGrantPerms: () -> Unit,
) {
    val modeReady = when (executionMode) {
        ExecutionMode.SHIZUKU -> privStatus.shizukuReady
        ExecutionMode.ROOT -> privStatus.rootAvailable
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExecutionMode.entries.forEach { mode ->
                    FilterChip(
                        selected = executionMode == mode,
                        onClick = { onModeChange(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (modeReady) R.drawable.ic_check_circle else R.drawable.ic_warning
                    ),
                    contentDescription = null,
                    tint = if (modeReady) StatusGrantedGreen else StatusWarningAmber,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = when (executionMode) {
                        ExecutionMode.SHIZUKU -> when {
                            privStatus.shizukuReady -> "Shizuku connected (UID ${privStatus.shizukuUid ?: "?"})"
                            privStatus.shizukuAvailable && !privStatus.shizukuPermissionGranted -> "Shizuku running — tap Authorize"
                            privStatus.shizukuAvailable -> "Shizuku authorized — binding…"
                            else -> "Shizuku not running — install/start Shizuku or use Root/ADB"
                        }
                        ExecutionMode.ROOT ->
                            if (privStatus.rootAvailable) "Root (su) available" else "Root (su) not detected on this build"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (executionMode == ExecutionMode.SHIZUKU && !privStatus.shizukuReady) {
                    OutlinedButton(
                        onClick = onAuthorizeShizuku,
                        enabled = privStatus.shizukuAvailable,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(if (privStatus.shizukuPermissionGranted) "Bind" else "Authorize")
                    }
                }
                if (executionMode == ExecutionMode.ROOT && !privStatus.rootAvailable) {
                    OutlinedButton(
                        onClick = onRecheckRoot,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Re-check Root")
                    }
                }
                if (modeReady) {
                    OutlinedButton(
                        onClick = onGrantPerms,
                        enabled = !isRunning,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("Grant Crash Perms")
                    }
                }
            }
        }
    }
}

@Preview(name = "Unified Crash Lab (Dark)", showBackground = true, widthDp = 412, heightDp = 780)
@Composable
private fun CrashLabPreview() {
    MyApplicationTheme(darkTheme = true, dynamicColor = false) {
        CrashLabBottomSheet(
            onDismiss = {},
            onCopyText = { _, _ -> },
            nativeLoadedOverride = true,
        )
    }
}
