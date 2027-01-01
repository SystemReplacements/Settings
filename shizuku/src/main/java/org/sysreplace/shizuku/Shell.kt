package org.sysreplace.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

enum class ShellState(val title: String, val hint: String, val action: String?) {
    NotInstalled("Shizuku not installed", "Install Shizuku to unlock the extra features.", "Get"),
    NotRunning("Shizuku not running", "Open Shizuku and start it (Wireless debugging).", "Open"),
    NoPermission("Shizuku permission needed", "Allow this app to use Shizuku.", "Allow"),
    Ready("Shizuku connected", "All features are available.", null),
}

data class ShellResult(val code: Int, val output: String) {
    val ok get() = code == 0 && !output.contains("Exception", ignoreCase = false) && !output.startsWith("Failure")
}

/** Shell access through Shizuku. Call [init] once (from Application or the first Activity). */
object Shell {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private lateinit var app: Context
    private val _state = MutableStateFlow(ShellState.NotRunning)
    val state: StateFlow<ShellState> = _state
    val ready get() = _state.value == ShellState.Ready
    private var service: IShell? = null
    private val lock = Mutex()
    private var started = false

    /** Android user id of this app (0 for the main user). */
    val userId: Int get() = android.os.Process.myUid() / 100000

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { service = null; refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    fun refresh() {
        _state.value = when {
            !Shizuku.pingBinder() -> if (installed()) ShellState.NotRunning else ShellState.NotInstalled
            Shizuku.isPreV11() -> ShellState.NotRunning
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShellState.Ready
            else -> ShellState.NoPermission
        }
    }

    /** What the banner's button does for the current state. */
    fun act(context: Context) {
        when (_state.value) {
            ShellState.NotInstalled -> open(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases")))
            ShellState.NotRunning -> context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.let { open(context, it) }
            ShellState.NoPermission -> if (Shizuku.pingBinder()) Shizuku.requestPermission(7)
            ShellState.Ready -> Unit
        }
    }

    private fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun installed() = runCatching { app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true }.getOrDefault(false)

    private val args by lazy {
        @Suppress("DEPRECATION")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
        Shizuku.UserServiceArgs(ComponentName(app.packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            .version(version)
    }

    private suspend fun bind(): IShell = lock.withLock {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        check(ready) { _state.value.hint }
        withTimeout(15_000) {
            suspendCancellableCoroutine { cont ->
                Shizuku.bindUserService(args, object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (binder != null && binder.pingBinder()) {
                            val s = IShell.Stub.asInterface(binder)
                            service = s
                            if (cont.isActive) cont.resume(s)
                        }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) { service = null }
                })
            }
        }
    }

    /** Runs [command] with shell rights. Never throws: failures come back as a non-zero code. */
    suspend fun run(command: String): ShellResult = withContext(Dispatchers.IO) {
        runCatching {
            val raw = bind().run(command)
            val nl = raw.indexOf('\n')
            ShellResult(raw.substring(0, if (nl < 0) raw.length else nl).trim().toIntOrNull() ?: -1,
                if (nl < 0) "" else raw.substring(nl + 1).trim())
        }.getOrElse {
            // A cancelled caller stops here instead of carrying on with a made-up failure.
            if (it is kotlinx.coroutines.CancellationException) throw it
            ShellResult(-1, it.message ?: it.toString())
        }
    }

    /**
     * Uninstalls [pkg] for [userId] through the package installer (not the `pm` command). [system]: a system app,
     * removed for this user only and restorable; [keepData]: its data stays, so a restore brings it back as it was.
     * Code 0 means the installer said it worked; otherwise the output is the installer's reason.
     */
    suspend fun uninstall(pkg: String, userId: Int, system: Boolean, keepData: Boolean): ShellResult = withContext(Dispatchers.IO) {
        runCatching {
            val flags = (if (system) 0x4 else 0) or (if (keepData) 0x1 else 0) // DELETE_SYSTEM_APP, DELETE_KEEP_DATA
            val raw = bind().uninstall(pkg, userId, flags)
            val nl = raw.indexOf('\n')
            ShellResult(raw.substring(0, if (nl < 0) raw.length else nl).trim().toIntOrNull() ?: -1,
                if (nl < 0) "" else raw.substring(nl + 1).trim())
        }.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it
            ShellResult(-1, it.message ?: it.toString())
        }
    }

    /** Output of [command], or null when it failed. */
    suspend fun out(command: String): String? = run(command).takeIf { it.code == 0 }?.output

    /** Single-quotes [s] for sh. */
    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
}

/** A card telling the user what Shizuku state they are in, with one button to fix it. */
@Composable
fun ShizukuBanner(needed: String, modifier: Modifier = Modifier) {
    val state by Shell.state.collectAsState()
    if (state == ShellState.Ready) return
    val ctx = LocalContext.current
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Terminal, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Column(Modifier.weight(1f)) {
                Text(state.title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text(needed, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            state.action?.let { TextButton(onClick = { Shell.act(ctx); Shell.refresh() }) { Text(it) } }
        }
    }
}
