#include <jni.h>
#include <android/log.h>
#include <android/set_abort_message.h>
#include <csignal>
#include <cstdlib>
#include <cstring>

#define LOG_TAG "CrashLabNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

__attribute__((noinline)) void triggerNullDerefInternal() {
    LOGE("Triggering authentic SIGSEGV via null pointer dereference");
    volatile int* ptr = nullptr;
    *ptr = 42;
}

__attribute__((noinline)) void triggerAbortInternal(const char* message) {
    LOGE("Triggering SIGABRT with abort message: %s", message);
    android_set_abort_message(message);
    std::abort();
}

__attribute__((noinline)) int triggerStackOverflowInternal(int depth) {
    volatile char padding[4096];
    padding[0] = static_cast<char>(depth & 0x7F);
    padding[4095] = static_cast<char>((depth + 1) & 0x7F);
    return triggerStackOverflowInternal(depth + 1) + padding[0] + padding[4095];
}

__attribute__((noinline)) void triggerTrapInternal() {
    LOGE("Triggering native trap / illegal instruction");
#if defined(__x86_64__) || defined(__i386__)
    __asm__ volatile("ud2");
#elif defined(__aarch64__)
    __asm__ volatile("udf #0");
#elif defined(__arm__)
    __asm__ volatile("bkpt #0");
#else
    __builtin_trap();
#endif
}

__attribute__((noinline)) int triggerDivByZeroInternal() {
    LOGE("Triggering SIGFPE / native divide-by-zero");
    volatile int numerator = 100;
    volatile int denominator = 0;
#if defined(__x86_64__) || defined(__i386__)
    return numerator / denominator;
#else
    // ARM hardware ignores integer divide-by-zero instead of raising SIGFPE.
    std::raise(SIGFPE);
    return numerator;
#endif
}

__attribute__((noinline)) void triggerUseAfterFreeInternal() {
    LOGE("Triggering native heap use-after-free");
    volatile char* buf = static_cast<volatile char*>(std::malloc(64));
    if (buf != nullptr) {
        buf[0] = 'A';
        std::free(const_cast<char*>(buf));
        // Deliberate UAF write (with HWASan/GWP-ASan/Scudo this raises a native fault).
        for (int i = 0; i < 64; ++i) {
            buf[i] = static_cast<char>('Z');
        }
    }
}

__attribute__((noinline)) void triggerSignalInternal(int sig) {
    LOGE("Raising POSIX signal %d from native C++", sig);
    std::raise(sig);
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeNullDeref(
    JNIEnv*, jobject
) {
    triggerNullDerefInternal();
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeAbort(
    JNIEnv* env, jobject, jstring message
) {
    const char* raw = message != nullptr ? env->GetStringUTFChars(message, nullptr) : nullptr;
    const char* effective = (raw != nullptr && std::strlen(raw) > 0)
        ? raw
        : "Crash Lab deliberate native abort()";
    // Copy onto stack before ReleaseStringUTFChars (abort never returns, but safe hygiene).
    char copy[256];
    std::strncpy(copy, effective, sizeof(copy) - 1);
    copy[sizeof(copy) - 1] = '\0';
    if (raw != nullptr) {
        env->ReleaseStringUTFChars(message, raw);
    }
    triggerAbortInternal(copy);
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeStackOverflow(
    JNIEnv*, jobject
) {
    LOGE("Triggering native stack overflow");
    volatile int result = triggerStackOverflowInternal(0);
    (void) result;
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeIllegalInstruction(
    JNIEnv*, jobject
) {
    triggerTrapInternal();
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeDivByZero(
    JNIEnv*, jobject
) {
    volatile int result = triggerDivByZeroInternal();
    (void) result;
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeUseAfterFree(
    JNIEnv*, jobject
) {
    triggerUseAfterFreeInternal();
}

JNIEXPORT void JNICALL
Java_com_example_myapplication_crashlab_NativeCrashBridge_nativeRaiseSignal(
    JNIEnv*, jobject, jint signal
) {
    triggerSignalInternal(static_cast<int>(signal));
}

} // extern "C"
