package com.zenstream.zenstreammobile.offline

import java.util.Locale

private val subtitleLanguageAliases by lazy {
    buildMap {
        Locale.getISOLanguages().forEach { code ->
            runCatching { Locale.forLanguageTag(code).isO3Language }
                .getOrNull()
                ?.let { put(it, code) }
        }
        putAll(
            mapOf(
                "chi" to "zh",
                "fre" to "fr",
                "ger" to "de",
                "dut" to "nl",
                "gre" to "el",
                "cze" to "cs",
                "rum" to "ro",
                "slo" to "sk",
                "alb" to "sq",
                "baq" to "eu",
                "bur" to "my",
                "geo" to "ka",
                "ice" to "is",
                "mac" to "mk",
                "may" to "ms",
                "per" to "fa",
                "wel" to "cy",
                "jap" to "ja",
                "zht" to "zh-tw",
                "zhtw" to "zh-tw",
            )
        )
    }
}

private fun subtitleLanguageKey(value: String?): String? {
    val tag = value?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT) ?: return null
    if (tag == "zhtw" || tag == "zht") return "zh-tw"
    if (!tag.matches(Regex("[a-z]{2,3}(?:-[a-z0-9]{1,8})*"))) return null
    val base = tag.substringBefore('-')
    val normalized = subtitleLanguageAliases[base] ?: base
    return normalized + tag.removePrefix(base)
}

private val knownSubtitleLanguages by lazy {
    (Locale.getISOLanguages().asSequence() +
            Locale.getAvailableLocales().asSequence().map { it.language } +
            subtitleLanguageNames.keys.asSequence().map { it.substringBefore('-') })
        .toSet()
}

private fun subtitleLanguageName(key: String?): String? {
    if (key == null) return null
    subtitleLanguageNames[key]?.let {
        return it
    }
    val locale =
        runCatching { Locale.Builder().setLanguageTag(key).build() }.getOrNull() ?: return null
    if (locale.language.isBlank() || locale.language !in knownSubtitleLanguages) return null
    val englishLanguage = locale.getDisplayLanguage(Locale.ENGLISH)
    if (englishLanguage.isBlank() || englishLanguage.equals(locale.language, ignoreCase = true))
        return null
    val english = locale.getDisplayName(Locale.ENGLISH)
    val native = locale.getDisplayName(locale)
    return if (native.isBlank() || native.equals(english, ignoreCase = true)) english
    else "$english ($native)"
}

/** Keep custom track titles and use the online language label for code-only downloads. */
internal fun downloadedSubtitleTitle(title: String?, language: String?): String? {
    val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() }
    val languageKey = subtitleLanguageKey(language)
    val titleKey = subtitleLanguageKey(displayTitle)
    val titleLanguageName = subtitleLanguageName(titleKey)
    if (
        displayTitle != null &&
            !displayTitle.equals("und", ignoreCase = true) &&
            !displayTitle.equals("Subtitle", ignoreCase = true)
    ) {
        if (titleLanguageName != null && (languageKey == null || titleKey == languageKey))
            return titleLanguageName
        return displayTitle
    }
    return subtitleLanguageName(languageKey)
}
