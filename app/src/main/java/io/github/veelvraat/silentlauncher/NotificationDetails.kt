package io.github.veelvraat.silentlauncher

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One field, or the title of a section when there is no [value]. The [path] leads to it in a [NotificationFilter].
 */
data class DetailLine(val depth: Int, val name: String, val value: String?, val path: String) {
    override fun toString(): String {
        val indent = "  ".repeat(depth)
        return indent + name + if (value == null) "" else ": " + value.replace("\n", "\n$indent  ")
    }
}

fun List<DetailLine>.text() =
    joinToString("\n") { if (it.depth == 0 && it !== first()) "\n$it" else it.toString() }

/** What filters look at. */
fun List<DetailLine>.fields(): Map<String, String> =
    filter { it.value != null }.associate { it.path to it.value!! }

/** Everything the system tells about a notification, under the names that Android uses. Empty fields are left out. */
fun describe(sbn: StatusBarNotification, ranking: Ranking?): List<DetailLine> {
    val out = Lines()
    out.section("StatusBarNotification") {
        field("key", sbn.key)
        field("packageName", sbn.packageName)
        field("user", sbn.user)
        field("id", sbn.id)
        field("tag", sbn.tag)
        field("postTime", time(sbn.postTime))
        field("groupKey", sbn.groupKey)
        field("isGroup", sbn.isGroup)
        field("isOngoing", sbn.isOngoing)
        field("isClearable", sbn.isClearable)
    }
    val notification = sbn.notification
    out.section("Notification") { notification(notification) }
    out.section("extras") { bundle(notification.extras) }
    return out.all + ranking?.let(::describe).orEmpty()
}

/** The part that the system can change later, without a new notification. */
fun describe(ranking: Ranking): List<DetailLine> = Lines().apply { section("Ranking") { ranking(ranking) } }.all

private fun Lines.notification(n: Notification) {
    field("channelId", n.channelId)
    field("category", n.category)
    field("group", n.group)
    field("sortKey", n.sortKey)
    field("flags", flagNames(n.flags))
    field("number", n.number)
    field("when", if (n.`when` > 0) time(n.`when`) else null)
    field("visibility", name(n.visibility, -1 to "SECRET", 0 to "PRIVATE", 1 to "PUBLIC"))
    @Suppress("DEPRECATION")
    field("priority", n.priority)
    field("color", "#%08X".format(n.color))
    field("timeoutAfter", n.timeoutAfter.takeIf { it > 0 }?.let { "$it ms" })
    field("shortcutId", n.shortcutId)
    field("tickerText", n.tickerText)
    field("smallIcon", n.smallIcon)
    field("largeIcon", n.getLargeIcon())
    field("contentIntent", n.contentIntent)
    field("deleteIntent", n.deleteIntent)
    field("fullScreenIntent", n.fullScreenIntent)
    field("publicVersion", n.publicVersion?.let { "present" })
    n.actions?.forEachIndexed { i, action ->
        section("actions[$i]") {
            field("title", action.title)
            if (Build.VERSION.SDK_INT >= 28) field("semanticAction", action.semanticAction)
            field("actionIntent", action.actionIntent)
            action.remoteInputs?.forEach { field("remoteInput", "${it.resultKey}: ${it.label}") }
        }
    }
}

private fun Lines.ranking(r: Ranking) {
    field("rank", r.rank)
    field(
        "importance",
        name(r.importance, 0 to "NONE", 1 to "MIN", 2 to "LOW", 3 to "DEFAULT", 4 to "HIGH", 5 to "MAX"),
    )
    field("importanceExplanation", r.importanceExplanation)
    field("channel.name", r.channel?.name)
    field("channel.description", r.channel?.description)
    field("channel.group", r.channel?.group)
    field("overrideGroupKey", r.overrideGroupKey)
    field("isAmbient", r.isAmbient)
    field("matchesInterruptionFilter", r.matchesInterruptionFilter())
    field("canShowBadge", r.canShowBadge())
    if (Build.VERSION.SDK_INT >= 28) field("isSuspended", r.isSuspended)
    if (Build.VERSION.SDK_INT >= 29) {
        field("lastAudiblyAlerted", r.lastAudiblyAlertedMillis.takeIf { it > 0 }?.let(::time))
        field("smartReplies", r.smartReplies?.takeIf { it.isNotEmpty() })
    }
    if (Build.VERSION.SDK_INT >= 31) {
        field("isConversation", r.isConversation)
        field("conversationShortcut", r.conversationShortcutInfo?.id)
    }
}

private fun time(millis: Long) =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS)

private fun name(value: Int, vararg names: Pair<Int, String>) =
    names.toMap()[value]?.let { "$value ($it)" } ?: value.toString()

private val FLAGS = listOf(
    Notification.FLAG_ONGOING_EVENT to "ONGOING_EVENT",
    Notification.FLAG_INSISTENT to "INSISTENT",
    Notification.FLAG_ONLY_ALERT_ONCE to "ONLY_ALERT_ONCE",
    Notification.FLAG_AUTO_CANCEL to "AUTO_CANCEL",
    Notification.FLAG_NO_CLEAR to "NO_CLEAR",
    Notification.FLAG_FOREGROUND_SERVICE to "FOREGROUND_SERVICE",
    Notification.FLAG_LOCAL_ONLY to "LOCAL_ONLY",
    Notification.FLAG_GROUP_SUMMARY to "GROUP_SUMMARY",
    Notification.FLAG_BUBBLE to "BUBBLE",
)

private fun flagNames(flags: Int): String {
    val names = FLAGS.filter { flags and it.first != 0 }.joinToString { it.second }
    return "0x%X".format(flags) + if (names.isEmpty()) "" else " ($names)"
}

private class Lines {
    val all = mutableListOf<DetailLine>()
    private var sections = emptyList<String>()

    private fun add(name: String, value: String?) {
        all += DetailLine(sections.size, name, value, (sections + name).joinToString("."))
    }

    fun section(name: String, content: Lines.() -> Unit) {
        add(name, null)
        val outer = sections
        sections = outer + name
        content()
        sections = outer
    }

    fun field(name: String, value: Any?) {
        when (value) {
            null -> Unit
            is Bundle -> section(name) { bundle(value) }
            is Array<*> -> list(name, value.asList())
            is List<*> -> list(name, value)
            else -> add(name, show(value))
        }
    }

    private fun list(name: String, values: List<*>) =
        if (values.isEmpty()) field(name, "[]") else values.forEachIndexed { i, value -> field("$name[$i]", value) }

    /** Apps can put objects there that only they can read. */
    fun bundle(bundle: Bundle) {
        val keys = try {
            bundle.keySet().sorted()
        } catch (e: RuntimeException) {
            return field("unreadable", e.javaClass.simpleName)
        }
        for (key in keys) {
            val value = try {
                @Suppress("DEPRECATION")
                bundle.get(key) ?: "null"
            } catch (e: RuntimeException) {
                "unreadable (${e.javaClass.simpleName})"
            }
            field(key, value)
        }
    }

    private fun show(value: Any): String = when (value) {
        is Bitmap -> "Bitmap ${value.width} × ${value.height}"
        is ByteArray -> "${value.size} bytes"
        is IntArray -> value.contentToString()
        is LongArray -> value.contentToString()
        is ApplicationInfo -> "ApplicationInfo ${value.packageName}"
        is PendingIntent -> "PendingIntent of ${value.creatorPackage}"
        else ->
            if (Build.VERSION.SDK_INT >= 28 && value is Person) {
                "Person " + listOfNotNull(value.name, value.uri, value.key).joinToString()
            } else {
                value.toString()
            }
    }
}
