package io.github.veelvraat.silentlauncher

import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** How many of the times picked last are offered again. */
private const val RECENT_TIMES = 2

val MORNING: LocalTime = LocalTime.of(8, 0)

/** The next moment when a clock shows this time: today, or tomorrow when it has passed. */
fun ZonedDateTime.next(time: LocalTime): ZonedDateTime =
    with(time).let { if (it.isAfter(this)) it else tomorrow(time) }

fun ZonedDateTime.tomorrow(time: LocalTime): ZonedDateTime = plusDays(1).with(time)

/** The newest first, each only once. */
fun recentTimes(times: List<LocalTime>) = times.map { it.truncatedTo(ChronoUnit.MINUTES) }.distinct().take(RECENT_TIMES)

/** Null for something else, such as from an edited file. */
fun timeFromJson(text: String): LocalTime? = try {
    LocalTime.parse(text)
} catch (_: DateTimeParseException) {
    null
}
