package org.sysreplace.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** How safe it is to remove a preinstalled app, as rated by the Universal Android Debloater list. */
enum class Removal(val title: String, val color: Color, val advice: String) {
    Recommended("Recommended", Color(0xFF388E3C), "Safe to remove. Nothing important breaks."),
    Advanced("Advanced", Color(0xFF1976D2), "Can be removed, but some features may stop working."),
    Expert("Expert", Color(0xFFF57C00), "Remove only if you know what it does. Important features may break."),
    Unsafe("Unsafe", Color(0xFFD32F2F), "Don't remove: the phone may stop working properly or not start."),
    Unlisted("Unlisted", Color.Gray, "Not in the list, so nothing is known about removing it."),
}

/** Which list an app comes from. */
private val LISTS = mapOf('O' to "Phone maker", 'M' to "Other", 'A' to "Android (AOSP)", 'C' to "Mobile carrier", 'G' to "Google")

class DebloatInfo(val removal: Removal, val list: String, val description: String, val dependsOn: List<String>, val neededBy: List<String>)

/** The bundled list (assets/debloat.tsv), read once in the background. Nothing is downloaded. */
object Debloat {
    var data by mutableStateOf<Map<String, DebloatInfo>>(emptyMap())
        private set

    // Synchronized: a second caller waits for the first read instead of parsing the file again.
    @Synchronized
    fun load(ctx: Context) {
        if (data.isNotEmpty()) return
        val map = HashMap<String, DebloatInfo>(6000)
        runCatching {
            ctx.assets.open("debloat.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.startsWith('#')) continue
                    val f = line.split('\t', limit = 6)
                    if (f.size < 6) continue
                    val removal = when (f[1]) { "A" -> Removal.Advanced; "E" -> Removal.Expert; "U" -> Removal.Unsafe; else -> Removal.Recommended }
                    map[f[0]] = DebloatInfo(removal, LISTS[f[2].firstOrNull()] ?: "Other", f[5].replace("\\n", "\n"),
                        f[3].split(',').filter { it.isNotEmpty() }, f[4].split(',').filter { it.isNotEmpty() })
                }
            }
        }
        data = map
    }

    fun removal(pkg: String) = data[pkg]?.removal ?: Removal.Unlisted
}
