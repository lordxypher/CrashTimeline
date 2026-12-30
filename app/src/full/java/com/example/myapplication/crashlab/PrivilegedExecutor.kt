package com.example.myapplication.crashlab

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.example.myapplication.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

enum class ExecutionMode(val label: String) {
    SHIZUKU("Shizuku"),
    ROOT("Root (su)"),
}

data class ShellCommandResult(
    val exitCode: Int,
    val output: String,
    val mode: ExecutionMode,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
)

data class PrivilegedStatus(
    val shizukuAvailable: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val shizukuServiceBound: Boolean = false,
    val shizukuUid: Int? = null,
    val rootAvailable: Boolean = false,
) {
    val shizukuReady: Boolean
        get() = shizukuAvailable && shizukuPermissionGranted && shizukuServiceBound
}

object PrivilegedExecutor {
    private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1042
    private val PACKAGE_NAME_REGEX = Regex("""^[a-zA-Z0-9._:]+$""")

    private var shizukuService: IShellExecutor? = null
    private var serviceArgs: Shizuku.UserServiceArgs? = null
    private var listenersRegistered = false

    private val _status = MutableStateFlow(PrivilegedStatus())
    val status: StateFlow<PrivilegedStatus> = _status.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shizukuService = null
        refreshStatus()
    }
    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            refreshStatus()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                val svc = IShellExecutor.Stub.asInterface(binder)
                shizukuService = svc
                val uid = try {
                    svc.uid
                } catch (_: Exception) {
                    null
                }
                _status.value = _status.value.copy(
                    shizukuServiceBound = true,
                    shizukuUid = uid,
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shizukuService = null
            _status.value = _status.value.copy(
                shizukuServiceBound = false,
                shizukuUid = null,
            )
        }
    }

    fun initialize(context: Context) {
        if (!listenersRegistered) {
            listenersRegistered = true
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
            } catch (_: Throwable) {
                // Shizuku manager absent or IPC unavailable
            }
        }
        refreshStatus()
        if (_status.value.shizukuAvailable && _status.value.shizukuPermissionGranted && !_status.value.shizukuServiceBound) {
            bindShizukuService(context.applicationContext)
        }
    }

    fun refreshStatus() {
        val available = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        val granted = if (available) {
            try {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val bound = available && granted && (shizukuService?.asBinder()?.pingBinder() == true)
        _status.value = _status.value.copy(
            shizukuAvailable = available,
            shizukuPermissionGranted = granted,
            shizukuServiceBound = bound,
            shizukuUid = if (bound) _status.value.shizukuUid else null,
        )
    }

    suspend fun probeRoot(): Boolean = withContext(Dispatchers.IO) {
        val found = try {
            val res = execRootInternal(arrayOf("id"))
            res.exitCode == 0 && res.output.contains("uid=0")
        } catch (_: Throwable) {
            false
        }
        _status.value = _status.value.copy(rootAvailable = found)
        found
    }

    fun requestShizukuPermissionAndBind(context: Context) {
        refreshStatus()
        if (!_status.value.shizukuAvailable) return
        if (!_status.value.shizukuPermissionGranted) {
            try {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            } catch (_: Throwable) {
                // ignore
            }
        } else {
            bindShizukuService(context.applicationContext)
        }
    }

    fun bindShizukuService(context: Context) {
        if (!_status.value.shizukuAvailable || !_status.value.shizukuPermissionGranted) return
        try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, ShizukuShellService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_exec")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
            serviceArgs = args
            Shizuku.bindUserService(args, serviceConnection)
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun listInstalledApps(context: Context): List<InstalledAppEntry> {
        val pm = context.packageManager
        return try {
            val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
            packages
                .mapNotNull { info ->
                    val appInfo = info.applicationInfo ?: return@mapNotNull null
                    val label = try {
                        pm.getApplicationLabel(appInfo).toString()
                    } catch (_: Exception) {
                        info.packageName
                    }
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    InstalledAppEntry(
                        packageName = info.packageName,
                        label = label,
                        isSystemApp = isSystem,
                    )
                }
                .sortedWith(compareBy<InstalledAppEntry> { it.isSystemApp }.thenBy { it.label.lowercase() })
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isValidPackageName(packageName: String): Boolean =
        packageName.isNotBlank() && PACKAGE_NAME_REGEX.matches(packageName)

    suspend fun grantOwnCrashPermissions(
        context: Context,
        mode: ExecutionMode,
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val commands = listOf(
            arrayOf("pm", "grant", pkg, "android.permission.READ_LOGS"),
            arrayOf("pm", "grant", pkg, "android.permission.DUMP"),
            arrayOf("pm", "grant", pkg, "android.permission.READ_DROPBOX_DATA"),
            arrayOf("appops", "set", pkg, "GET_USAGE_STATS", "allow"),
        )
        val combinedOutput = StringBuilder()
        var lastCode = 0
        for (argv in commands) {
            val res = execArgv(argv, mode)
            combinedOutput.appendLine("$ ${argv.joinToString(" ")}")
            if (res.output.isNotBlank()) combinedOutput.appendLine(res.output)
            if (!res.isSuccess) lastCode = res.exitCode
        }
        ShellCommandResult(
            exitCode = lastCode,
            output = combinedOutput.toString().trim().ifEmpty { "All permissions granted." },
            mode = mode,
        )
    }

    suspend fun crashPackage(packageName: String, mode: ExecutionMode): ShellCommandResult =
        withContext(Dispatchers.IO) {
            val pkg = packageName.trim()
            if (!isValidPackageName(pkg)) {
                return@withContext ShellCommandResult(-1, "Invalid package name: $pkg", mode)
            }
            execArgv(arrayOf("am", "crash", pkg), mode)
        }

    suspend fun forceStopPackage(packageName: String, mode: ExecutionMode): ShellCommandResult =
        withContext(Dispatchers.IO) {
            val pkg = packageName.trim()
            if (!isValidPackageName(pkg)) {
                return@withContext ShellCommandResult(-1, "Invalid package name: $pkg", mode)
            }
            execArgv(arrayOf("am", "force-stop", pkg), mode)
        }

    suspend fun sendSignalToPackage(
        packageName: String,
        signal: PosixSignalPreset,
        mode: ExecutionMode,
    ): ShellCommandResult = withContext(Dispatchers.IO) {
        val pkg = packageName.trim()
        if (!isValidPackageName(pkg)) {
            return@withContext ShellCommandResult(-1, "Invalid package name: $pkg", mode)
        }
        val pidRes = execArgv(arrayOf("pidof", pkg), mode)
        val pids = pidRes.output
            .split(Regex("\\s+"))
            .mapNotNull { it.toIntOrNull() }
            .filter { it > 0 }
        if (pids.isEmpty()) {
            return@withContext ShellCommandResult(
                exitCode = 1,
                output = "No running PID found for $pkg.\n${pidRes.output}".trim(),
                mode = mode,
            )
        }
        val results = pids.map { pid ->
            val res = execArgv(arrayOf("kill", "-${signal.signalNumber}", pid.toString()), mode)
            "PID $pid (exit ${res.exitCode}): ${res.output.ifBlank { "sent ${signal.signalName}" }}"
        }
        val anyError = pids.isEmpty() || results.any { !it.contains("(exit 0)") }
        ShellCommandResult(
            exitCode = if (anyError) 1 else 0,
            output = results.joinToString("\n"),
            mode = mode,
        )
    }

    private fun execArgv(argv: Array<String>, mode: ExecutionMode): ShellCommandResult {
        return when (mode) {
            ExecutionMode.SHIZUKU -> {
                val svc = shizukuService
                    ?: return ShellCommandResult(
                        exitCode = -1,
                        output = "Shizuku service is not bound. Start Shizuku and tap Connect.",
                        mode = mode,
                    )
                try {
                    val raw = svc.execArgv(argv)
                    parseServiceResult(raw, mode)
                } catch (t: Throwable) {
                    ShellCommandResult(-1, t.message ?: t.javaClass.simpleName, mode)
                }
            }
            ExecutionMode.ROOT -> execRootInternal(argv)
        }
    }

    private fun execRootInternal(argv: Array<String>): ShellCommandResult {
        return try {
            // Every argument is validated against strict regex / constants before calling su -c.
            val escaped = argv.joinToString(" ") { arg ->
                "'" + arg.replace("'", "'\\''") + "'"
            }
            val process = ProcessBuilder("su", "-c", escaped)
                .redirectErrorStream(true)
                .start()

            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                val buffer = CharArray(2048)
                while (output.length < 16_384) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, 16_384 - output.length))
                    if (read <= 0) break
                    output.append(buffer, 0, read)
                }
            }
            val finished = process.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellCommandResult(-2, "Root command timed out.", ExecutionMode.ROOT)
            }
            ShellCommandResult(process.exitValue(), output.toString().trim(), ExecutionMode.ROOT)
        } catch (t: Throwable) {
            ShellCommandResult(-1, t.message ?: "su not available", ExecutionMode.ROOT)
        }
    }

    private fun parseServiceResult(raw: String, mode: ExecutionMode): ShellCommandResult {
        val firstLine = raw.lineSequence().firstOrNull().orEmpty()
        if (firstLine.startsWith("EXIT=")) {
            val code = firstLine.removePrefix("EXIT=").toIntOrNull() ?: -1
            val body = raw.substringAfter('\n', missingDelimiterValue = "").trim()
            return ShellCommandResult(code, body, mode)
        }
        return ShellCommandResult(-1, raw.trim(), mode)
    }
}
