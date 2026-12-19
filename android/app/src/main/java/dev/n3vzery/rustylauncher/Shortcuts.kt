package dev.n3vzery.rustylauncher

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process

/** One published app shortcut, flattened for search and menus. */
data class ShortcutEntry(
    val key: String,
    val packageName: String,
    val shortcutId: String,
    val label: String,
    val longLabel: String,
    val appLabel: String,
    val rank: Int,
)

/**
 * App shortcuts through LauncherApps. This object only enumerates
 * and fires platform shortcuts; matching and ranking of shortcut
 * labels for a query live in the Rust core.
 *
 * Shortcut access needs the launcher to hold the home role. When it
 * does not, or a package misbehaves, loading returns what it could
 * get instead of failing the home screen.
 */
object Shortcuts {

    private const val MAX_PER_APP = 12

    /** Blocking enumeration; call off the main thread. */
    fun load(context: Context, apps: List<AppInfo>): List<ShortcutEntry> {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
            ?: return emptyList()
        val allowed = try {
            launcherApps.hasShortcutHostPermission()
        } catch (error: Exception) {
            false
        }
        if (!allowed) return emptyList()

        val user = Process.myUserHandle()
        val appLabelByPackage = apps.associate { it.packageName to it.displayLabel }
        val out = ArrayList<ShortcutEntry>()
        for (packageName in appLabelByPackage.keys) {
            val query = LauncherApps.ShortcutQuery()
                .setPackage(packageName)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
                )
            val shortcuts = try {
                launcherApps.getShortcuts(query, user) ?: emptyList()
            } catch (error: Exception) {
                emptyList()
            }
            shortcuts
                .filter { it.isEnabled }
                .sortedBy { it.rank }
                .take(MAX_PER_APP)
                .forEach { info ->
                    val label = info.shortLabel?.toString()?.trim().orEmpty()
                    if (label.isEmpty()) return@forEach
                    out.add(
                        ShortcutEntry(
                            key = "${info.`package`}|${info.id}",
                            packageName = info.`package`,
                            shortcutId = info.id,
                            label = label,
                            longLabel = info.longLabel?.toString()?.trim().orEmpty(),
                            appLabel = appLabelByPackage[packageName] ?: packageName,
                            rank = info.rank,
                        ),
                    )
                }
        }
        return out
    }

    /** Serialize for the Rust ranking call, one shortcut per line. */
    fun toBlock(entries: List<ShortcutEntry>): String =
        entries.joinToString("\n") { entry ->
            listOf(
                entry.key,
                clean(entry.label),
                clean(entry.longLabel),
                clean(entry.appLabel),
                entry.rank.toString(),
            ).joinToString("\t")
        }

    fun start(context: Context, entry: ShortcutEntry): Boolean {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
            ?: return false
        return try {
            launcherApps.startShortcut(
                entry.packageName,
                entry.shortcutId,
                null,
                null,
                Process.myUserHandle(),
            )
            true
        } catch (error: Exception) {
            false
        }
    }

    private fun clean(text: String): String =
        text.replace('\t', ' ').replace('\n', ' ')
}
