package dev.n3vzery.rustylauncher

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Notification badges, opt-in only. The system binds this service
 * after the user grants notification access in system settings and
 * turns badges on in launcher settings. It only counts active
 * notifications per package; content is never read beyond the
 * package name and flags, never stored, and never leaves the
 * device. Counting itself lives in the Rust core.
 */
class BadgeListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        publish()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        publish()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        publish()
    }

    override fun onListenerDisconnected() {
        counts = emptyMap()
        listener?.invoke(counts)
        super.onListenerDisconnected()
    }

    private fun publish() {
        val enabled = try {
            StateStore(this).settingBool("badges_enabled")
        } catch (error: Exception) {
            false
        }
        if (!enabled) {
            counts = emptyMap()
            listener?.invoke(counts)
            return
        }
        val active = try {
            activeNotifications ?: emptyArray()
        } catch (error: Exception) {
            emptyArray()
        }
        val block = active.joinToString("\n") { sbn ->
            val summary =
                if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) 1 else 0
            "${sbn.packageName}\t$summary"
        }
        val reduced = NativeCore.badgeCounts(block, packageName)
        counts = if (reduced != null) {
            reduced.split("\n")
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val parts = line.split("\t")
                    val count = parts.getOrNull(1)?.toIntOrNull()
                    if (parts.size == 2 && count != null) parts[0] to count else null
                }
                .toMap()
        } else {
            // Rust library missing: plain count, summaries excluded.
            active
                .filter {
                    it.packageName != packageName &&
                        it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
                }
                .groupingBy { it.packageName }
                .eachCount()
        }
        listener?.invoke(counts)
    }

    companion object {
        /** Latest counts per package, read by the home screen. */
        @Volatile
        var counts: Map<String, Int> = emptyMap()
            private set

        /** Home screen callback, set while it is alive. */
        @Volatile
        var listener: ((Map<String, Int>) -> Unit)? = null
    }
}
