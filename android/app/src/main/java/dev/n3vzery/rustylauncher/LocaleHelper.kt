package dev.n3vzery.rustylauncher

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * In-app language: System, English, or Russian. English is the
 * default resource set, Russian lives in values-ru. The choice is
 * stored in the Rust state model as the "language" setting and
 * mirrored into SharedPreferences, because attachBaseContext runs
 * before the state store exists. The mirror is the only read here.
 */
object LocaleHelper {

    const val PREF_LANGUAGE = "language_mirror"

    fun wrap(base: Context): Context {
        val choice = base.getSharedPreferences(StateStore.PREFS, Context.MODE_PRIVATE)
            .getString(PREF_LANGUAGE, "en") ?: "en"
        val tag = when (choice) {
            "en" -> "en"
            "ru" -> "ru"
            else -> return base
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    /** Effective UI language for the Rust core: "en" or "ru". */
    fun effectiveLanguage(context: Context): String {
        val choice = context.getSharedPreferences(StateStore.PREFS, Context.MODE_PRIVATE)
            .getString(PREF_LANGUAGE, "en") ?: "en"
        return when (choice) {
            "en" -> "en"
            "ru" -> "ru"
            else -> {
                val system = Resources.getSystem().configuration.locales.get(0)?.language
                if (system == "ru") "ru" else "en"
            }
        }
    }

    fun locale(context: Context): Locale =
        Locale.forLanguageTag(effectiveLanguage(context))
}
