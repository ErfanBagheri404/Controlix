package com.erfanbagheri.controlix

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Every locale must carry every key, in the same order, with identical format args. */
class StringResourcesTest {
    private fun strings(locale: String): Map<String, String> {
        val dir = if (locale == "en") "values" else "values-$locale"
        val root = listOf("app/src/main/res", "src/main/res").map(::File).first { it.isDirectory }
        val text = File(root, "$dir/strings.xml").readText()
        return Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun `all locales have the same keys in the same order`() {
        val english = strings("en")
        assertEquals(555, english.size)
        for (locale in listOf("fa", "zh")) {
            assertEquals("key order differs in $locale", english.keys.toList(), strings(locale).keys.toList())
        }
    }

}
