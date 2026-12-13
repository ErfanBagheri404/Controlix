package com.erfanbagheri.controlix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every locale must carry every key, in the same order, with identical format args. */
class StringResourcesTest {
    private val formatArg = Regex("""%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]""")

    private fun resRoot(): File =
        listOf("app/src/main/res", "src/main/res").map(::File).first { it.isDirectory }

    private fun locales(): List<String> =
        resRoot().listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").isFile }
            .map { it.name.removePrefix("values-") }
            .sorted()

    private fun strings(locale: String): Map<String, String> {
        val dir = if (locale == "en") "values" else "values-$locale"
        val text = File(resRoot(), "$dir/strings.xml").readText()
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun formatArgs(value: String): List<String> =
        formatArg.findAll(value).map { it.value }.sorted().toList()

    @Test
    fun `all locales have the same keys in the same order`() {
        val english = strings("en")
        assertTrue("no localized bundles found", locales().isNotEmpty())
        for (locale in locales()) {
            assertEquals("key order differs in $locale", english.keys.toList(), strings(locale).keys.toList())
        }
    }

    @Test
    fun `all locales preserve every format arg`() {
        val english = strings("en")
        for (locale in locales()) {
            val translated = strings(locale)
            for ((key, value) in english) {
                assertEquals(
                    "format args differ in $locale:$key",
                    formatArgs(value),
                    formatArgs(translated.getValue(key)),
                )
            }
        }
    }
}
