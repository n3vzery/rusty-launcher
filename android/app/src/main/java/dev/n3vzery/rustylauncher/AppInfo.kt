package dev.n3vzery.rustylauncher

import android.graphics.drawable.Drawable

/** One launchable app as the shell knows it. */
data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: Drawable?,
) {
    /** Stable identity for usage stats and de-duplication. */
    val key: String get() = "$packageName/$activityName"
}
