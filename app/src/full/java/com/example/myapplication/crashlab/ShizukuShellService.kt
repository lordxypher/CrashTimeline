package com.example.myapplication.crashlab

import android.os.Process
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Lightweight Shizuku UserService running with shell (UID 2000) or root (UID 0) privileges.
 * Executes validated argv arrays via ProcessBuilder to avoid shell concatenation/injection.
 */
class ShizukuShellService : IShellExecutor.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun execArgv(argv: Array<String>?): String {
        if (argv.isNullOrEmpty()) {
            return "EXIT=-1\nEmpty command"
        }
        return try {
            val process = ProcessBuilder(*argv)
                .redirectErrorStream(true)
                .start()

            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                val buffer = CharArray(2048)
                while (output.length < MAX_OUTPUT_CHARS) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, MAX_OUTPUT_CHARS - output.length))
                    if (read <= 0) break
                    output.append(buffer, 0, read)
                }
            }

            val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return "EXIT=-2\nCommand timed out after ${TIMEOUT_SECONDS}s\n$output".trimEnd()
            }
            val exitCode = process.exitValue()
            "EXIT=$exitCode\n$output".trimEnd()
        } catch (t: Throwable) {
            "EXIT=-1\n${t.message ?: t.javaClass.simpleName}"
        }
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 16_384
        private const val TIMEOUT_SECONDS = 10L
    }
}
