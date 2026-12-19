package dev.n3vzery.rustylauncher

/** One launchable app as the shell knows it. Icons load lazily through
 * [IconLoader], never during the app list scan. */
data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
) {
    /** Label shown in the UI: custom name when set, else [label]. */
    var displayLabel: String = label

    /**
     * Stable identity for state and usage: profile, package, activity.
     * The profile segment is always 0 until work profiles land, so
     * stored state survives that change.
     */
    val key: String get() = "0|$packageName|$activityName"
}
