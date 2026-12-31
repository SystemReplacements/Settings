package org.sysreplace.shizuku

import android.content.Context
import androidx.annotation.Keep
import kotlin.system.exitProcess

/** Runs in the process Shizuku starts (uid shell, or root), so its commands have shell rights. */
class ShellService() : IShell.Stub() {

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun run(command: String): String {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return "${p.waitFor()}\n$out"
    }

    override fun destroy() {
        exitProcess(0)
    }
}
