package dev.n3vzery.rustylauncher

/**
 * Bridge to the Rust search core (crates/jni in the repo root).
 *
 * Loading is best-effort: if the native library is missing or fails to
 * load, [available] stays false and the shell uses its Kotlin fallback
 * search. A home screen must never crash because of a search library.
 */
object NativeCore {

    val available: Boolean = try {
        System.loadLibrary("rusty_launcher_jni")
        true
    } catch (error: UnsatisfiedLinkError) {
        false
    } catch (error: SecurityException) {
        false
    }

    /** Version string from Rust, or null when the library did not load. */
    fun version(): String? {
        if (!available) return null
        return try {
            nativeVersion()
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /**
     * Ranked indices into the app arrays for [query], best match first,
     * or null when the native core is unavailable or failed. An empty
     * query returns every app ranked by usage alone.
     *
     * [aliases] holds newline-separated extra search terms per app,
     * [launchCounts] and [lastLaunched] (Unix seconds) feed ranking.
     */
    fun search(
        query: String,
        labels: Array<String>,
        packages: Array<String>,
        aliases: Array<String>,
        launchCounts: IntArray,
        lastLaunched: LongArray,
    ): IntArray? {
        if (!available) return null
        return try {
            nativeSearch(query, labels, packages, aliases, launchCounts, lastLaunched)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    @JvmStatic
    private external fun nativeVersion(): String?

    @JvmStatic
    private external fun nativeSearch(
        query: String,
        labels: Array<String>,
        packages: Array<String>,
        aliases: Array<String>,
        launchCounts: IntArray,
        lastLaunched: LongArray,
    ): IntArray?
}
