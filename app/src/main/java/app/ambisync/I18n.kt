package app.ambisync

import java.util.Locale

/**
 * Minimal localisation: German on German devices, English everywhere else.
 * Each text is written as `tr("Deutsch", "English")` right where it is used, so both versions
 * stay next to each other in the code.
 */
object I18n {
    @Volatile var german: Boolean = Locale.getDefault().language == "de"

    /** Re-reads the device language (called when the app starts). */
    fun refresh() {
        german = Locale.getDefault().language == "de"
    }
}

fun tr(de: String, en: String): String = if (I18n.german) de else en
