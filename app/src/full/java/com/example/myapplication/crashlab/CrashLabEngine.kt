package com.example.myapplication.crashlab

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess

enum class CrashLabType(val label: String) {
    JAVA("Java"),
    ANR("ANR"),
    SIGNAL("Signal"),
    NATIVE("Native C++"),
}

enum class JavaCrashPreset(val title: String, val description: String) {
    NULL_POINTER("NullPointerException", "Dereference a null value"),
    ILLEGAL_STATE("IllegalStateException", "Invalid component state"),
    ILLEGAL_ARGUMENT("IllegalArgumentException", "Bad input parameter"),
    INDEX_OUT_OF_BOUNDS("IndexOutOfBoundsException", "Read past list end"),
    ARITHMETIC("ArithmeticException", "Integer divide by zero"),
    STACK_OVERFLOW("StackOverflowError", "Unbounded Kotlin recursion"),
    OUT_OF_MEMORY("OutOfMemoryError", "Allocate byte arrays until OOM"),
    CUSTOM_RUNTIME("RuntimeException", "Throws with your custom message"),
}

enum class AnrPreset(val title: String, val description: String) {
    MAIN_THREAD_SLEEP("Main Thread Sleep (10s)", "Blocks UI thread; tap screen to trigger REASON_ANR"),
    DEADLOCK("Two-Thread Deadlock", "Main and worker threads lock in opposite order"),
}

enum class PosixSignalPreset(
    val signalNumber: Int,
    val signalName: String,
    val description: String,
    val usuallyFatal: Boolean = true,
) {
    SIGABRT(6, "SIGABRT", "Abort signal — generates tombstone"),
    SIGSEGV(11, "SIGSEGV", "Segmentation fault — generates tombstone"),
    SIGBUS(7, "SIGBUS", "Bus error — generates tombstone"),
    SIGFPE(8, "SIGFPE", "Arithmetic / floating-point fault"),
    SIGILL(4, "SIGILL", "Illegal instruction — generates tombstone"),
    SIGTRAP(5, "SIGTRAP", "Trace / breakpoint trap"),
    SIGKILL(9, "SIGKILL", "Immediate kill (REASON_SIGNALED status 9, no tombstone)"),
    SIGTERM(15, "SIGTERM", "Termination request"),
    SIGQUIT(3, "SIGQUIT", "Dumps thread traces without crashing (usually non-fatal)", usuallyFatal = false),
}

enum class NativeFaultPreset(val title: String, val description: String, val signalHint: String) {
    NULL_DEREF("Null Pointer Dereference", "Writes *nullptr = 42 in C++ (real SEGV_MAPERR)", "SIGSEGV"),
    ABORT_MSG("Native abort() + Message", "Sets android_set_abort_message() then calls abort()", "SIGABRT"),
    STACK_OVERFLOW("Native Stack Overflow", "Unbounded C++ recursion with 4KB frames", "SIGSEGV"),
    ILLEGAL_INSTRUCTION("Illegal Instruction / Trap", "Executes ud2 (x86_64) or udf #0 (ARM64)", "SIGILL / SIGTRAP"),
    DIV_BY_ZERO("Native Divide by Zero", "Volatile integer division by zero / raise(SIGFPE)", "SIGFPE"),
    USE_AFTER_FREE("Heap Use-After-Free", "Frees 64-byte buffer then writes to it", "Scudo / HWASan"),
    RAISE_SELECTED_SIGNAL("raise(selected signal)", "Raises the selected POSIX signal from C++", "Custom"),
}

object CrashLabEngine {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun triggerJavaCrash(
        preset: JavaCrashPreset,
        onBackgroundThread: Boolean,
        customMessage: String,
    ) {
        val message = customMessage.trim().ifEmpty { "Crash Lab test: ${preset.title}" }
        val action: () -> Unit = {
            when (preset) {
                JavaCrashPreset.NULL_POINTER -> {
                    val value: String? = null
                    @Suppress("ALWAYS_NULL")
                    value!!.length
                }
                JavaCrashPreset.ILLEGAL_STATE -> throw IllegalStateException(message)
                JavaCrashPreset.ILLEGAL_ARGUMENT -> throw IllegalArgumentException(message)
                JavaCrashPreset.INDEX_OUT_OF_BOUNDS -> {
                    val empty = listOf("only-one")
                    empty[5]
                }
                JavaCrashPreset.ARITHMETIC -> {
                    val zero = listOf(0).first()
                    val result = 42 / zero
                    throw ArithmeticException("Result: $result")
                }
                JavaCrashPreset.STACK_OVERFLOW -> recurseForever(0)
                JavaCrashPreset.OUT_OF_MEMORY -> {
                    val chunks = mutableListOf<ByteArray>()
                    while (true) {
                        chunks.add(ByteArray(16 * 1024 * 1024))
                    }
                }
                JavaCrashPreset.CUSTOM_RUNTIME -> throw RuntimeException(message)
            }
        }

        if (onBackgroundThread) {
            Thread(action, "CrashLab-Worker").start()
        } else {
            mainHandler.post(action)
        }
    }

    private fun recurseForever(depth: Int): Int {
        val padding = depth + 1
        return recurseForever(padding) + 1
    }

    fun triggerAnr(context: Context, preset: AnrPreset) {
        Toast.makeText(
            context.applicationContext,
            "UI thread blocking now — tap the screen a few times to trigger ANR",
            Toast.LENGTH_LONG,
        ).show()

        when (preset) {
            AnrPreset.MAIN_THREAD_SLEEP -> {
                mainHandler.postDelayed({
                    Thread.sleep(10_000L)
                }, 150L)
            }
            AnrPreset.DEADLOCK -> {
                val lockA = Any()
                val lockB = Any()
                val ready = CountDownLatch(1)
                Thread({
                    synchronized(lockB) {
                        ready.countDown()
                        Thread.sleep(100L)
                        synchronized(lockA) {
                            // Never reached — deadlocked with main thread
                        }
                    }
                }, "CrashLab-DeadlockWorker").start()

                mainHandler.postDelayed({
                    ready.await()
                    synchronized(lockA) {
                        synchronized(lockB) {
                            // Never reached — deadlocked with worker thread
                        }
                    }
                }, 150L)
            }
        }
    }

    fun sendPosixSignal(signal: PosixSignalPreset) {
        mainHandler.postDelayed({
            Process.sendSignal(Process.myPid(), signal.signalNumber)
        }, 120L)
    }

    fun triggerNativeFault(
        preset: NativeFaultPreset,
        selectedSignal: PosixSignalPreset,
        customMessage: String,
    ) {
        if (!NativeCrashBridge.isLoaded) {
            throw IllegalStateException("libcrashlab.so is not loaded: ${NativeCrashBridge.loadError}")
        }
        val abortMsg = customMessage.trim().ifEmpty { "Crash Lab deliberate native abort()" }
        mainHandler.postDelayed({
            when (preset) {
                NativeFaultPreset.NULL_DEREF -> NativeCrashBridge.nativeNullDeref()
                NativeFaultPreset.ABORT_MSG -> NativeCrashBridge.nativeAbort(abortMsg)
                NativeFaultPreset.STACK_OVERFLOW -> NativeCrashBridge.nativeStackOverflow()
                NativeFaultPreset.ILLEGAL_INSTRUCTION -> NativeCrashBridge.nativeIllegalInstruction()
                NativeFaultPreset.DIV_BY_ZERO -> NativeCrashBridge.nativeDivByZero()
                NativeFaultPreset.USE_AFTER_FREE -> NativeCrashBridge.nativeUseAfterFree()
                NativeFaultPreset.RAISE_SELECTED_SIGNAL -> NativeCrashBridge.nativeRaiseSignal(selectedSignal.signalNumber)
            }
        }, 120L)
    }

    fun triggerProcessExit(exitCode: Int) {
        mainHandler.postDelayed({
            exitProcess(exitCode)
        }, 120L)
    }

    fun buildAdbCommandsForPackage(packageName: String, signal: PosixSignalPreset): String {
        val pkg = packageName.trim().ifEmpty { "com.example.targetapp" }
        return buildString {
            appendLine("# Crash target app (emulator / userdebug builds):")
            appendLine("adb shell am crash $pkg")
            appendLine()
            appendLine("# Send ${signal.signalName} (${signal.signalNumber}) by PID (root / userdebug):")
            appendLine("adb shell kill -${signal.signalNumber} \$(adb shell pidof $pkg)")
            appendLine()
            appendLine("# Force-stop target app (works on any device):")
            append("adb shell am force-stop $pkg")
        }
    }
}
