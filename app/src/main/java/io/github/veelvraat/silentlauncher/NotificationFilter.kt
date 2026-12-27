package io.github.veelvraat.silentlauncher

import java.util.regex.PatternSyntaxException

/** Marks the notifications for which all [expressions] are true as important, or hides them. */
data class NotificationFilter(val expressions: List<Expression>, val important: Boolean) {
    /** An expression that cannot be read, such as from an edited file, turns off the whole filter. */
    fun matches(fields: Map<String, String>) =
        expressions.isNotEmpty() && expressions.all { it.isValid && it.matches(fields) }

    override fun toString() = expressions.joinToString("\n") { it.text }
}

/**
 * Written as `[+-]path~regex`. With + it is true when the field has a part that fits the regex, with - when it has
 * none. A missing field never fits. The paths are those from [describe], such as `extras.android.title`.
 */
data class Expression(val text: String) {
    private val path = text.drop(1).substringBefore('~')
    private val regex = try {
        if ('~' in text) Regex(text.substringAfter('~')) else null
    } catch (_: PatternSyntaxException) {
        null
    }

    val isValid = regex != null && text[0] in "+-" && SCOPES.any { path.startsWith("$it.") && path.length > it.length + 1 }

    fun matches(fields: Map<String, String>): Boolean {
        val fits = fields[path]?.let { regex?.containsMatchIn(it) } ?: false
        return fits == text.startsWith('+')
    }

    companion object {
        val SCOPES = listOf("StatusBarNotification", "Notification", "extras", "Ranking")
        private const val MAX_EXAMPLE = 60

        /** True for exactly this value, or for the same beginning when it is long. */
        fun forValue(path: String, value: String): Expression {
            val start = if (value.length <= MAX_EXAMPLE) value
            else value.take(MAX_EXAMPLE).dropLastWhile(Char::isHighSurrogate)
            val escaped = start.replace(Regex("""[\\^$.|?*+()\[\]{}]"""), """\\$0""").replace("\n", "\\n")
            return Expression("+$path~^$escaped" + if (start == value) "$" else "")
        }
    }
}
