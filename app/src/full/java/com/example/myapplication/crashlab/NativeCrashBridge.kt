package com.example.myapplication.crashlab

/**
 * JNI bridge to `libcrashlab.so` for triggering authentic native C++ faults
 * and rich debuggerd tombstones.
 */
object NativeCrashBridge {
    val isLoaded: Boolean
    val loadError: String?

    init {
        var loaded = false
        var error: String? = null
        try {
            System.loadLibrary("crashlab")
            loaded = true
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
        }
        isLoaded = loaded
        loadError = error
    }

    external fun nativeNullDeref()
    external fun nativeAbort(message: String)
    external fun nativeStackOverflow()
    external fun nativeIllegalInstruction()
    external fun nativeDivByZero()
    external fun nativeUseAfterFree()
    external fun nativeRaiseSignal(signal: Int)
}
