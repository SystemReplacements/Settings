package org.sysreplace.shizuku

import android.content.Context
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Runs in the process Shizuku starts (uid shell, or root), so its commands have shell rights. */
class ShellService() : IShell.Stub() {

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun run(command: String): String {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        // Nothing is typed into a command: closing its input stops one that waits for input from hanging forever.
        runCatching { p.outputStream.close() }
        // A command that never ends is stopped, so it can't tie up the service for good (the longest ones the
        // apps run limit themselves to 5 minutes).
        val killer = Thread { runCatching { if (!p.waitFor(6, TimeUnit.MINUTES)) p.destroyForcibly() } }.apply { isDaemon = true; start() }
        // Only the start of a huge output is kept: an answer over ~1 MB can't cross back to the app.
        val out = StringBuilder()
        val buf = CharArray(8192)
        p.inputStream.bufferedReader().use { r ->
            while (true) {
                val n = r.read(buf); if (n < 0) break
                if (out.length < MAX_OUT) out.append(buf, 0, minOf(n, MAX_OUT - out.length))
            }
        }
        val code = p.waitFor()
        killer.interrupt()
        return "$code\n$out"
    }

    private companion object { const val MAX_OUT = 400_000 }

    override fun destroy() {
        exitProcess(0)
    }
}
