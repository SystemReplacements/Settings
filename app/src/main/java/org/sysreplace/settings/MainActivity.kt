package org.sysreplace.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import android.os.Build
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.sysreplace.common.PrefChoice
import org.sysreplace.common.PrefSwitch
import org.sysreplace.common.Release
import org.sysreplace.common.SRActivity
import org.sysreplace.common.SRAppTheme
import org.sysreplace.common.SRSettings
import org.sysreplace.common.SettingsScreen
import org.sysreplace.common.SettingsSection
import org.sysreplace.shizuku.Shell
import org.sysreplace.shizuku.ShellState
import org.sysreplace.shizuku.ShizukuBanner
import java.io.File

class MainActivity : SRActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shell.init(this)
        setContent { SRAppTheme { SettingsApp(Scanner(this)) } }
    }
}

/** Empty until the first public release; entries start from then on. */
private val CHANGELOG = emptyList<Release>()

private val RED = Color(0xFFD32F2F)
private val AMBER = Color(0xFFF57C00)
private val GREEN = Color(0xFF388E3C)
private val BLUE = Color(0xFF1976D2)

private fun sevColor(s: Severity?) = when (s) { Severity.High -> RED; Severity.Medium -> AMBER; Severity.Low -> BLUE; null -> GREEN }

/** Set when the user is sent to another screen (App info, Android's uninstall prompt...): things may change there
 *  that the package change counter doesn't see, so the app list is read again on return. */
private var wentOutside = false

private fun open(ctx: Context, vararg intents: Intent) {
    for (i in intents) if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) { wentOutside = true; return }
}

private fun appSettings(ctx: Context, pkg: String) = open(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

/** Findings that make up the "Special access" part of the check list. */
private val SPECIAL = listOf(
    "Device administrator", "Accessibility service on", "Reads notifications",
    "Draws over other apps", "Can install apps", "Location all the time",
)

/** Where the user is. Home is the list of categories; everything else is a page on top of it. */
private sealed interface Page {
    val title: String
    data class Cat(val cat: Category) : Page { override val title get() = cat.title }
    data class App(val pkg: String, override val title: String) : Page
    data class Perm(val group: PermGroup) : Page { override val title get() = group.title }
    data class Special(override val title: String) : Page
    data object Apps : Page { override val title = "All apps" }
    data object Check : Page { override val title = "Privacy check" }
    data object Storage : Page { override val title = "Storage" }
    data object Battery : Page { override val title = "Battery" }
    data object ScreenTime : Page { override val title = "Screen time today" }
    data object Data : Page { override val title = "Data used, last 30 days" }
    data object System : Page { override val title = "System apps" }
    data object About : Page { override val title = "About phone" }
}

/** The page a settings row or category points at (see Setting.Nav). */
private fun target(t: String): Page? = when {
    t == "apps" -> Page.Apps
    t == "check" -> Page.Check
    t == "storage" -> Page.Storage
    t == "battery" -> Page.Battery
    t == "screentime" -> Page.ScreenTime
    t == "data" -> Page.Data
    t == "about" -> Page.About
    t.startsWith("perm:") -> runCatching { Page.Perm(PermGroup.valueOf(t.removePrefix("perm:"))) }.getOrNull()
    else -> null
}

/** Pages that show the list of apps (scanning every app takes a moment, so only these do it). */
private fun Page?.needsApps() = this is Page.App || this is Page.Perm || this is Page.Special || this == Page.Apps || this == Page.Check || this == Page.System

private enum class Filter(val title: String) { User("Your apps"), System("System"), Disabled("Disabled"), Removed("Removed") }

private fun AppInfo.matches(f: Filter) = when (f) {
    Filter.User -> !isSystem && !uninstalled
    Filter.System -> isSystem && !uninstalled
    Filter.Disabled -> !enabled && !uninstalled
    Filter.Removed -> uninstalled
}

// --------------------------------------------------------------------------------------- actions (Shizuku)

/** Whether [pkg] is still installed for this user (apps removed for this user only don't count). */
private fun installedHere(ctx: Context, pkg: String): Boolean =
    runCatching { ctx.packageManager.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

/** What an uninstall came to: [reason] is why it failed, when the system said. */
private data class Removed(val ok: Boolean, val reason: String? = null)

/**
 * Uninstalls [pkg]. With Shizuku: silently through the package installer (as Canta does), then the pm command forms, for this user first (a plain `pm uninstall` would also remove it from
 * work profiles and other users); system apps can be restored. Some phones (HyperOS, One UI) refuse one form of the
 * command, or print warnings even when it worked, so the result is whether the app is really gone, and other forms
 * are tried before giving up. Without Shizuku: Android's own uninstall prompt for normal apps; system apps can't be
 * removed.
 */
private suspend fun uninstall(ctx: Context, pkg: String, system: Boolean): Removed {
    if (Shell.ready) {
        val q = Shell.q(pkg)
        val u = Shell.userId
        val keep = system && SRSettings.bool("am_keep_data", true)
        val tries = buildList {
            if (keep) add("pm uninstall -k --user $u $q")
            add("pm uninstall --user $u $q")
            if (keep) add("cmd package uninstall -k --user $u $q")
            add("cmd package uninstall --user $u $q")
            // A normal app the dialog said would be deleted: for all users, as a last try.
            if (!system) add("pm uninstall $q")
        }
        // First the way Canta does it: straight through the package installer, which works on phones that refuse
        // the pm command. The commands stay as a fallback.
        val direct = Shell.uninstall(pkg, u, system, keep)
        if (!installedHere(ctx, pkg)) return Removed(true)
        var reason: String? = direct.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(120)
        for (cmd in tries) {
            val r = Shell.run(cmd)
            if (!installedHere(ctx, pkg)) return Removed(true)
            if (reason == null) reason = r.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.removePrefix("Failure")?.trim()?.removeSurrounding("[", "]")?.take(120)
        }
        return Removed(false, reason)
    }
    if (system) return Removed(false)
    withContext(Dispatchers.Main) { open(ctx, Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) }
    return Removed(true)
}

private suspend fun restore(pkg: String) = Shell.run("cmd package install-existing --user ${Shell.userId} ${Shell.q(pkg)}").ok
private suspend fun setEnabled(pkg: String, on: Boolean) =
    Shell.run(if (on) "pm enable --user ${Shell.userId} ${Shell.q(pkg)}" else "pm disable-user --user ${Shell.userId} ${Shell.q(pkg)}").ok
private suspend fun forceStop(pkg: String) = Shell.run("am force-stop ${Shell.q(pkg)}").ok
private suspend fun clearData(pkg: String) = Shell.run("pm clear --user ${Shell.userId} ${Shell.q(pkg)}").ok

private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, if (msg.length > 40) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

/** What a confirmation dialog is asking about. */
private data class Ask(val title: String, val text: String, val button: String, val run: suspend () -> Unit)

// --------------------------------------------------------------------------------------- main screen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsApp(scanner: Scanner) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cats = remember { categories(ctx) }
    var home by rememberSaveable { mutableStateOf("") }
    var resumed by remember { mutableIntStateOf(0) }
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val stack = remember { mutableStateListOf<Page>() }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.User) }
    var tagFilter by rememberSaveable { mutableStateOf<Removal?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    val shell by Shell.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    /** Package change counter at the last scan (see PackageManager.getChangedPackages). */
    var seq by remember { mutableIntStateOf(0) }
    val page = stack.lastOrNull()
    BackHandler(page == null && home.isNotEmpty()) { home = "" }
    val needApps = page.needsApps()
    // The ~900 KB debloat list is only read once a page that shows it opens.
    LaunchedEffect(needApps) { if (needApps) withContext(Dispatchers.IO) { Debloat.load(ctx) } }
    // Scanning every app is slow, so coming back rescans only when an app was installed, updated or removed
    // meanwhile, or the user went to another screen from here (e.g. App info). Actions here reset apps themselves.
    LaunchedEffect(refresh, needApps) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            Shell.refresh()
            resumed++
            if (!needApps) return@repeatOnLifecycle
            val changed = withContext(Dispatchers.Default) { ctx.packageManager.getChangedPackages(seq) }
            if (apps == null || changed != null || wentOutside) {
                wentOutside = false
                changed?.let { seq = it.sequenceNumber }
                apps = withContext(Dispatchers.Default) { scanner.scanApps() }
            }
        }
    }
    BackHandler(stack.isNotEmpty() || selected.isNotEmpty()) {
        if (selected.isNotEmpty()) selected = emptySet() else stack.removeAt(stack.lastIndex)
    }
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) {
        SettingsScreen("Settings", CHANGELOG, onBack = { settings = false; apps = null; refresh++ }) {
            SettingsSection("Apps", "Sorting and removing system apps") {
                PrefChoice("am_sort", "name", "Sort apps by",
                    listOf("name" to "Name", "updated" to "Last updated", "installed" to "Install date"))
                PrefSwitch("am_keep_data", true, "Keep data when removing system apps",
                    "So a restored system app comes back as it was")
            }
            SettingsSection("Check", "Warnings about sideloaded and old apps") {
                PrefSwitch("sec_sideloaded", true, "Warn about sideloaded apps", "Apps not installed from an app store")
                PrefSwitch("sec_outdated", true, "Warn about outdated apps", "Apps made for old Android versions")
                PrefSwitch("sec_usage_rows", true, "Show screen time and data use")
            }
        }
        return
    }

    val all = apps.orEmpty()
    val sort = SRSettings.string("am_sort", "name")
    val shown = remember(all, filter, tagFilter, query, sort, Debloat.data) { all.filter { it.matches(filter) }
        .filter { tagFilter == null || filter == Filter.User || Debloat.removal(it.packageName) == tagFilter }
        .filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
        .let { l ->
            when (sort) {
                "updated" -> l.sortedByDescending { it.updated }
                "installed" -> l.sortedByDescending { it.installed }
                else -> l
            }
        } }
    val selecting = selected.isNotEmpty() && page == Page.Apps
    val chosen = all.filter { it.packageName in selected }

    /** Runs [action] on every selected app, then reports and rescans. */
    /** Like batch, and says why the first one that failed didn't work, when the system said. */
    fun batchWhy(verb: String, action: suspend (AppInfo) -> Removed) {
        val list = chosen
        selected = emptySet()
        scope.launch {
            var ok = 0
            var why: String? = null
            list.forEachIndexed { i, a ->
                working = "$verb ${i + 1} of ${list.size}: ${a.label}"
                val r = action(a)
                if (r.ok) ok++ else if (why == null) why = r.reason?.let { "${a.label}: $it" }
            }
            working = null
            toast(ctx, (if (ok == list.size) "$verb: done" else "$verb: $ok of ${list.size} worked") + (why?.let { " ($it)" } ?: ""))
            apps = null; refresh++
        }
    }

    fun batch(verb: String, action: suspend (AppInfo) -> Boolean) = batchWhy(verb) { Removed(action(it)) }

    ask?.let { a ->
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(a.title) },
            text = { Text(a.text) },
            confirmButton = { TextButton(onClick = { ask = null; scope.launch { a.run() } }) { Text(a.button, color = RED) } },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            Column {
                if (selecting) TopAppBar(
                    title = { Text("${selected.size} selected") },
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, "Cancel selection") } },
                ) else TopAppBar(
                    title = { Text(page?.title ?: "Settings", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { if (page != null) IconButton(onClick = { stack.removeAt(stack.lastIndex) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        if (page == Page.Apps || page == Page.Check) IconButton(onClick = { apps = null; refresh++ }) { Icon(Icons.Default.Refresh, "Scan again") }
                        if (page == null) IconButton(onClick = { settings = true }) { Icon(Icons.Outlined.Tune, "This app's options") }
                    },
                )
                working?.let {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        bottomBar = {
            if (selecting) BottomAppBar {
                val ready = shell == ShellState.Ready
                BarAction(Icons.Default.SelectAll, "Select all") { selected = shown.map { it.packageName }.toSet() }
                if (filter == Filter.Removed) {
                    BarAction(Icons.Default.Restore, "Restore", ready) { batch("Restore") { restore(it.packageName) } }
                } else {
                    val allOff = chosen.isNotEmpty() && chosen.all { !it.enabled }
                    BarAction(Icons.Default.Block, if (allOff) "Enable" else "Disable", ready) {
                        batch(if (allOff) "Enable" else "Disable") { setEnabled(it.packageName, allOff) }
                    }
                    BarAction(Icons.Default.Stop, "Force stop", ready) { batch("Force stop") { forceStop(it.packageName) } }
                    BarAction(Icons.Default.Delete, "Uninstall") {
                        val sys = chosen.count { it.isSystem }
                        val risky = chosen.filter { it.isSystem && Debloat.removal(it.packageName).let { r -> r == Removal.Unsafe || r == Removal.Expert } }
                        ask = Ask(
                            if (chosen.size == 1) "Uninstall ${chosen[0].label}?" else "Uninstall ${chosen.size} apps?",
                            chosen.joinToString(", ") { it.label } + (if (sys > 0) "\n\nSystem apps are removed for you only and can be restored from \"Removed\"." else "") +
                                (if (!ready) "\n\nWithout Shizuku Android asks for each app, and system apps can't be removed." else "") +
                                (if (risky.isNotEmpty()) "\n\nRisky to remove (Expert or Unsafe): " + risky.joinToString(", ") { it.label } else ""),
                            "Uninstall",
                        ) { batchWhy("Uninstall") { uninstall(ctx, it.packageName, it.isSystem) } }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val list = apps
            val go: (Page) -> Unit = { stack.add(it) }
            val goTo: (String) -> Unit = { t -> target(t)?.let(go) }
            when {
                page == null -> Home(cats, home, { home = it }, resumed, goTo) { go(it.target?.let(::target) ?: Page.Cat(it)) }
                page is Page.Cat -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(page.cat.items, key = { it.title }) { SettingRow(it, resumed, goTo) }
                }
                page == Page.Storage -> StoragePage(scanner)
                page == Page.Battery -> BatteryPage(scanner)
                page == Page.ScreenTime -> UsagePage(scanner, screenTime = true)
                page == Page.Data -> UsagePage(scanner, screenTime = false)
                page == Page.About -> AboutPage()
                list == null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(); Spacer(Modifier.height(12.dp)); Text("Loading apps…")
                }
                page == Page.Apps -> AppsTab(scanner, list, shown, query, { query = it }, filter, { filter = it; selected = emptySet() },
                    tagFilter, { tagFilter = it; selected = emptySet() },
                    selected, { p -> selected = if (p in selected) selected - p else selected + p }, go)
                page == Page.Check -> CheckList(scanner, list, go)
                page is Page.App -> AppPage(scanner, page.pkg, list, ask = { ask = it }) { apps = null; refresh++ }
                page is Page.Perm -> AppList(scanner, list.filter { page.group in it.granted }.sortedBy { it.isSystem }, go) { a ->
                    if (page.group == PermGroup.Location && a.backgroundLocation) "All the time" else if (a.isSystem) "System" else null
                }
                page is Page.Special -> AppList(scanner, list.filter { a -> a.findings.any { it.title == page.title } }, go) { null }
                page == Page.System -> AppList(scanner, list.filter { it.isSystem && !it.uninstalled }, go) { null }
            }
        }
    }
}

/** One labelled button of the selection bar at the bottom. */
@Composable
private fun RowScope.BarAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Column(Modifier.weight(1f).clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = c)
        Text(label, style = MaterialTheme.typography.labelMedium, color = c, maxLines = 1)
    }
}

// --------------------------------------------------------------------------------------- apps tab

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppsTab(
    scanner: Scanner, all: List<AppInfo>, shown: List<AppInfo>, query: String, setQuery: (String) -> Unit,
    filter: Filter, setFilter: (Filter) -> Unit, tagFilter: Removal?, setTag: (Removal?) -> Unit,
    selected: Set<String>, toggle: (String) -> Unit, go: (Page) -> Unit,
) {
    val selecting = selected.isNotEmpty()
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            OutlinedTextField(query, setQuery, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true,
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { setQuery("") }) { Icon(Icons.Default.Close, "Clear") } })
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Filter.entries.forEach { f ->
                    FilterChip(filter == f, { setFilter(f) }, label = { Text("${f.title} ${all.count { it.matches(f) }}") })
                }
            }
        }
        // Removal advice from the debloat list, as tags to filter by.
        if (filter != Filter.User) item {
            val inFilter = all.filter { it.matches(filter) }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(tagFilter == null, { setTag(null) }, label = { Text("All") })
                Removal.entries.forEach { r ->
                    val n = inFilter.count { Debloat.removal(it.packageName) == r }
                    if (n > 0 || tagFilter == r) FilterChip(tagFilter == r, { setTag(if (tagFilter == r) null else r) },
                        label = { Text("${r.title} $n") },
                        leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(r.color)) })
                }
            }
        }
        if (filter != Filter.User) item {
            ShizukuBanner(if (filter == Filter.Removed) "Restoring removed system apps needs Shizuku."
                else "Removing, disabling and stopping system apps needs Shizuku.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (filter == Filter.Removed) item {
            Text("System apps removed for your user. Their files stay on the phone, so you can bring them back.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (shown.isEmpty()) item { Text(if (query.isBlank()) "No apps here." else "No matches.", Modifier.padding(16.dp)) }
        items(shown, key = { it.packageName }) { a ->
            val isSel = a.packageName in selected
            Row(
                Modifier.fillMaxWidth()
                    .background(if (isSel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .combinedClickable(
                        onClick = { if (selecting) toggle(a.packageName) else go(Page.App(a.packageName, a.label)) },
                        onLongClick = { toggle(a.packageName) },
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) Checkbox(isSel, { toggle(a.packageName) }, Modifier.padding(end = 4.dp))
                AppIcon(scanner, a.packageName, 40)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(listOfNotNull(a.version.takeIf { it.isNotBlank() }, a.packageName).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!a.enabled && !a.uninstalled) Tag("Disabled", Color.Gray)
                val r = Debloat.removal(a.packageName)
                if (r != Removal.Unlisted || a.isSystem) Tag(r.title, r.color)
                a.worst?.let { SevDot(it) }
            }
        }
    }
}

// --------------------------------------------------------------------------------------- the one list

@Composable
private fun CheckList(scanner: Scanner, apps: List<AppInfo>, go: (Page) -> Unit) {
    val ctx = LocalContext.current
    val user = apps.filter { !it.isSystem }
    val flagged = user.filter { it.findings.isNotEmpty() }.sortedWith(compareBy({ it.worst?.ordinal ?: 9 }, { it.label.lowercase() }))
    val storage = remember { scanner.storage() }
    val battery = remember { scanner.battery() }
    val usage = remember { scanner.hasUsageAccess() }
    val screen by produceState<Long?>(null) { if (usage) value = withContext(Dispatchers.IO) { runCatching { scanner.screenTimeToday().sumOf { it.value } }.getOrNull() } }
    val data by produceState<Long?>(null) { if (usage) value = withContext(Dispatchers.IO) { runCatching { scanner.dataUsage30d().first }.getOrNull() } }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { ScoreCard(apps) }

        header("Needs a look", "${flagged.size}")
        if (flagged.isEmpty()) item { Text("Nothing risky found.", Modifier.padding(16.dp), color = GREEN, fontWeight = FontWeight.Bold) }
        items(flagged, key = { "f:" + it.packageName }) { a ->
            ListRow({ AppIcon(scanner, a.packageName, 40) }, a.label, a.findings.sortedBy { it.severity.ordinal }.joinToString(" · ") { it.title },
                trailing = { Tag(a.worst!!.label, sevColor(a.worst)) }) { go(Page.App(a.packageName, a.label)) }
        }

        header("Privacy")
        items(PermGroup.entries, key = { "p:" + it.name }) { g ->
            val n = user.count { g in it.granted }
            val sys = apps.count { it.isSystem && g in it.granted }
            ListRow({ Glyph(Icons.Default.Shield, BLUE) }, g.title, "$n apps" + if (sys > 0) " · $sys system apps" else "") { go(Page.Perm(g)) }
        }

        header("Special access")
        items(SPECIAL, key = { "s:$it" }) { t ->
            val n = user.count { a -> a.findings.any { it.title == t } }
            ListRow({ Glyph(Icons.Default.AdminPanelSettings, if (n > 0) AMBER else GREEN) }, t, if (n == 0) "No apps" else "$n app${if (n == 1) "" else "s"}",
                enabled = n > 0) { go(Page.Special(t)) }
        }

        header("Phone")
        val usageRows = SRSettings.bool("sec_usage_rows", true)
        item {
            ListRow({ Glyph(Icons.Default.Storage, BLUE) }, "Storage",
                "${Formatter.formatShortFileSize(ctx, storage.free)} free of ${Formatter.formatShortFileSize(ctx, storage.total)}") { go(Page.Storage) }
        }
        if (battery != null) item {
            ListRow({ Glyph(Icons.Default.BatteryStd, if (battery.level <= 15 || battery.tempC >= 42) RED else GREEN) }, "Battery",
                "${battery.level}% · ${if (battery.charging) "charging" else "on battery"} · ${"%.0f".format(battery.tempC)} °C") { go(Page.Battery) }
        }
        if (usageRows) item {
            ListRow({ Glyph(Icons.Default.Timer, BLUE) }, "Screen time today",
                if (!usage) "Needs usage access" else screen?.let(::duration) ?: "…") { go(Page.ScreenTime) }
        }
        if (usageRows) item {
            ListRow({ Glyph(Icons.Default.DataUsage, BLUE) }, "Data used, last 30 days",
                if (!usage) "Needs usage access" else data?.let { Formatter.formatShortFileSize(ctx, it) } ?: "…") { go(Page.Data) }
        }

        header("All apps", "${user.size}")
        items(user, key = { "a:" + it.packageName }) { a ->
            ListRow({ AppIcon(scanner, a.packageName, 36) }, a.label,
                a.granted.joinToString(", ") { it.title }.ifEmpty { "No sensitive permissions" },
                trailing = { a.worst?.let { SevDot(it) } }) { go(Page.App(a.packageName, a.label)) }
        }
        item {
            ListRow({ Glyph(Icons.Default.AdminPanelSettings, Color.Gray) }, "System apps", "${apps.count { it.isSystem && !it.uninstalled }} apps") { go(Page.System) }
        }
    }
}

@Composable
private fun ScoreCard(apps: List<AppInfo>) {
    val user = apps.filter { !it.isSystem }
    val high = user.count { it.worst == Severity.High }
    val medium = user.count { it.worst == Severity.Medium }
    val score = (100 - high * 20 - medium * 5).coerceIn(0, 100)
    val c = when { high > 0 -> RED; medium > 0 -> AMBER; else -> GREEN }
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(c.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Text("$score", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = c)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(when { high > 0 -> "Needs attention"; medium > 0 -> "Mostly fine"; else -> "Looks good" },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${user.size} apps checked · tap anything for details", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --------------------------------------------------------------------------------------- app details

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppPage(scanner: Scanner, pkg: String, apps: List<AppInfo>, ask: (Ask) -> Unit, changed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shell by Shell.state.collectAsState()
    val ready = shell == ShellState.Ready
    var version by remember { mutableIntStateOf(0) }
    val d by produceState<AppDetails?>(null, version) { value = withContext(Dispatchers.IO) { scanner.details(pkg) } }
    val info = apps.firstOrNull { it.packageName == pkg }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    File(scanner.apkPath(pkg)!!).inputStream().use { i -> ctx.contentResolver.openOutputStream(uri)!!.use { i.copyTo(it) } }
                }.isSuccess
            }
            toast(ctx, if (ok) "APK saved" else "Couldn't save the APK")
        }
    }
    val details = d ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val removed = info?.uninstalled == true
    var showOther by remember { mutableStateOf(false) }
    val runtime = details.perms.filter { it.runtime }
    val other = details.perms.filter { !it.runtime }
    val names = details.perms.map { it.name }.toSet()
    val after: () -> Unit = { version++; changed() }
    fun act(verb: String, action: suspend () -> Boolean) {
        scope.launch { toast(ctx, if (action()) "$verb: done" else "$verb didn't work"); after() }
    }
    val launch = remember(pkg, version) { ctx.packageManager.getLaunchIntentForPackage(pkg) }

    LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(scanner, pkg, 56)
                Spacer(Modifier.width(16.dp))
                SelectionContainer {
                    Column {
                        Text(details.label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!ready) ShizukuBanner("Connect Shizuku to uninstall without prompts, disable, stop, clear data and change permissions.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (removed) {
                    Button(onClick = { act("Restore") { restore(pkg) } }, enabled = ready) { Text("Restore") }
                } else {
                    if (launch != null && details.enabled) Button(onClick = { open(ctx, launch) }) { Text("Open") }
                    OutlinedButton(onClick = { appSettings(ctx, pkg) }) { Text("App info") }
                    OutlinedButton(onClick = { act("Force stop") { forceStop(pkg) } }, enabled = ready) { Text("Force stop") }
                    OutlinedButton(onClick = { act(if (details.enabled) "Disable" else "Enable") { setEnabled(pkg, !details.enabled) } },
                        enabled = ready) { Text(if (details.enabled) "Disable" else "Enable") }
                    OutlinedButton(onClick = {
                        ask(Ask("Clear data of ${details.label}?", "Deletes all its files, settings and accounts. This can't be undone.", "Clear data") {
                            toast(ctx, if (clearData(pkg)) "Data cleared" else "Couldn't clear data"); after()
                        })
                    }, enabled = ready) { Text("Clear data") }
                    OutlinedButton(onClick = { export.launch("${details.label}-${details.version.substringBefore(' ')}.apk".replace(' ', '_')) }) {
                        Text("Export APK")
                    }
                    if (!details.isSystem || ready) OutlinedButton(onClick = {
                        val r = Debloat.removal(pkg)
                        ask(Ask("Uninstall ${details.label}?",
                            (if (details.isSystem) "System apps are removed for you only and can be restored from \"Removed\" in the app list."
                            else "The app and its data are deleted.") +
                                (if (details.isSystem && (r == Removal.Unsafe || r == Removal.Expert)) "\n\n${r.title}: ${r.advice}" else ""), "Uninstall") {
                            val r = uninstall(ctx, pkg, details.isSystem)
                            if (ready) toast(ctx, if (r.ok) "Uninstalled" else "Couldn't uninstall" + (r.reason?.let { ": $it" } ?: "")); after()
                        })
                    }) { Text("Uninstall", color = RED) }
                }
            }
        }
        val deb = Debloat.data[pkg]
        if (deb != null || details.isSystem) {
            header("Removal")
            item {
                val r = deb?.removal ?: Removal.Unlisted
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag(r.title, r.color)
                        if (deb != null) Text(deb.list, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(r.advice, Modifier.padding(top = 6.dp), fontWeight = FontWeight.Medium)
                    if (deb != null && deb.description.isNotBlank()) SelectionContainer {
                        Text(deb.description, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (deb != null && deb.neededBy.isNotEmpty()) Text("Needed by: " + deb.neededBy.joinToString(", "),
                        Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
                    if (deb != null && deb.dependsOn.isNotEmpty()) Text("Needs: " + deb.dependsOn.joinToString(", "),
                        Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall)
                    if (deb != null) Text("From the Universal Android Debloater list", Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (info != null && info.findings.isNotEmpty()) {
            header("Findings")
            items(info.findings.sortedBy { it.severity.ordinal }) { f ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(sevColor(f.severity)))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(f.title, fontWeight = FontWeight.Medium)
                        Text(f.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        header("Details")
        item {
            val size by produceState<Long?>(null, pkg, version) { value = withContext(Dispatchers.IO) { scanner.apkSize(pkg) } }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Fact("Version", details.version)
                size?.takeIf { it > 0 }?.let { Fact("App size", Formatter.formatShortFileSize(ctx, it)) }
                Fact("Installed from", details.installer)
                Fact("Installed", date(ctx, details.installed))
                Fact("Last updated", date(ctx, details.updated))
                Fact("Made for Android", "API ${details.targetSdk}")
                Fact("Type", if (details.isSystem) "System app" else "User app")
                Fact("State", when { removed -> "Removed for you"; details.enabled -> "Enabled"; else -> "Disabled" })
                Fact("User id", details.uid.toString())
            }
        }
        if (removed) return@LazyColumn
        header("Controls")
        if (!ready) item { Text("Connect Shizuku to change these here.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { OpToggle(pkg, "RUN_ANY_IN_BACKGROUND", "Run in background", "Off stops it running when you're not using it.", ready, defaultOn = true, offMode = "ignore", after) }
        if ("android.permission.SYSTEM_ALERT_WINDOW" in names) item { OpToggle(pkg, "SYSTEM_ALERT_WINDOW", "Draw over other apps", null, ready, defaultOn = false, offMode = "deny", after) }
        if ("android.permission.REQUEST_INSTALL_PACKAGES" in names) item { OpToggle(pkg, "REQUEST_INSTALL_PACKAGES", "Install other apps", null, ready, defaultOn = false, offMode = "deny", after) }
        if ("android.permission.WRITE_SETTINGS" in names) item { OpToggle(pkg, "WRITE_SETTINGS", "Change system settings", null, ready, defaultOn = false, offMode = "deny", after) }
        if ("android.permission.MANAGE_EXTERNAL_STORAGE" in names) item { OpToggle(pkg, "MANAGE_EXTERNAL_STORAGE", "Access all files", null, ready, defaultOn = false, offMode = "deny", after) }
        if ("android.permission.PACKAGE_USAGE_STATS" in names) item { OpToggle(pkg, "GET_USAGE_STATS", "Usage access", null, ready, defaultOn = false, offMode = "deny", after) }

        header("Permissions", "${runtime.count { it.granted }} of ${runtime.size} allowed")
        if (runtime.isEmpty()) item { Text("No permissions that need your approval.", Modifier.padding(horizontal = 16.dp)) }
        items(runtime, key = { "r:" + it.name }) { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.label)
                    Text(p.name.removePrefix("android.permission."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = p.granted, enabled = ready, onCheckedChange = { on ->
                    scope.launch { Shell.run("pm ${if (on) "grant" else "revoke"} --user ${Shell.userId} ${Shell.q(pkg)} ${Shell.q(p.name)}"); after() }
                })
            }
        }
        if (other.isNotEmpty()) {
            item {
                TextButton(onClick = { showOther = !showOther }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(if (showOther) "Hide other permissions" else "Show ${other.size} other permissions")
                }
            }
            if (showOther) items(other, key = { "o:" + it.name }) { p ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(p.label)
                    Text(p.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** An app-op switch, read with `appops get` and written with `appops set`. */
@Composable
private fun OpToggle(pkg: String, op: String, title: String, desc: String?, ready: Boolean, defaultOn: Boolean, offMode: String, after: () -> Unit) {
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(ready) {
        if (ready) on = Shell.out("appops get ${Shell.q(pkg)} $op")?.let { out ->
            val mode = out.lines().firstOrNull { it.startsWith("$op:") }?.substringAfter(":")?.trim()?.substringBefore(';')?.trim()
            when (mode) { null, "default" -> defaultOn; "allow", "foreground" -> true; else -> false }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            desc?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = on ?: defaultOn, enabled = ready && on != null, onCheckedChange = { v ->
            on = v
            scope.launch { Shell.run("appops set ${Shell.q(pkg)} $op ${if (v) "allow" else offMode}"); after() }
        })
    }
}

@Composable
private fun Fact(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        // The name keeps its room; a long value (a build number) wraps on the right instead of pushing it out.
        Text(name, Modifier.padding(end = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

private fun date(ctx: Context, ms: Long) = if (ms <= 0) "–" else DateFormat.getMediumDateFormat(ctx).format(ms)

// --------------------------------------------------------------------------------------- other pages

@Composable
private fun AppList(scanner: Scanner, apps: List<AppInfo>, go: (Page) -> Unit, note: (AppInfo) -> String?) {
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        if (apps.isEmpty()) item { Text("No apps.", Modifier.padding(16.dp)) }
        items(apps, key = { it.packageName }) { a ->
            ListRow({ AppIcon(scanner, a.packageName, 36) }, a.label, a.packageName,
                trailing = { note(a)?.let { Tag(it, if (it == "All the time") AMBER else Color.Gray) } }) { go(Page.App(a.packageName, a.label)) }
        }
    }
}

@Composable
private fun StoragePage(scanner: Scanner) {
    val ctx = LocalContext.current
    val s = remember { scanner.storage() }
    val used = s.total - s.free
    val cleaner = remember { ctx.packageManager.getLaunchIntentForPackage("org.sysreplace.cleaner") }
    Column(Modifier.padding(16.dp)) {
        Text("${Formatter.formatShortFileSize(ctx, s.free)} free", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(progress = { used.toFloat() / s.total }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
        Fact("Used", Formatter.formatShortFileSize(ctx, used))
        Fact("Total", Formatter.formatShortFileSize(ctx, s.total))
        Spacer(Modifier.height(16.dp))
        if (cleaner != null) Button(onClick = { open(ctx, cleaner) }, modifier = Modifier.fillMaxWidth()) { Text("Open Cleaner") }
        OutlinedButton(onClick = { open(ctx, Intent(StorageManager.ACTION_MANAGE_STORAGE), Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()) { Text("Android storage settings") }
    }
}

@Composable
private fun BatteryPage(scanner: Scanner) {
    val ctx = LocalContext.current
    val b = remember { scanner.battery() }
    Column(Modifier.padding(16.dp)) {
        if (b == null) { Text("Battery information is not available."); return@Column }
        Text("${b.level}%", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
            color = if (b.level <= 15) RED else MaterialTheme.colorScheme.onSurface)
        LinearProgressIndicator(progress = { b.level / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
        Fact("Status", if (b.charging) "Charging" else "On battery")
        Fact("Temperature", "%.1f °C".format(b.tempC))
        Fact("Voltage", "${b.voltage} mV")
        Fact("Health", b.health)
        if (b.tempC >= 42) Text("The battery is hot. Let the phone cool down.", color = RED, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = { open(ctx, Intent(Intent.ACTION_POWER_USAGE_SUMMARY), Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) },
            modifier = Modifier.fillMaxWidth()) { Text("Battery usage per app") }
    }
}

@Composable
private fun UsagePage(scanner: Scanner, screenTime: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(scanner.hasUsageAccess()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = scanner.hasUsageAccess() } }
    if (!granted) {
        Column(Modifier.padding(16.dp)) {
            Text("Allow \"Usage access\" to see screen time and data use per app. It stays on your phone.")
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                if (Shell.ready) scope.launch { Shell.run("appops set ${ctx.packageName} GET_USAGE_STATS allow"); granted = scanner.hasUsageAccess() }
                else open(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }) { Text("Allow usage access") }
        }
        return
    }
    val rows by produceState<List<UsageRow>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching { if (screenTime) scanner.screenTimeToday() else scanner.dataUsage30d().second }.getOrDefault(emptyList())
        }
    }
    val list = rows ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    val max = list.maxOfOrNull { it.value } ?: 1L
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        if (list.isEmpty()) item { Text("Nothing yet.", Modifier.padding(16.dp)) }
        items(list, key = { it.packageName }) { r ->
            Row(Modifier.fillMaxWidth().clickable { if (!r.packageName.startsWith("uid:")) appSettings(ctx, r.packageName) }
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(scanner, r.packageName, 32)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(r.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (screenTime) duration(r.value) else Formatter.formatShortFileSize(ctx, r.value), fontWeight = FontWeight.Medium)
                    }
                    LinearProgressIndicator(progress = { r.value.toFloat() / max }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        }
    }
}

private fun duration(ms: Long): String {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

// --------------------------------------------------------------------------------------- building blocks

private fun LazyListScope.header(title: String, extra: String? = null) = item(key = "h:$title") {
    Column {
        HorizontalDivider(Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (extra != null) Text(extra, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ListRow(
    leading: @Composable () -> Unit, title: String, subtitle: String?, enabled: Boolean = true,
    trailing: @Composable () -> Unit = {}, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        leading()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
        if (enabled) Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Glyph(icon: ImageVector, color: Color) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SevDot(s: Severity) {
    Box(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(sevColor(s)))
}

/** App icons at 96 px, about 36 KB each: room for the whole list on most phones. */
private val ICONS = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(400)

@Composable
private fun AppIcon(scanner: Scanner, pkg: String, sizeDp: Int) {
    // Kept in memory, so scrolling back up doesn't load and draw the icons again.
    val bmp by produceState(ICONS.get(pkg), pkg) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching { scanner.icon(pkg)?.toBitmap(96, 96)?.asImageBitmap() }.getOrNull()?.also { ICONS.put(pkg, it) }
        }
    }
    val m = Modifier.size(sizeDp.dp).clip(RoundedCornerShape((sizeDp / 5).dp))
    bmp?.let { Image(it, null, m) } ?: Box(m.background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
private fun Tag(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(4.dp), color = color.copy(alpha = 0.12f), contentColor = color, modifier = Modifier.padding(end = 4.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

// --------------------------------------------------------------------------------------- home

/** The categories, a search over every setting, and the two kinds of access that let this app change more. */
@Composable
private fun Home(cats: List<Category>, query: String, setQuery: (String) -> Unit, resumed: Int, goTo: (String) -> Unit, open: (Category) -> Unit) {
    val ctx = LocalContext.current
    val shell by Shell.state.collectAsState()
    val canWrite = remember(resumed) { Settings.System.canWrite(ctx) }
    val q = query.trim()
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            OutlinedTextField(query, setQuery, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                placeholder = { Text("Search settings") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true,
                shape = RoundedCornerShape(28.dp),
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { setQuery("") }) { Icon(Icons.Default.Close, "Clear") } })
        }
        if (q.isNotEmpty()) {
            var any = false
            for (c in cats) {
                val hits = c.items.filter { it.title.contains(q, true) || it.desc?.contains(q, true) == true }
                val catHit = c.title.contains(q, true)
                if (hits.isEmpty() && !catHit) continue
                any = true
                item(key = "h:${c.title}") {
                    Text(c.title, Modifier.clickable { open(c) }.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                items(hits, key = { "${c.title}:${it.title}" }) { SettingRow(it, resumed, goTo) }
            }
            if (!any) item { Text("No settings match.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            return@LazyColumn
        }
        if (shell != ShellState.Ready) item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!canWrite) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 2.dp)) {
                        Text("Change brightness, timeout and sounds here", fontWeight = FontWeight.Bold)
                        Text("Allow \"Modify system settings\" once. Everything else opens Android's own page, or works with Shizuku.",
                            style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            open(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                        }, Modifier.align(Alignment.End)) { Text("Allow") }
                    }
                }
                ShizukuBanner("With Shizuku this app changes Wi-Fi, mobile data, dark theme, default apps and more right here, and manages system apps.")
            }
        }
        items(cats, key = { it.title }) { c -> CategoryRow(c) { open(c) } }
    }
}

// --------------------------------------------------------------------------------------- about

@Composable
private fun AboutPage() {
    val ctx = LocalContext.current
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val mem = remember { android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) } }
    val stat = remember { android.os.StatFs(android.os.Environment.getDataDirectory().path) }
    val dm = ctx.resources.displayMetrics
    val up = android.os.SystemClock.elapsedRealtime() / 60_000
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Fact("Android version", Build.VERSION.RELEASE)
        if (Build.VERSION.SDK_INT >= 23) Fact("Security update", Build.VERSION.SECURITY_PATCH)
        Fact("Build", Build.DISPLAY)
        Fact("Device", Build.DEVICE)
        if (Build.VERSION.SDK_INT >= 31) Fact("Processor", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        Fact("Memory (RAM)", Formatter.formatShortFileSize(ctx, mem.totalMem))
        Fact("Storage", "${Formatter.formatShortFileSize(ctx, stat.availableBytes)} free of ${Formatter.formatShortFileSize(ctx, stat.totalBytes)}")
        Fact("Screen", "${dm.widthPixels} × ${dm.heightPixels}, ${dm.densityDpi} dpi")
        Fact("Kernel", System.getProperty("os.version") ?: "–")
        Fact("Up for", if (up >= 1440) "${up / 1440} d ${up % 1440 / 60} h" else "${up / 60} h ${up % 60} min")
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = { open(ctx, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("Android's About phone") }
    }
}
