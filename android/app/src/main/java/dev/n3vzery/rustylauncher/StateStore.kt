package dev.n3vzery.rustylauncher

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistence for launcher state. The state model, defaults and
 * serialization format live in the Rust core; this class only stores
 * the opaque string the core produces and caches the slices the UI
 * reads, refreshed through coarse core queries after every change.
 */
class StateStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var raw: String = prefs.getString(KEY_STATE, "") ?: ""

    var favorites: List<String> = emptyList()
        private set
    var dock: List<String> = List(DOCK_SLOTS) { "" }
        private set
    var hidden: Set<String> = emptySet()
        private set
    var tags: List<Pair<String, Int>> = emptyList()
        private set
    var assignments: Map<String, List<String>> = emptyMap()
        private set
    var customNames: Map<String, String> = emptyMap()
        private set
    var settings: Map<String, String> = FALLBACK_SETTINGS
        private set
    var widgets: List<WidgetRecord> = emptyList()
        private set

    init {
        if (raw.isEmpty()) {
            // Materialize defaults from the core on first run.
            op("init")
        } else {
            refresh()
        }
    }

    /** Re-read from disk, for example after the settings screen. */
    fun reload() {
        raw = prefs.getString(KEY_STATE, "") ?: ""
        refresh()
    }

    fun op(op: String, arg1: String = "", arg2: String = "") {
        val updated = NativeCore.stateOp(raw, op, arg1, arg2) ?: return
        raw = updated
        prefs.edit().putString(KEY_STATE, raw).apply()
        refresh()
    }

    fun setting(key: String): String =
        settings[key] ?: FALLBACK_SETTINGS[key] ?: ""

    fun settingInt(key: String): Int = setting(key).toIntOrNull() ?: 0

    fun settingBool(key: String): Boolean = setting(key) == "1"

    private fun refresh() {
        favorites = lines("favorites").map { unescape(it) }
        val dockLines = lines("dock").map { unescape(it) }
        dock = List(DOCK_SLOTS) { dockLines.getOrElse(it) { "" } }
        hidden = lines("hidden").map { unescape(it) }.toSet()
        tags = lines("tags").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size == 2) unescape(parts[0]) to (parts[1].toIntOrNull() ?: 0) else null
        }
        assignments = lines("assignments").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size == 2) unescape(parts[0]) to unescape(parts[1]) else null
        }.groupBy({ it.first }, { it.second })
        customNames = lines("names").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size == 2) unescape(parts[0]) to unescape(parts[1]) else null
        }.toMap()
        val queried = lines("settings").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size == 2) unescape(parts[0]) to unescape(parts[1]) else null
        }.toMap()
        if (queried.isNotEmpty()) {
            settings = queried
        }
        widgets = lines("widgets").mapNotNull { line ->
            val parts = line.split("\t")
            val id = parts.getOrNull(0)?.toIntOrNull()
            if (parts.size == 3 && id != null) {
                WidgetRecord(id, unescape(parts[1]), parts[2].toIntOrNull() ?: 160)
            } else {
                null
            }
        }
    }

    private fun lines(what: String): List<String> {
        val text = NativeCore.stateQuery(raw, what) ?: return emptyList()
        return text.split("\n").filter { it.isNotEmpty() }
    }

    /** Inverse of the core format escaping, for display fields. */
    private fun unescape(field: String): String {
        if (!field.contains('\\')) return field
        val out = StringBuilder(field.length)
        var i = 0
        while (i < field.length) {
            val c = field[i]
            if (c == '\\' && i + 1 < field.length) {
                when (field[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    else -> out.append(field[i + 1])
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    companion object {
        const val PREFS = "rusty_launcher"
        const val KEY_STATE = "state_v1"
        const val KEY_WALLPAPER_URI = "wallpaper_uri"
        const val DOCK_SLOTS = 4

        // Only used when the Rust library cannot load at all; the
        // real defaults live in the core.
        private val FALLBACK_SETTINGS = mapOf(
            "dock_enabled" to "1",
            "columns" to "4",
            "icon_size" to "56",
            "show_labels" to "1",
            "scrim" to "35",
            "favorites_rows" to "2",
            "icon_pack" to "",
            "badges_enabled" to "0",
            "language" to "en",
            "clock_seconds" to "1",
        )
    }
}
