package dev.n3vzery.rustylauncher

import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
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
 *
 * When an icon pack is configured, mapped components load their
 * drawable from the pack package and everything else falls back to
 * the system icon. The mapping itself is parsed in the Rust core.
 */
object IconLoader {

    private val executor = Executors.newFixedThreadPool(3)
    private val cache = LruCache<String, Drawable>(160)
    private val placeholder = ColorDrawable(Color.argb(60, 255, 255, 255))

    @Volatile
    private var packPackage: String = ""

    @Volatile
    private var packMapping: Map<String, String> = emptyMap()

    @Volatile
    private var packResources: Resources? = null

    /**
     * Point the loader at a pack (empty package means system icons).
     * Returns true when the pack changed and visible icons should
     * refresh. Safe to call from a background thread.
     */
    fun configure(context: Context, pack: String, mapping: Map<String, String>): Boolean {
        if (pack == packPackage && mapping == packMapping) return false
        packPackage = pack
        packMapping = mapping
        packResources = if (pack.isEmpty()) {
            null
        } else {
            try {
                context.createPackageContext(pack, 0).resources
            } catch (error: Exception) {
                null
            }
        }
        cache.evictAll()
        return true
    }

    fun load(context: Context, app: AppInfo, target: ImageView) {
        val cacheKey = "$packPackage|${app.key}"
        val cached = cache.get(cacheKey)
        if (cached != null) {
            target.tag = cacheKey
            target.setImageDrawable(cached)
            return
        }
        target.tag = cacheKey
        target.setImageDrawable(placeholder)
        val appContext = context.applicationContext
        executor.execute {
            val drawable = loadFromPack(app) ?: loadSystemIcon(appContext, app)
            if (drawable != null) {
                cache.put(cacheKey, drawable)
                target.post {
                    if (target.tag == cacheKey) {
                        target.setImageDrawable(drawable)
                    }
                }
            }
        }
    }

    private fun loadFromPack(app: AppInfo): Drawable? {
        val resources = packResources ?: return null
        val drawableName = packMapping["${app.packageName}/${app.activityName}"]
            ?: packMapping[app.packageName]
            ?: return null
        val id = resources.getIdentifier(drawableName, "drawable", packPackage)
        if (id == 0) return null
        return try {
            resources.getDrawable(id, null)
        } catch (error: Exception) {
            null
        }
    }

    private fun loadSystemIcon(context: Context, app: AppInfo): Drawable? {
        return try {
            context.packageManager.getActivityIcon(
                ComponentName(app.packageName, app.activityName),
            )
        } catch (error: Exception) {
            try {
                context.packageManager.getApplicationIcon(app.packageName)
            } catch (ignored: Exception) {
                null
            }
        }
    }
}
