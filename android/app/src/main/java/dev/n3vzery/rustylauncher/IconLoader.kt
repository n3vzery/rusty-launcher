package dev.n3vzery.rustylauncher

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.Executors

/**
 * Asynchronous icon loading with a bounded in-memory cache. Icon
 * decoding never happens on the main thread: a placeholder shows
 * first, the real icon posts back when ready, and recycled views are
 * guarded by a key tag so a slow icon never lands in the wrong cell.
 */
object IconLoader {

    private val executor = Executors.newFixedThreadPool(3)
    private val cache = LruCache<String, Drawable>(160)
    private val placeholder = ColorDrawable(Color.argb(60, 255, 255, 255))

    fun load(context: Context, app: AppInfo, target: ImageView) {
        val cached = cache.get(app.key)
        if (cached != null) {
            target.tag = app.key
            target.setImageDrawable(cached)
            return
        }
        target.tag = app.key
        target.setImageDrawable(placeholder)
        val appContext = context.applicationContext
        executor.execute {
            val drawable = try {
                appContext.packageManager.getActivityIcon(
                    ComponentName(app.packageName, app.activityName),
                )
            } catch (error: Exception) {
                try {
                    appContext.packageManager.getApplicationIcon(app.packageName)
                } catch (ignored: Exception) {
                    null
                }
            }
            if (drawable != null) {
                cache.put(app.key, drawable)
                target.post {
                    if (target.tag == app.key) {
                        target.setImageDrawable(drawable)
                    }
                }
            }
        }
    }
}
