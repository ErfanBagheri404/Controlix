package com.erfanbagheri.controlix.ui

import java.util.Locale

/** Every language with a values-* bundle. [tag] is the BCP-47 locale tag. */
internal data class AppLanguage(val tag: String) {
    /** Native name, capitalised, straight from the platform locale data. */
    val label: String
        get() = Locale.forLanguageTag(tag).let { locale ->
            locale.getDisplayName(locale).replaceFirstChar { it.titlecase() }
        }
}

/** Bundled languages; the picker sorts them by native name at display time. */
internal val appLanguages = listOf(
    "ar", "bn", "cs", "da", "de", "el", "en", "es", "fa", "fi", "fil", "fr",
    "he", "hi", "hu", "id", "it", "ja", "ko", "ms", "nb", "nl", "pl", "pt",
    "ro", "ru", "sv", "th", "tr", "uk", "ur", "vi", "zh-Hans", "zh-Hant",
).map(::AppLanguage)

/** Maps the system locale onto the closest bundled bundle; never returns a tag without resources. */
internal fun systemLanguage(locale: Locale): String {
    if (locale.language == "zh") {
        val traditional = locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")
        return if (traditional) "zh-Hant" else "zh-Hans"
    }
    // Pre-Android V returns legacy codes: iw/in, plus no for Norwegian and tl for Tagalog.
    val language = when (locale.language) {
        "iw" -> "he"
        "in" -> "id"
        "no" -> "nb"
        "tl" -> "fil"
        else -> locale.language
    }
    return appLanguages.firstOrNull {
        it.tag == language || it.tag.startsWith("$language-")
    }?.tag ?: "en"
}
