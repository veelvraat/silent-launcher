package io.github.veelvraat.silentlauncher

import java.text.Normalizer
import java.util.Locale

private val marks = Regex("\\p{Mn}+")

/** Lower case without diacritics, so "zolw" finds "Żółw". */
fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(marks, "").replace('ł', 'l').trim()

/** Best matches first: start of the name, then start of a word, then anywhere. Keeps the order within each group. */
fun <T> filterByName(items: List<T>, query: String, normalizedName: (T) -> String): List<T> {
    val q = normalize(query)
    return items.filter { q in normalizedName(it) }.sortedBy {
        val name = normalizedName(it)
        if (name.startsWith(q)) 0 else if (" $q" in name) 1 else 2
    }
}
