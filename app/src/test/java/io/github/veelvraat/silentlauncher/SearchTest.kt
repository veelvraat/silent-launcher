package io.github.veelvraat.silentlauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTest {
    private fun search(query: String, vararg names: String) = filterByName(names.toList(), query, ::normalize)

    @Test fun ignoresCaseAndPolishLetters() {
        assertEquals("zazolc gesla jazn", normalize(" Zażółć GĘŚLĄ jaźń "))
        assertEquals(listOf("Żółw"), search("zolw", "Żółw", "Zegar"))
        assertEquals(listOf("Zdjęcia"), search("ZDJĘ", "Zdjęcia", "Zegar"))
    }

    @Test fun ranksNameStartThenWordStartThenMiddle() {
        assertEquals(
            listOf("Mapy", "Google Mapy", "Bitmapa"),
            search("map", "Bitmapa", "Google Mapy", "Mapy"),
        )
    }

    @Test fun noMatchGivesNothing() = assertEquals(emptyList<String>(), search("xyz", "Mapy"))
}
