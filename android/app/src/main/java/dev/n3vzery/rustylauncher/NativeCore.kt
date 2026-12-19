package dev.n3vzery.rustylauncher

/**
 * Bridge to the Rust core (crates/jni in the repo root).
 *
 * Boundary rule: everything computable lives in Rust (search and
 * ranking, calculator, unit conversion, quick-action detection, the
 * favorites/tags/hidden/settings state model and its format). Kotlin
 * keeps only Android platform calls and Views. Calls are coarse,
 * whole input in and whole result out, so JNI overhead stays flat.
 *
 * Loading is best-effort: if the native library is missing, the shell
 * falls back to plain Kotlin search and state changes become no-ops
 * instead of crashing the home screen.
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
     * or null when the native core is unavailable.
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

    /**
     * Calculator, conversion and quick-action rows for [query] as
     * tab-separated lines "kind, title, subtitle, payload", or null.
     */
    fun compute(query: String, language: String): String? {
        if (!available) return null
        return try {
            nativeCompute(query, language)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /** Apply a state operation, returns the new serialized state. */
    fun stateOp(state: String, op: String, arg1: String, arg2: String): String? {
        if (!available) return null
        return try {
            nativeStateOp(state, op, arg1, arg2)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /** Query one slice of the state as tab-separated lines. */
    fun stateQuery(state: String, what: String): String? {
        if (!available) return null
        return try {
            nativeStateQuery(state, what)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /** Ranked shortcut keys for [query], one per line, or null. */
    fun shortcutSearch(query: String, block: String): String? {
        if (!available) return null
        return try {
            nativeShortcutSearch(query, block)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /** Parsed icon pack mapping as component/drawable lines, or null. */
    fun appfilter(text: String): String? {
        if (!available) return null
        return try {
            nativeAppfilter(text)
        } catch (error: UnsatisfiedLinkError) {
            null
        }
    }

    /** Badge counts per package as tab-separated lines, or null. */
    fun badgeCounts(text: String, ownPackage: String): String? {
        if (!available) return null
        return try {
            nativeBadgeCounts(text, ownPackage)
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

    @JvmStatic
    private external fun nativeCompute(query: String, language: String): String?

    @JvmStatic
    private external fun nativeStateOp(
        state: String,
        op: String,
        arg1: String,
        arg2: String,
    ): String?

    @JvmStatic
    private external fun nativeStateQuery(state: String, what: String): String?

    @JvmStatic
    private external fun nativeShortcutSearch(query: String, block: String): String?

    @JvmStatic
    private external fun nativeAppfilter(text: String): String?

    @JvmStatic
    private external fun nativeBadgeCounts(text: String, ownPackage: String): String?
}
