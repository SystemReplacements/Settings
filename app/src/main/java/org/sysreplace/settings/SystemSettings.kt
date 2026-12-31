package org.sysreplace.settings

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sysreplace.shizuku.Shell
import org.sysreplace.shizuku.ShellState

/**
 * What changing a setting takes: [None] (the app itself, like volumes), [Write] ("Modify system settings", which
 * the user allows once; Shizuku works too) or [Shell] (Shizuku only, for what Android keeps for itself).
 */
enum class Need { None, Write, Shell }

/** One row. When it can't be changed here, tapping it opens [fallback], Android's own page for it. */
sealed class Setting(val title: String, val desc: String?, val need: Need, val fallback: List<Intent>) {
    class Toggle(title: String, desc: String? = null, need: Need = Need.Shell, fallback: List<Intent> = emptyList(),
                 val read: suspend () -> Boolean?, val write: suspend (Boolean) -> Boolean) : Setting(title, desc, need, fallback)
    class Choice(title: String, desc: String? = null, need: Need = Need.Shell, fallback: List<Intent> = emptyList(),
                 val options: suspend () -> List<Pair<String, String>>, val read: suspend () -> String?,
                 val write: suspend (String) -> Boolean, val format: (String) -> String = { it }) : Setting(title, desc, need, fallback)
    class Level(title: String, desc: String? = null, need: Need = Need.Shell, fallback: List<Intent> = emptyList(), val max: Int,
                val read: suspend () -> Int?, val write: suspend (Int) -> Boolean, val format: (Int) -> String = { "$it" }) : Setting(title, desc, need, fallback)
    class Link(title: String, desc: String? = null, intents: List<Intent>) : Setting(title, desc, Need.None, intents)
    /** Opens one of this app's own pages ([target]: see MainActivity's Page). */
    class Nav(title: String, desc: String? = null, val target: String) : Setting(title, desc, Need.None, emptyList())
}

/** A row on the main screen. [items] is its page; [target] instead opens one of the app's own pages directly. */
class Category(val title: String, val summary: String, val icon: ImageVector, val items: List<Setting> = emptyList(), val target: String? = null)

// --------------------------------------------------------------------------------------- reading and writing

private lateinit var appCtx: Context

/** Reads straight from Android's settings (no Shizuku needed); Shizuku only for the few keys apps may not read. */
private suspend fun get(ns: String, key: String): String? = withContext(Dispatchers.IO) {
    val cr = appCtx.contentResolver
    val direct = runCatching {
        when (ns) {
            "system" -> Settings.System.getString(cr, key)
            "secure" -> Settings.Secure.getString(cr, key)
            else -> Settings.Global.getString(cr, key)
        }
    }
    direct.getOrNull()?.takeIf { it.isNotEmpty() && it != "null" }
        ?: if (direct.isFailure && Shell.ready) Shell.out("settings get $ns $key")?.trim()?.takeIf { it.isNotEmpty() && it != "null" } else null
}

/** "Modify system settings" covers Android's public system keys; Shizuku can write any key. */
private suspend fun put(ns: String, key: String, value: String): Boolean = withContext(Dispatchers.IO) {
    if (ns == "system" && Settings.System.canWrite(appCtx) &&
        runCatching { Settings.System.putString(appCtx.contentResolver, key, value) }.getOrDefault(false)) return@withContext true
    Shell.ready && Shell.run("settings put $ns $key ${Shell.q(value)}").ok
}

/** Keys apps may change with "Modify system settings" (Android's public system settings). */
private val PUBLIC_SYSTEM = setOf("screen_brightness", "screen_brightness_mode", "screen_off_timeout", "accelerometer_rotation",
    "time_12_24", "haptic_feedback_enabled", "sound_effects_enabled", "dtmf_tone", "vibrate_when_ringing")

private fun flag(ns: String, key: String, title: String, desc: String? = null, on: String = "1", off: String = "0", fallback: List<Intent> = emptyList()) =
    Setting.Toggle(title, desc, if (ns == "system" && key in PUBLIC_SYSTEM) Need.Write else Need.Shell, fallback,
        read = { get(ns, key)?.let { it == on } ?: false }, write = { put(ns, key, if (it) on else off) })

private fun choice(ns: String, key: String, title: String, options: List<Pair<String, String>>, desc: String? = null,
                   fallback: List<Intent> = emptyList(), format: (String) -> String = { it }) =
    Setting.Choice(title, desc, if (ns == "system" && key in PUBLIC_SYSTEM) Need.Write else Need.Shell, fallback,
        options = { options }, read = { get(ns, key) }, write = { put(ns, key, it) }, format = format)

/** A screen timeout in ms, for values not in the list (set by another app). */
private fun timeout(v: String): String {
    val ms = v.toLongOrNull() ?: return v
    return when {
        ms >= Int.MAX_VALUE -> "Never"
        ms >= 3_600_000 -> "${ms / 3_600_000} h"
        ms >= 60_000 -> "${ms / 60_000} minutes"
        else -> "${ms / 1000} seconds"
    }
}

private fun svc(title: String, desc: String?, fallback: List<Intent>, read: suspend () -> Boolean?, enable: String, disable: String) =
    Setting.Toggle(title, desc, Need.Shell, fallback, read = read, write = { Shell.run(if (it) enable else disable).ok })

/** Holder of an Android role (default app), and the apps that can take it. */
private fun role(ctx: Context, title: String, role: String, candidates: () -> Intent) = Setting.Choice(
    title, fallback = listOf(intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)),
    options = {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(candidates(), 0).map { it.activityInfo.packageName }.distinct()
            .map { it to (runCatching { pm.getApplicationInfo(it, 0).loadLabel(pm).toString() }.getOrDefault(it)) }
            .sortedBy { it.second.lowercase() }.map { it.second to it.first }
    },
    read = {
        if (Shell.ready) Shell.out("cmd role get-role-holders --user ${Shell.userId} $role")?.lines()?.firstOrNull { it.isNotBlank() }?.trim()
        else if (Build.VERSION.SDK_INT >= 29) {
            // Without Shizuku: which app answers the role's intent by default.
            val ri = ctx.packageManager.resolveActivity(candidates(), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ri?.activityInfo?.packageName?.takeIf { it != "android" }
        } else null
    },
    write = { Shell.run("cmd role add-role-holder --user ${Shell.userId} $role ${Shell.q(it)} 0").ok },
)

fun intent(action: String) = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
private fun panel(action: String) = if (Build.VERSION.SDK_INT >= 29) listOf(intent(action)) else emptyList()

// --------------------------------------------------------------------------------------- the settings

fun categories(ctx: Context): List<Category> {
    appCtx = ctx.applicationContext
    val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    fun volume(title: String, stream: Int) = Setting.Level(
        title, need = Need.None, max = audio.getStreamMaxVolume(stream),
        read = { audio.getStreamVolume(stream) },
        // Lowering the ring volume to 0 means silent mode, which needs Do Not Disturb access: fails quietly then.
        write = { runCatching { audio.setStreamVolume(stream, it, 0) }.isSuccess },
    )
    val timeouts = listOf("15 seconds" to "15000", "30 seconds" to "30000", "1 minute" to "60000", "2 minutes" to "120000",
        "5 minutes" to "300000", "10 minutes" to "600000", "30 minutes" to "1800000")
    val display = listOf(intent(Settings.ACTION_DISPLAY_SETTINGS))
    val sound = listOf(intent(Settings.ACTION_SOUND_SETTINGS))
    val dev = listOf(intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
    val wireless = listOf(intent(Settings.ACTION_WIRELESS_SETTINGS))
    return listOf(
        Category("Network & internet", "Wi-Fi, mobile data, airplane mode", Icons.Outlined.Wifi, listOf(
            svc("Wi-Fi", null, panel(Settings.Panel.ACTION_WIFI) + intent(Settings.ACTION_WIFI_SETTINGS),
                { get("global", "wifi_on")?.let { it != "0" } }, "svc wifi enable", "svc wifi disable"),
            svc("Mobile data", null, panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) + intent(Settings.ACTION_DATA_ROAMING_SETTINGS),
                { get("global", "mobile_data")?.let { it != "0" } }, "svc data enable", "svc data disable"),
            svc("Airplane mode", null, listOf(intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)),
                { get("global", "airplane_mode_on")?.let { it == "1" } }, "cmd connectivity airplane-mode enable", "cmd connectivity airplane-mode disable"),
            Setting.Choice("Private DNS", "Encrypted DNS. AdGuard also blocks ads and trackers.", fallback = wireless, options = {
                listOf("Off" to "off", "Automatic" to "opportunistic", "AdGuard" to "dns.adguard-dns.com",
                    "Cloudflare" to "one.one.one.one", "Quad9" to "dns.quad9.net", "Mullvad" to "dns.mullvad.net")
            }, read = {
                when (val mode = get("global", "private_dns_mode")) { "hostname" -> get("global", "private_dns_specifier"); null -> "opportunistic"; else -> mode }
            }, write = {
                if (it == "off" || it == "opportunistic") put("global", "private_dns_mode", it)
                else put("global", "private_dns_specifier", it) && put("global", "private_dns_mode", "hostname")
            }),
            Setting.Nav("Data used", "Per app, last 30 days", "data"),
            Setting.Link("SIM cards & mobile network", intents = listOf(intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS), intent(Settings.ACTION_DATA_ROAMING_SETTINGS))),
            Setting.Link("Hotspot & tethering", intents = wireless),
            Setting.Link("VPN", intents = listOf(intent(Settings.ACTION_VPN_SETTINGS))),
        )),
        Category("Connected devices", "Bluetooth, NFC, cast", Icons.Outlined.Bluetooth, listOf(
            svc("Bluetooth", null, listOf(intent(Settings.ACTION_BLUETOOTH_SETTINGS)),
                { get("global", "bluetooth_on")?.let { it != "0" } }, "svc bluetooth enable", "svc bluetooth disable"),
            svc("NFC", null, listOf(intent(Settings.ACTION_NFC_SETTINGS)), { NfcAdapter.getDefaultAdapter(ctx)?.isEnabled }, "svc nfc enable", "svc nfc disable"),
            Setting.Link("Pair a new device", intents = listOf(intent(Settings.ACTION_BLUETOOTH_SETTINGS))),
            Setting.Link("Cast", intents = listOf(intent(Settings.ACTION_CAST_SETTINGS))),
        )),
        Category("Apps", "All apps, default apps", Icons.Outlined.Apps, listOf(
            Setting.Nav("All apps", "Uninstall, disable, permissions, removal advice", "apps"),
            role(ctx, "Home screen", "android.app.role.HOME") { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME) },
            role(ctx, "Browser", "android.app.role.BROWSER") { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE) },
            role(ctx, "Phone", "android.app.role.DIALER") { Intent(Intent.ACTION_DIAL) },
            role(ctx, "SMS", "android.app.role.SMS") { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) },
            Setting.Link("Special app access", "Usage access, all files, install apps and more", listOf(intent("android.settings.SPECIAL_APP_ACCESS_SETTINGS"), intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS))),
        )),
        Category("Notifications", "Lock screen, do not disturb", Icons.Outlined.Notifications, listOf(
            Setting.Toggle("Do not disturb", fallback = listOf(intent("android.settings.ZEN_MODE_SETTINGS"), intent(Settings.ACTION_SOUND_SETTINGS)),
                read = { get("global", "zen_mode")?.let { it != "0" } ?: false },
                write = { Shell.run("cmd notification set_dnd ${if (it) "priority" else "off"}").ok }),
            flag("secure", "lock_screen_show_notifications", "Notifications on lock screen", fallback = listOf(intent("android.settings.LOCK_SCREEN_SETTINGS"), intent(Settings.ACTION_SECURITY_SETTINGS))),
            flag("secure", "lock_screen_allow_private_notifications", "Show sensitive content on lock screen", fallback = listOf(intent(Settings.ACTION_SECURITY_SETTINGS))),
            Setting.Link("App notifications", intents = listOf(intent("android.settings.ALL_APPS_NOTIFICATION_SETTINGS"), intent(Settings.ACTION_SETTINGS))),
        )),
        Category("Display", "Brightness, dark theme, screen timeout", Icons.Outlined.BrightnessMedium, listOf(
            Setting.Level("Brightness", need = Need.Write, fallback = display, max = 255, read = { get("system", "screen_brightness")?.toIntOrNull() },
                write = { put("system", "screen_brightness_mode", "0") && put("system", "screen_brightness", it.toString()) },
                format = { "${it * 100 / 255}%" }),
            flag("system", "screen_brightness_mode", "Automatic brightness", fallback = display),
            Setting.Choice("Dark theme", fallback = display, options = { listOf("Off" to "no", "On" to "yes", "Automatic" to "auto") },
                read = {
                    val mode = (ctx.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager).nightMode
                    when (mode) { android.app.UiModeManager.MODE_NIGHT_YES -> "yes"; android.app.UiModeManager.MODE_NIGHT_NO -> "no"; else -> "auto" }
                },
                write = { Shell.run("cmd uimode night $it").ok }),
            choice("system", "screen_off_timeout", "Screen timeout", timeouts, fallback = display, format = ::timeout),
            flag("system", "accelerometer_rotation", "Auto-rotate screen", fallback = display),
            choice("system", "font_scale", "Font size", listOf("Small" to "0.85", "Default" to "1.0", "Large" to "1.15", "Largest" to "1.3"), fallback = display),
            Setting.Choice("Display size", fallback = display, options = {
                val phys = Shell.out("wm density")?.lines()?.firstOrNull { "Physical" in it }?.substringAfter(":")?.trim()?.toIntOrNull() ?: 440
                listOf("Smaller" to (phys * 0.9).toInt().toString(), "Default" to "reset", "Larger" to (phys * 1.1).toInt().toString())
            }, read = {
                if (!Shell.ready) null
                else Shell.out("wm density").orEmpty().lines().firstOrNull { "Override" in it }?.substringAfter(":")?.trim() ?: "reset"
            }, write = { Shell.run("wm density $it").ok }),
            Setting.Choice("Refresh rate", "If the screen can't do a rate, it uses the nearest one.", fallback = display,
                options = { listOf("60 Hz" to "60", "90 Hz" to "90", "120 Hz" to "120") },
                read = { get("system", "peak_refresh_rate")?.substringBefore('.') },
                write = { put("system", "peak_refresh_rate", "$it.0") && put("system", "user_refresh_rate", it) }),
        )),
        Category("Sound & vibration", "Volume, ringtone, touch sounds", Icons.Outlined.VolumeUp, listOf(
            volume("Media volume", AudioManager.STREAM_MUSIC),
            volume("Call volume", AudioManager.STREAM_VOICE_CALL),
            volume("Ring volume", AudioManager.STREAM_RING),
            volume("Notification volume", AudioManager.STREAM_NOTIFICATION),
            volume("Alarm volume", AudioManager.STREAM_ALARM),
            flag("system", "vibrate_when_ringing", "Vibrate for calls", fallback = sound),
            flag("system", "haptic_feedback_enabled", "Vibrate on touch", fallback = sound),
            flag("system", "sound_effects_enabled", "Touch sounds", fallback = sound),
            flag("system", "dtmf_tone", "Dial pad tones", fallback = sound),
            Setting.Link("Ringtone and other sounds", intents = sound),
        )),
        Category("Battery", "Level, battery saver, usage", Icons.Outlined.BatteryFull, listOf(
            Setting.Nav("Battery", "Level, temperature and health", "battery"),
            Setting.Toggle("Battery saver", fallback = listOf(intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)),
                read = { get("global", "low_power")?.let { it == "1" } ?: false },
                write = { Shell.run("cmd power set-mode ${if (it) 1 else 0}").ok }),
            flag("system", "status_bar_show_battery_percent", "Battery percentage in status bar", fallback = listOf(intent(Intent.ACTION_POWER_USAGE_SUMMARY))),
            Setting.Link("Battery usage per app", intents = listOf(intent(Intent.ACTION_POWER_USAGE_SUMMARY), intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))),
        )),
        Category("Storage", "Free space and what uses it", Icons.Outlined.SdStorage, target = "storage"),
        Category("Location", "On or off, apps with location", Icons.Outlined.LocationOn, listOf(
            svc("Location", null, listOf(intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
                { get("secure", "location_mode")?.let { it != "0" } }, "cmd location set-location-enabled true", "cmd location set-location-enabled false"),
            Setting.Nav("Apps with location access", null, "perm:Location"),
            Setting.Link("Android's location settings", intents = listOf(intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))),
        )),
        Category("Security & privacy", "Privacy check, screen lock, permissions", Icons.Outlined.Security, listOf(
            Setting.Nav("Privacy check", "Risky apps, and who can use the camera, location, microphone and more", "check"),
            flag("system", "show_password", "Show passwords", "Shows each letter briefly as you type", fallback = listOf(intent(Settings.ACTION_SECURITY_SETTINGS))),
            Setting.Link("Screen lock & fingerprint", intents = listOf(intent(Settings.ACTION_SECURITY_SETTINGS))),
            Setting.Link("Permission manager", intents = listOf(intent("android.intent.action.MANAGE_PERMISSIONS"), intent(Settings.ACTION_PRIVACY_SETTINGS))),
            Setting.Link("Privacy", intents = listOf(intent(Settings.ACTION_PRIVACY_SETTINGS))),
        )),
        Category("Screen time", "Time in each app today", Icons.Outlined.HourglassEmpty, target = "screentime"),
        Category("Accessibility", "Animations, taps, Android's accessibility", Icons.Outlined.Accessibility, listOf(
            Setting.Choice("Animation speed", fallback = dev, options = { listOf("Off" to "0", "Fast" to "0.5", "Normal" to "1.0", "Slow" to "1.5") },
                read = { get("global", "animator_duration_scale") ?: "1.0" },
                write = { v -> listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale").all { put("global", it, v) } }),
            flag("system", "show_touches", "Show taps", "Draws a dot where you touch. Handy for screen recordings.", fallback = dev),
            Setting.Link("Android's accessibility settings", intents = listOf(intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))),
        )),
        Category("System", "Languages, keyboard, date & time, developer options", Icons.Outlined.PhoneAndroid, listOf(
            Setting.Link("Languages", intents = listOf(intent(Settings.ACTION_LOCALE_SETTINGS))),
            Setting.Choice("Keyboard", fallback = listOf(intent(Settings.ACTION_INPUT_METHOD_SETTINGS)), options = {
                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.enabledInputMethodList.map { it.loadLabel(ctx.packageManager).toString() to it.id }
            }, read = { get("secure", "default_input_method") }, write = { Shell.run("ime set ${Shell.q(it)}").ok }),
            flag("global", "auto_time", "Automatic time", fallback = listOf(intent(Settings.ACTION_DATE_SETTINGS))),
            flag("global", "auto_time_zone", "Automatic time zone", fallback = listOf(intent(Settings.ACTION_DATE_SETTINGS))),
            flag("system", "time_12_24", "24-hour clock", on = "24", off = "12", fallback = listOf(intent(Settings.ACTION_DATE_SETTINGS))),
            Setting.Link("Date & time", intents = listOf(intent(Settings.ACTION_DATE_SETTINGS))),
            flag("global", "stay_on_while_plugged_in", "Stay awake while charging", "Screen never turns off while plugged in.", on = "7", fallback = dev),
            Setting.Link("Developer options", "Wireless debugging (for Shizuku) and more", dev),
            Setting.Link("System update", intents = listOf(intent("android.settings.SYSTEM_UPDATE_SETTINGS"), intent(Settings.ACTION_DEVICE_INFO_SETTINGS))),
            Setting.Link("Reset options", intents = listOf(intent("android.settings.BACKUP_AND_RESET_SETTINGS"), intent(Settings.ACTION_SETTINGS))),
        )),
        Category("About phone", "Model, Android version, memory", Icons.Outlined.Info, target = "about"),
    )
}

// --------------------------------------------------------------------------------------- UI

/** Whether a row can be changed here right now. */
@Composable
fun usable(s: Setting): Boolean {
    val ctx = LocalContext.current
    val shell by Shell.state.collectAsState()
    return when (s.need) {
        Need.None -> true
        Need.Shell -> shell == ShellState.Ready
        Need.Write -> shell == ShellState.Ready || Settings.System.canWrite(ctx)
    }
}

private fun openFirst(ctx: Context, intents: List<Intent>) =
    intents.firstOrNull { runCatching { ctx.startActivity(it) }.isSuccess } != null

@Composable
fun SettingRow(s: Setting, resumed: Int, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val can = usable(s)
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Can't change it here: tapping opens Android's own page (or says what it needs when there is none).
    val elsewhere: () -> Unit = {
        if (!openFirst(ctx, s.fallback)) android.widget.Toast.makeText(ctx,
            if (s.need == Need.Write) "Allow \"Modify system settings\" or Shizuku first" else "Needs Shizuku", android.widget.Toast.LENGTH_SHORT).show()
    }
    fun done(ok: Boolean) { version++; if (!ok) android.widget.Toast.makeText(ctx, "Android didn't allow that change", android.widget.Toast.LENGTH_SHORT).show() }

    @Composable
    fun Body(value: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
        Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.title)
                val sub = listOfNotNull(value ?: s.desc, if (!can) (if (s.fallback.isNotEmpty()) "Opens Android's settings" else "Needs Shizuku") else null)
                    .joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            trailing()
        }
    }

    when (s) {
        is Setting.Link -> Body(s.desc, Modifier.clickable { openFirst(ctx, s.fallback) }) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp), tint = muted)
        }
        is Setting.Nav -> Body(s.desc, Modifier.clickable { go(s.target) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = muted)
        }
        is Setting.Toggle -> {
            var on by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(version, resumed) { on = s.read() }
            Body(null, Modifier.clickable { if (!can) elsewhere() else on?.let { v -> scope.launch { done(s.write(!v)) } } }) {
                if (on == null && can) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(20.dp), strokeWidth = 2.dp)
                else Switch(checked = on == true, onCheckedChange = { v -> if (!can) elsewhere() else scope.launch { done(s.write(v)) } })
            }
        }
        is Setting.Choice -> {
            var value by remember { mutableStateOf<String?>(null) }
            var options by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
            var dialog by remember { mutableStateOf(false) }
            LaunchedEffect(version, resumed) { options = runCatching { s.options() }.getOrDefault(emptyList()); value = s.read() }
            val label = options.firstOrNull { it.second == value }?.first ?: value?.let(s.format)
            Body(label, Modifier.clickable { if (can) dialog = true else elsewhere() })
            if (dialog) AlertDialog(
                onDismissRequest = { dialog = false },
                title = { Text(s.title) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        s.desc?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp)) }
                        if (options.isEmpty()) Text("Nothing to choose from.")
                        options.forEach { (name, v) ->
                            Row(Modifier.fillMaxWidth().clickable { dialog = false; scope.launch { done(s.write(v)) } }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = v == value, onClick = null)
                                Text(name, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = false }) { Text("Close") } },
            )
        }
        is Setting.Level -> {
            var value by remember { mutableStateOf<Int?>(null) }
            var drag by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(version, resumed) { value = s.read()?.also { drag = it.toFloat() } }
            Column(Modifier.clickable(enabled = !can) { elsewhere() }) {
                Body(value?.let { s.format(drag.toInt()) })
                if (value != null) Slider(
                    value = drag, onValueChange = { if (can) drag = it }, valueRange = 0f..s.max.toFloat(), enabled = can,
                    onValueChangeFinished = { scope.launch { done(s.write(drag.toInt())) } },
                    modifier = Modifier.padding(horizontal = 16.dp).height(32.dp),
                )
            }
        }
    }
}

/** Row on the main screen. */
@Composable
fun CategoryRow(c: Category, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(c.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, style = MaterialTheme.typography.titleMedium)
            Text(c.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
