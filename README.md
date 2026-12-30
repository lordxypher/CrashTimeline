# Crash Timeline

An Android developer tool built with **Jetpack Compose + Material 3** that brings all Android crashes into a single, clean, chronological timeline — complete with timestamps, short monospace snippets, cross-source deduplication, full trace inspection, `bugreport.zip` import, and a built-in **Crash Lab** (Kotlin + native C++ NDK + Shizuku / Root).

---

## Key Features

### Unified Crash Timeline
- **Day-grouped vertical timeline** (`Today`, `Yesterday`, formatted dates) with `HH:mm:ss` + relative timestamps, connecting rail, and color-coded severity nodes.
- **Covers every major crash type**:
  - `Java Crash` (`FATAL EXCEPTION`, DropBox `*_crash`, `REASON_CRASH`)
  - `ANR` (DropBox `*_anr`, `REASON_ANR`, `FS/data/anr/*` traces)
  - `Native Crash` & `Tombstone` (`SIGABRT`, `SIGSEGV`, `FORTIFY`, `SYSTEM_TOMBSTONE`, `FS/data/tombstones/*`)
  - `Watchdog` (`system_server_watchdog`)
  - `Low Memory (LMK)` (`REASON_LOW_MEMORY`, `system_server_lowmem`)
  - `WTF` & abnormal system exits (`REASON_EXCESSIVE_RESOURCE_USAGE`, `REASON_SIGNALED`)
- **Fast scanning & filtering**: clickable KPI summary strip, type filter chips, time-range cycling (`All time`, `24h`, `7d`, `30d`), live full-text search across process/package/exception/trace, pull-to-refresh, and plain-text timeline export.
- **Full trace bottom sheet**: metadata grid (process, package, PID, error/signal, merged sources, tags), **Copy Snippet**, **Copy Log**, **Share**, and a horizontally + vertically scrollable monospace log viewer.

### Multi-Source Aggregation & Deduplication
Combines and merges duplicate events within a 5-second window across:
1. **`DropBoxManager`** (system crashes, ANRs, native crashes, tombstones, watchdogs, lowmem, WTF)
2. **`ApplicationExitInfo`** (per-package cross-app history with `DUMP`, plus own-app history with no special permissions)
3. **`logcat -b crash -d -v epoch`** (stream-drained safely before `waitFor`)
4. **Streaming `bugreport*.zip` / `.txt` / `.log` import** (memory-safe line-by-line parsing of `DROPBOX`, `ACTIVITY MANAGER EXIT INFO`, `CRASH LOG`, `FS/data/tombstones/tombstone_*`, and `FS/data/anr/*` — also handles `ACTION_SEND` / `ACTION_VIEW` Share-to-App intents)

### Unified Crash Lab (`full` flavor)
Accessible from the flask icon in the top bar. Single 3-step flow: **Target App → Crash Type → Trigger**.

- **Target `This App` (default — no elevated privileges required)**:
  - **Java / Kotlin Exceptions** (Main or Background thread + optional custom message): `NullPointerException`, `IllegalStateException`, `IllegalArgumentException`, `IndexOutOfBoundsException`, `ArithmeticException`, `StackOverflowError`, `OutOfMemoryError`, custom `RuntimeException`
  - **ANR**: Main-thread sleep (`10s`) or authentic 2-thread deadlock
  - **POSIX Signals** (`Process.sendSignal`): `SIGABRT` (6), `SIGSEGV` (11), `SIGBUS` (7), `SIGFPE` (8), `SIGILL` (4), `SIGTRAP` (5), `SIGKILL` (9), `SIGTERM` (15), `SIGQUIT` (3, trace dump), plus custom `exitProcess(code)`
  - **Authentic Native C++ Faults (`libcrashlab.so`)**: Null pointer dereference (`SEGV_MAPERR`), `abort()` with `android_set_abort_message()`, native stack overflow (4 KB frames), illegal instruction / trap (`ud2` / `udf #0` / `bkpt #0`), divide-by-zero (`SIGFPE`), heap use-after-free, and native `raise(signal)`
- **Target another app** *(via **Shizuku** or optional **Root `su`** + searchable installed-app picker)*:
  - One-tap **`Grant Crash Perms`** (`READ_LOGS`, `DUMP`, `READ_DROPBOX_DATA`, `GET_USAGE_STATS`) without needing a PC
  - **`am crash <pkg>`**, **`kill -<sig> <pid>`**, **`SIGQUIT` trace dump**, **`Force Stop`**, live exit-code + stdout/stderr output card, plus collapsible copyable **ADB** / **`monkey`** fallback commands

> **Android Security Note:** On non-rooted **`user`** (Google Play) builds, `shell`/Shizuku (UID `2000`) can run `am force-stop` and grant permissions, while sending POSIX signals (`kill`) to another non-debuggable app's UID fails with `Operation not permitted` unless you use a rooted device or a **`google_apis` (`userdebug`)** emulator image with **`Root (su)`**.

---

## Product Flavors

| Flavor | Application ID | Permissions & Scope |
| --- | --- | --- |
| **`full`** *(GitHub / F-Droid)* | `com.example.myapplication.full` | Live `DropBoxManager`, cross-app `ExitInfo`, `logcat -b crash`, `bugreport.zip` import, **Crash Lab** (Kotlin + C++ NDK), and **Shizuku** (`13.1.5`) + Root `su` integration |
| **`play`** *(reference)* | `com.example.myapplication` | Zero restricted permissions, no Crash Lab, no `libcrashlab.so`, no Shizuku; `bugreport.zip`/log import + own-app `ExitInfo` |

Both flavors can be installed side-by-side on the same device.

---

## Getting Started

### Requirements
- Android Studio (AGP `9.5+`, Kotlin `2.2+`, `compileSdk 37`, `minSdk 31`)
- For the **`full`** flavor: Android **NDK** (`28.2+`) and **CMake** (`3.22.1+`) to build `libcrashlab.so`

### Build & Test

```powershell
# Full Edition (GitHub build: live sources + native C++ Crash Lab + Shizuku)
./gradlew :app:assembleFullDebug :app:testFullDebugUnitTest

# Play Edition (zero restricted permissions, no NDK code packaged)
./gradlew :app:assemblePlayDebug :app:testPlayDebugUnitTest
```

### Install & Grant Live Permissions (`full` flavor)

Replace `adb` with your SDK path (e.g., `D:\AndSDK\platform-tools\adb.exe`) if `adb` is not on your `PATH`:

```powershell
adb install -r app\build\outputs\apk\full\debug\app-full-debug.apk
adb shell pm grant com.example.myapplication.full android.permission.READ_LOGS
adb shell pm grant com.example.myapplication.full android.permission.DUMP
adb shell pm grant com.example.myapplication.full android.permission.READ_DROPBOX_DATA
adb shell appops set com.example.myapplication.full GET_USAGE_STATS allow
adb shell am start -n com.example.myapplication.full/com.example.myapplication.MainActivity
```

> **Android 13–17 note:** On first launch after granting `READ_LOGS`, Android displays a one-time confirmation dialog (*"Allow Crash Timeline Full to access all device logs?"*). Tap **Allow one-time access**; the app refreshes automatically on resume. If live `DropBoxManager` is denied on a device build without `READ_DROPBOX_DATA`, import a `bugreport.zip` to view DropBox entries, ANR traces, and tombstones.

### Optional: Shizuku Setup (No-PC Permission Grant & External Target Controls)
1. Install [Shizuku](https://github.com/RikkaApps/Shizuku/releases) on your device or emulator.
2. Start Shizuku via Wireless Debugging (on-device) or via ADB.
3. Open **Crash Timeline Full → Crash Lab → Change target app → Authorize**.

---

## Project Structure

```text
app/src/
├── main/
│   ├── AndroidManifest.xml                  # Clean manifest + bugreport/log SEND/VIEW intents
│   ├── java/com/example/myapplication/
│   │   ├── MainActivity.kt                  # Edge-to-edge host + incoming share/view intent handler
│   │   ├── data/
│   │   │   ├── CrashEvent.kt                # CrashType, CrashSource, CrashEvent, CrashLoadResult
│   │   │   ├── CrashParsers.kt              # DropBox, tombstone, epoch logcat parser & dedup
│   │   │   ├── BugreportParser.kt           # Streaming bugreport.zip / ANR / tombstone / log parser
│   │   │   ├── CrashRepository.kt           # Aggregates flavor sources, own ExitInfo & imports
│   │   │   └── PermissionStatus.kt          # Live permission state & ADB grant commands
│   │   └── ui/
│   │       ├── CrashTimelineScreen.kt       # Main screen, top bar w/ overflow menu, previews
│   │       ├── CrashTimelineComponents.kt   # Timeline items, KPI strip, filters, detail/setup sheets
│   │       ├── CrashTimelineViewModel.kt    # StateFlow filtering, day grouping, import & export
│   │       ├── SampleCrashData.kt           # Preview sample data
│   │       └── theme/                       # Material 3 theme + LocalIsDarkTheme crash colors
│   └── res/drawable/                        # Vector icons
├── full/
│   ├── AndroidManifest.xml                  # Privileged crash permissions + ShizukuProvider
│   ├── aidl/.../crashlab/IShellExecutor.aidl
│   ├── cpp/
│   │   ├── CMakeLists.txt
│   │   └── crash_lab_native.cpp             # libcrashlab.so (authentic C++ native faults)
│   └── java/com/example/myapplication/
│       ├── data/FlavorCrashConfig.kt        # Live DropBox, cross-app ExitInfo, logcat reader
│       ├── ui/CrashLabEntry.kt              # Wires Crash Lab button + bottom sheet
│       └── crashlab/
│           ├── NativeCrashBridge.kt         # JNI bridge
│           ├── CrashLabEngine.kt            # Java, ANR, deadlock, POSIX signal, native & ADB helpers
│           ├── ShizukuShellService.kt       # Shizuku UserService (ProcessBuilder argv exec)
│           ├── PrivilegedExecutor.kt        # Shizuku + Root (su) executor & app picker loader
│           └── CrashLabSheet.kt             # Unified Target -> Type -> Trigger Compose UI
├── play/
│   └── java/com/example/myapplication/
│       ├── data/FlavorCrashConfig.kt        # No-op stub (no DropBox/logcat/privileged calls)
│       └── ui/CrashLabEntry.kt              # No-op stub (no Crash Lab UI)
└── test/java/com/example/myapplication/
    ├── CrashParsersTest.kt                  # DropBox, ANR, logcat & dedup unit tests
    └── BugreportParserTest.kt               # Zipped bugreport & standalone tombstone tests
```

---

## Disclaimer

**Crash Lab** is intended strictly for **testing, QA, and debugging your own apps and test devices/emulators**. Do not ship intentional-crash triggers to public app stores.
