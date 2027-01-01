package org.sysreplace.shizuku

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.annotation.Keep
import java.util.concurrent.CountDownLatch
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

    /**
     * Uninstalls [pkg] for [userId] straight through the system's package installer, the way Canta does, instead of
     * the `pm` command (which some phones, HyperOS among them, refuse or break). This process is started by Shizuku
     * with app_process, where Android doesn't block its internal classes, so plain reflection reaches them:
     * IPackageManager → IPackageInstaller → a PackageInstaller that says it is the shell, then
     * PackageInstaller.uninstall with our own in-process IntentSender to hear the answer.
     */
    override fun uninstall(pkg: String, userId: Int, flags: Int): String = runCatching {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "package") as IBinder
        val ipm = Class.forName("android.content.pm.IPackageManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        val ipi = ipm.javaClass.getMethod("getPackageInstaller").invoke(ipm)!!
        val ipiClass = Class.forName("android.content.pm.IPackageInstaller")
        // Android 12+ added an attribution tag to the constructor.
        val installer = runCatching {
            PackageInstaller::class.java.getConstructor(ipiClass, String::class.java, String::class.java, Int::class.javaPrimitiveType)
                .newInstance(ipi, SHELL, null, userId)
        }.getOrElse {
            PackageInstaller::class.java.getConstructor(ipiClass, String::class.java, Int::class.javaPrimitiveType)
                .newInstance(ipi, SHELL, userId)
        }
        val result = StatusReceiver()
        installer.uninstall(android.content.pm.VersionedPackage(pkg, android.content.pm.PackageManager.VERSION_CODE_HIGHEST), flags, result.sender())
        val i = result.await() ?: return "-2\nNo answer from the system"
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        "$status\n${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}"
    }.getOrElse { e ->
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        "-1\n${cause.javaClass.simpleName}: ${cause.message.orEmpty()}"
    }

    /**
     * Hears the installer's answer without a broadcast (this process can't receive any): a Binder that takes the
     * IIntentSender.send call itself. Its first two fields are the result code and the Intent.
     */
    private class StatusReceiver : Binder() {
        private val done = CountDownLatch(1)
        @Volatile private var intent: Intent? = null

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            runCatching {
                data.enforceInterface("android.content.IIntentSender")
                data.readInt() // result code
                if (data.readInt() != 0) intent = Intent.CREATOR.createFromParcel(data)
            }
            done.countDown()
            return true
        }

        fun sender(): IntentSender {
            val iis = Class.forName("android.content.IIntentSender\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, this)
            return IntentSender::class.java.getConstructor(Class.forName("android.content.IIntentSender")).newInstance(iis)
        }

        fun await(): Intent? = if (done.await(30, TimeUnit.SECONDS)) intent else null
    }

    private companion object {
        const val MAX_OUT = 400_000
        /** Who the installer is told is asking: the shell, which is what Shizuku runs as. */
        const val SHELL = "com.android.shell"
    }

    override fun destroy() {
        exitProcess(0)
    }
}
