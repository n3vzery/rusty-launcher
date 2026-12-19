package dev.n3vzery.rustylauncher

import android.content.Context
import android.content.Intent
import org.xmlpull.v1.XmlPullParser

/** One installed icon pack as settings shows it. */
data class IconPackInfo(
    val label: String,
    val packageName: String,
)

/**
 * Icon pack discovery and mapping loading. Packs publish theme
 * intent filters and a mapping file that pairs app components with
 * drawable names inside the pack package. This object only finds
 * packs and reads their mapping source; parsing, cleaning and
 * deduplication of the mapping live in the Rust core.
 */
object IconPacks {

    // De-facto standard theme actions packs declare in their
    // manifests. Querying several covers old and new packs.
    private val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.gau.go.launcherex.theme",
        "com.dlto.atom.launcher.THEME",
        "com.teslacoilsw.launcher.THEME",
        "org.adw.launcher.icons.ACTION_PICK_ICON",
    )

    fun discover(context: Context): List<IconPackInfo> {
        val found = LinkedHashMap<String, IconPackInfo>()
        for (action in THEME_ACTIONS) {
            val intent = Intent(action)
            @Suppress("DEPRECATION")
            val resolved = try {
                context.packageManager.queryIntentActivities(intent, 0)
            } catch (error: Exception) {
                emptyList()
            }
            for (info in resolved) {
                val packageName = info.activityInfo.packageName
                if (packageName == context.packageName) continue
                if (packageName !in found) {
                    found[packageName] = IconPackInfo(
                        label = info.loadLabel(context.packageManager).toString(),
                        packageName = packageName,
                    )
                }
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    /**
     * Load the component to drawable mapping for [packPackage].
     * Blocking package IO; call off the main thread. Returns an
     * empty map when the pack has no readable mapping, which the
     * icon loader treats as system icons everywhere.
     */
    fun loadMapping(context: Context, packPackage: String): Map<String, String> {
        if (packPackage.isEmpty()) return emptyMap()
        val source = readMappingSource(context, packPackage) ?: return emptyMap()
        val parsed = NativeCore.appfilter(source)
        if (parsed != null) {
            return parsed.split("\n")
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val parts = line.split("\t")
                    if (parts.size == 2) parts[0] to parts[1] else null
                }
                .toMap()
        }
        return fallbackParse(source)
    }

    /**
     * Mapping source in one of two shapes the core accepts: raw XML
     * text from a pack asset, or tab-separated component/drawable
     * pairs walked out of a compiled XML resource.
     */
    private fun readMappingSource(context: Context, packPackage: String): String? {
        val packContext = try {
            context.createPackageContext(packPackage, 0)
        } catch (error: Exception) {
            return null
        }
        // Asset form first: raw XML text goes to the core parser.
        try {
            packContext.assets.open("appfilter.xml").use { stream ->
                return stream.readBytes().toString(Charsets.UTF_8)
            }
        } catch (ignored: Exception) {
            // Not an asset pack; try compiled resources below.
        }
        val resources = packContext.resources
        val xmlId = resources.getIdentifier("appfilter", "xml", packPackage)
        if (xmlId != 0) {
            try {
                val parser = resources.getXml(xmlId)
                val pairs = StringBuilder()
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "item") {
                        val component = parser.getAttributeValue(null, "component")
                        val drawable = parser.getAttributeValue(null, "drawable")
                        if (component != null && drawable != null) {
                            pairs.append(component).append('\t').append(drawable).append('\n')
                        }
                    }
                    event = parser.next()
                }
                if (pairs.isNotEmpty()) return pairs.toString()
            } catch (ignored: Exception) {
                // Fall through to the raw resource form.
            }
        }
        val rawId = resources.getIdentifier("appfilter", "raw", packPackage)
        if (rawId != 0) {
            try {
                resources.openRawResource(rawId).use { stream ->
                    return stream.readBytes().toString(Charsets.UTF_8)
                }
            } catch (ignored: Exception) {
                return null
            }
        }
        return null
    }

    /** Minimal pair parsing, only when the Rust library is missing. */
    private fun fallbackParse(source: String): Map<String, String> {
        if (source.contains('<')) return emptyMap()
        return source.split("\n")
            .mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size != 2) return@mapNotNull null
                val component = parts[0].trim()
                    .removePrefix("ComponentInfo{")
                    .removeSuffix("}")
                if (component.isEmpty() || parts[1].isBlank()) {
                    null
                } else {
                    component to parts[1].trim()
                }
            }
            .toMap()
    }
}
