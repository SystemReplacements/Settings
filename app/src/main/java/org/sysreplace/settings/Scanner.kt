package org.sysreplace.settings

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.provider.Settings
import java.util.Calendar

/** A dangerous-permission group, shown in the Permissions tab. */
enum class PermGroup(val title: String, val perms: List<String>) {
    Location("Location", listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
    Camera("Camera", listOf(Manifest.permission.CAMERA)),
    Microphone("Microphone", listOf(Manifest.permission.RECORD_AUDIO)),
    Contacts("Contacts", listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    Sms("SMS", listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)),
    Phone("Phone & call logs", listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)),
    Calendar("Calendar", listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    Media("Files & media", listOf(
        Manifest.permission.READ_EXTERNAL_STORAGE, "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO",
    )),
    Sensors("Body sensors & activity", listOf(Manifest.permission.BODY_SENSORS, "android.permission.ACTIVITY_RECOGNITION")),
    Nearby("Nearby devices", listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT", "android.permission.NEARBY_WIFI_DEVICES")),
}

enum class Severity(val label: String) { High("High risk"), Medium("Medium"), Low("Low") }

data class Finding(val severity: Severity, val title: String, val detail: String)

data class AppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val uid: Int,
    val granted: Set<PermGroup>,
    val backgroundLocation: Boolean,
    val findings: List<Finding>,
    val version: String = "",
    val enabled: Boolean = true,
    /** A system app removed for this user ("pm uninstall --user"); it can be brought back. */
    val uninstalled: Boolean = false,
    val installed: Long = 0,
    val updated: Long = 0,
) {
    val worst: Severity? get() = findings.minByOrNull { it.severity.ordinal }?.severity
}

data class Battery(val level: Int, val charging: Boolean, val tempC: Float, val health: String, val voltage: Int)
data class Storage(val total: Long, val free: Long)
data class UsageRow(val packageName: String, val label: String, val value: Long)

data class PermRow(val name: String, val label: String, val granted: Boolean, val runtime: Boolean)

/** Everything shown on an app's detail page. */
data class AppDetails(
    val packageName: String,
    val label: String,
    val version: String,
    val installer: String,
    val installed: Long,
    val updated: Long,
    val targetSdk: Int,
    val uid: Int,
    val isSystem: Boolean,
    val enabled: Boolean,
    val perms: List<PermRow>,
)

/** Everything here uses normal app APIs: no root or Shizuku needed. */
class Scanner(private val ctx: Context) {
    private val pm = ctx.packageManager

    fun label(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
    fun icon(pkg: String) = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()

    fun scanApps(): List<AppInfo> {
        // MATCH_UNINSTALLED_PACKAGES also lists system apps removed for this user, so they can be restored.
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS
        val packages: List<PackageInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
        }
        val admins = (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).activeAdmins.orEmpty().map { it.packageName }.toSet()
        val a11y = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val listeners = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager

        return packages.mapNotNull { p ->
            val ai = p.applicationInfo ?: return@mapNotNull null
            if (p.packageName == ctx.packageName) return@mapNotNull null
            val gone = (ai.flags and ApplicationInfo.FLAG_INSTALLED) == 0
            if (gone && (ai.flags and ApplicationInfo.FLAG_SYSTEM) == 0) return@mapNotNull null
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val req = p.requestedPermissions.orEmpty()
            val flags = p.requestedPermissionsFlags ?: IntArray(req.size)
            val grantedPerms = req.indices.filter { (flags[it] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 }.map { req[it] }.toSet()
            val groups = PermGroup.entries.filter { g -> g.perms.any { it in grantedPerms } }.toSet()
            val bgLocation = Manifest.permission.ACCESS_BACKGROUND_LOCATION in grantedPerms

            val f = mutableListOf<Finding>()
            if (!isSystem && !gone) {
                if (p.packageName in admins) f += Finding(Severity.High, "Device administrator", "Can lock or wipe the phone and may block its own uninstall.")
                if (a11y.contains("${p.packageName}/")) f += Finding(Severity.High, "Accessibility service on", "Can read everything on screen and tap for you.")
                if (listeners.contains("${p.packageName}/")) f += Finding(Severity.Medium, "Reads notifications", "Sees all notifications, including messages and 2FA codes.")
                if (opAllowed(appOps, "android:system_alert_window", ai.uid, p.packageName) && Manifest.permission.SYSTEM_ALERT_WINDOW in req)
                    f += Finding(Severity.Medium, "Draws over other apps", "Can show windows on top of other apps.")
                if (Manifest.permission.REQUEST_INSTALL_PACKAGES in req && opAllowed(appOps, "android:request_install_packages", ai.uid, p.packageName))
                    f += Finding(Severity.Medium, "Can install apps", "Allowed to install other apps.")
                if (PermGroup.Sms in groups) f += Finding(Severity.Medium, "SMS access", "Can read your text messages.")
                if (bgLocation) f += Finding(Severity.Medium, "Location all the time", "Can see your location while in the background.")
                val installer = installerOf(p.packageName)
                if (installer == null || installer !in TRUSTED_INSTALLERS) {
                    f += Finding(Severity.Low, "Sideloaded", "Installed from ${installer?.let { label(it) } ?: "an unknown source"}, not from an app store.")
                }
                if ((ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) f += Finding(Severity.Low, "Debuggable build", "A development build; its data can be read over USB.")
                if (ai.targetSdkVersion < 28) f += Finding(Severity.Low, "Outdated app", "Targets Android ${ai.targetSdkVersion}, skipping newer privacy protections.")
            }
            if (!org.sysreplace.common.SRSettings.bool("sec_sideloaded", true)) f.removeAll { it.title == "Sideloaded" }
            if (!org.sysreplace.common.SRSettings.bool("sec_outdated", true)) f.removeAll { it.title == "Outdated app" }
            AppInfo(p.packageName, runCatching { ai.loadLabel(pm).toString() }.getOrDefault(p.packageName), isSystem, ai.uid,
                if (gone) emptySet() else groups, bgLocation && !gone, f, p.versionName.orEmpty(), ai.enabled, gone,
                p.firstInstallTime, p.lastUpdateTime)
        }.sortedBy { it.label.lowercase() }
    }

    /** Path of the app's main APK, for exporting. */
    fun apkPath(pkg: String): String? = runCatching { pm.getApplicationInfo(pkg, 0).sourceDir }.getOrNull()

    /** The app's own APK files (base + splits). Not its folder: some apps share one (framework-res, overlays). */
    fun apkSize(pkg: String): Long? = runCatching {
        val ai = pm.getApplicationInfo(pkg, 0)
        java.io.File(ai.sourceDir).length() + ai.splitSourceDirs.orEmpty().sumOf { java.io.File(it).length() }
    }.getOrNull()

    fun details(pkg: String): AppDetails? = runCatching {
        val f = PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS
        val p = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(f.toLong()))
        else @Suppress("DEPRECATION") pm.getPackageInfo(pkg, f)
        val ai = p.applicationInfo!!
        val req = p.requestedPermissions.orEmpty()
        val flags = p.requestedPermissionsFlags ?: IntArray(req.size)
        val perms = req.indices.map { i ->
            val info = runCatching { pm.getPermissionInfo(req[i], 0) }.getOrNull()
            @Suppress("DEPRECATION")
            val runtime = info != null && (info.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_MASK_BASE) == android.content.pm.PermissionInfo.PROTECTION_DANGEROUS
            val label = info?.loadLabel(pm)?.toString()?.takeIf { it != req[i] }?.replaceFirstChar { it.uppercase() }
                ?: req[i].substringAfterLast('.').replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
            PermRow(req[i], label, (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0, runtime)
        }.distinctBy { it.name }.sortedWith(compareBy({ !it.runtime }, { !it.granted }, { it.label }))
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
        AppDetails(
            pkg, ai.loadLabel(pm).toString(), "${p.versionName ?: "?"} ($code)",
            installerOf(pkg)?.let { label(it) } ?: "Unknown / preinstalled", p.firstInstallTime, p.lastUpdateTime,
            ai.targetSdkVersion, ai.uid, (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, ai.enabled, perms,
        )
    }.getOrNull()

    private fun installerOf(pkg: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
    }.getOrNull()

    private fun opAllowed(appOps: AppOpsManager, op: String, uid: Int, pkg: String): Boolean = runCatching {
        val mode = if (Build.VERSION.SDK_INT >= 29) appOps.unsafeCheckOpNoThrow(op, uid, pkg)
        else @Suppress("DEPRECATION") appOps.checkOpNoThrow(op, uid, pkg)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun battery(): Battery? {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            else -> "Unknown"
        }
        return Battery(
            level, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f, health, i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
        )
    }

    fun storage(): Storage {
        val s = StatFs(Environment.getDataDirectory().path)
        return Storage(s.totalBytes, s.availableBytes)
    }

    fun hasUsageAccess(): Boolean {
        val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return opAllowed(appOps, AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
    }

    private fun startOfToday() = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Foreground time per app today, in ms. */
    fun screenTimeToday(): List<UsageRow> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        return usm.queryAndAggregateUsageStats(startOfToday(), System.currentTimeMillis())
            .values.filter { it.totalTimeInForeground > 60_000 && it.packageName != ctx.packageName }
            .map { UsageRow(it.packageName, label(it.packageName), it.totalTimeInForeground) }
            .sortedByDescending { it.value }
    }

    /** Bytes per app over the last 30 days, Wi-Fi + mobile. */
    fun dataUsage30d(): Pair<Long, List<UsageRow>> {
        val nsm = ctx.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
        val end = System.currentTimeMillis()
        val start = end - 30L * 24 * 3600 * 1000
        val perUid = HashMap<Int, Long>()
        for (type in listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
            runCatching {
                @Suppress("DEPRECATION")
                val stats = nsm.querySummary(type, null, start, end)
                val b = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(b)
                    perUid[b.uid] = (perUid[b.uid] ?: 0) + b.rxBytes + b.txBytes
                }
                stats.close()
            }
        }
        val total = perUid.values.sum()
        val rows = perUid.filter { it.value > 1_000_000 }.map { (uid, bytes) ->
            val pkgs = pm.getPackagesForUid(uid)
            val name = when {
                uid == Process.SYSTEM_UID || uid == 0 -> "Android system"
                pkgs.isNullOrEmpty() -> "Removed apps / uid $uid"
                pkgs.size == 1 -> label(pkgs[0])
                else -> label(pkgs[0]) + " (+${pkgs.size - 1} shared)"
            }
            UsageRow(pkgs?.firstOrNull() ?: "uid:$uid", name, bytes)
        }.sortedByDescending { it.value }
        return total to rows
    }

    companion object {
        val TRUSTED_INSTALLERS = setOf(
            "com.android.vending", "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.aurora.store",
            "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid", "org.sysreplace.manager", "com.xiaomi.mipicks",
            "com.xiaomi.market", "com.xiaomi.discover",
        )
    }
}
