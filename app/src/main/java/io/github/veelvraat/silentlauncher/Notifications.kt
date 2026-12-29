package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** A button of a notification. With an [input], the app wants a text or one of its choices, such as a reply. */
data class NotificationAction(val title: String, val intent: PendingIntent, val input: RemoteInput? = null)

/** What the launcher needs from a notification; the rest, such as pictures, is not kept. */
data class NotificationEntry(
    val key: String,
    val app: PackageId,
    val title: String,
    val text: String,
    val time: Long,
    val group: String = key,
    /** Stands for its whole group. */
    val isSummary: Boolean = false,
    /** False when the user turned off notification dots for the app in the system settings. */
    val canBadge: Boolean = true,
    val autoCancel: Boolean = true,
    val open: PendingIntent? = null,
    val icon: Icon? = null,
    val actions: List<NotificationAction> = emptyList(),
    /** For apps without a launcher icon. */
    val appName: String? = null,
    /** Shown instead of [text] when there is room. */
    val longText: String = text,
    /** For the filters. */
    val fields: Map<String, String> = emptyMap(),
)

/** Without those from hidden apps or hidden by a filter, and without group summaries; important ones first, then the newest. */
fun visibleNotifications(all: Collection<NotificationEntry>, config: LauncherConfig): List<NotificationEntry> {
    val rules = config.notificationRules.associate { it.app to it.important }
    // Filters are more precise than apps. Of two that disagree, the one that shows more wins.
    val importance = all.associate { entry ->
        val matching = config.filters.filter { it.matches(entry.fields) }.map { it.important }
        entry.key to if (matching.isEmpty()) rules[entry.app] else true in matching
    }
    val groups = all.filter { !it.isSummary }.map { it.group }.toSet()
    return all.filter { importance[it.key] != false && !(it.isSummary && it.group in groups) }
        .sortedWith(compareByDescending<NotificationEntry> { importance[it.key] == true }.thenByDescending { it.time })
}

fun badgeCounts(all: Collection<NotificationEntry>, config: LauncherConfig): Map<PackageId, Int> =
    visibleNotifications(all, config).filter { it.canBadge }.groupingBy { it.app }.eachCount()

/** Current notifications, in memory only. Used on the main thread. */
object Notifications {
    private val byKey = mutableMapOf<String, NotificationEntry>()
    private var service: NotificationListener? = null

    var onChanged: (() -> Unit)? = null
    val all: Collection<NotificationEntry> get() = byKey.values
    val isConnected get() = service != null

    fun connect(service: NotificationListener?, entries: List<NotificationEntry>) {
        this.service = service
        byKey.clear()
        entries.associateByTo(byKey) { it.key }
        onChanged?.invoke()
    }

    fun put(entry: NotificationEntry) {
        byKey[entry.key] = entry
        onChanged?.invoke()
    }

    fun remove(key: String) {
        if (byKey.remove(key) != null) onChanged?.invoke()
    }

    fun update(change: (NotificationEntry) -> NotificationEntry) {
        val changed = byKey.mapValues { change(it.value) }
        if (changed == byKey) return
        byKey.putAll(changed)
        onChanged?.invoke()
    }

    /** Read from the system each time, so that nothing more is kept. Null when the notification is gone. */
    fun details(key: String): List<DetailLine>? = service?.details(key)

    /** The system hides it everywhere, with the launcher running or not, and then shows it again as if it were new. */
    fun hide(entry: NotificationEntry, forMillis: Long) {
        service?.snoozeNotification(entry.key, forMillis)
    }

    /** Removes it from the system too, and the summary of its group when nothing else is left there. */
    fun dismiss(entry: NotificationEntry) {
        val service = service ?: return
        val rest = all.filter { it.group == entry.group && it.key != entry.key }
        service.cancelNotification(entry.key)
        if (rest.all { it.isSummary }) rest.forEach { service.cancelNotification(it.key) }
    }
}

/** The system runs this while notification access is allowed. Its methods are called on the main thread. */
class NotificationListener : NotificationListenerService() {
    private val repository by lazy { AppRepository(this) }

    override fun onListenerConnected() {
        val ranking = currentRanking
        Notifications.connect(this, activeNotifications.orEmpty().mapNotNull { entry(it, ranking) })
    }

    override fun onListenerDisconnected() = Notifications.connect(null, emptyList())

    override fun onDestroy() {
        Notifications.connect(null, emptyList())
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        val entry = entry(sbn, rankingMap)
        if (entry == null) Notifications.remove(sbn.key) else Notifications.put(entry)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = Notifications.remove(sbn.key)

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) = Notifications.update { it.ranked(rankingMap) }

    fun details(key: String): List<DetailLine>? {
        val sbn = getActiveNotifications(arrayOf(key))?.firstOrNull() ?: return null
        val ranking = Ranking()
        return describe(sbn, ranking.takeIf { currentRanking?.getRanking(key, it) == true })
    }

    /** Null for what is not a message to read: music, calls, downloads and other running tasks. */
    private fun entry(sbn: StatusBarNotification, rankingMap: RankingMap?): NotificationEntry? {
        if (!sbn.isClearable) return null
        val notification = sbn.notification
        val extras = notification.extras
        val text = extras.text(Notification.EXTRA_TEXT)
        val longText = extras.text(Notification.EXTRA_BIG_TEXT)
        // Notifications for all users, sent by the system, belong to no profile.
        val profile = if (sbn.user in repository.profiles) repository.profileOf(sbn.user) else PERSONAL
        return NotificationEntry(
            key = sbn.key,
            app = PackageId(sbn.packageName, profile),
            title = extras.text(Notification.EXTRA_TITLE),
            text = text.ifEmpty { longText },
            longText = longText.ifEmpty { text },
            time = sbn.postTime,
            group = sbn.groupKey,
            isSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            autoCancel = notification.flags and Notification.FLAG_AUTO_CANCEL != 0,
            open = notification.contentIntent,
            icon = notification.smallIcon,
            actions = notification.actions.orEmpty().mapNotNull(::action),
            appName = extras.appName(),
            fields = describe(sbn, null).fields(),
        ).ranked(rankingMap)
    }

    private fun action(action: Notification.Action): NotificationAction? {
        // Contextual ones are guesses, such as opening an address from the text, and not the app's buttons.
        if (Build.VERSION.SDK_INT >= 29 && action.isContextual) return null
        val title = action.title?.toString()?.trim().orEmpty()
        val intent = action.actionIntent
        if (title.isEmpty() || intent == null) return null
        val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput || !it.choices.isNullOrEmpty() }
        return NotificationAction(title, intent, input)
    }

    private fun NotificationEntry.ranked(rankingMap: RankingMap?): NotificationEntry {
        val ranking = Ranking()
        if (rankingMap?.getRanking(key, ranking) != true) return this
        // The system groups loose notifications of one app by itself.
        return copy(
            canBadge = ranking.canShowBadge(),
            group = ranking.overrideGroupKey ?: group,
            fields = fields.filterKeys { !it.startsWith("Ranking.") } + describe(ranking).fields(),
        )
    }

    /** Apps can put objects there that only they can read. */
    private fun Bundle.text(name: String): String = try {
        getCharSequence(name)?.toString()?.trim().orEmpty()
    } catch (_: RuntimeException) {
        ""
    }

    @Suppress("DEPRECATION")
    private fun Bundle.appName(): String? = try {
        getParcelable<ApplicationInfo>("android.appInfo")?.loadLabel(packageManager)?.toString()
    } catch (_: RuntimeException) {
        null
    }

    companion object {
        fun isAllowed(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }

        /** The system does not always start the service again after an update of the launcher. */
        fun reconnect(context: Context) {
            if (!Notifications.isConnected && isAllowed(context)) {
                requestRebind(ComponentName(context, NotificationListener::class.java))
            }
        }
    }
}

/** Opens the system screen where the user allows notification access. */
fun Activity.openNotificationAccess() {
    try {
        if (Build.VERSION.SDK_INT >= 30) {
            val component = ComponentName(this, NotificationListener::class.java).flattenToString()
            return startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
            )
        }
    } catch (_: ActivityNotFoundException) {
        // Some devices only have the list of all apps.
    }
    try {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        toast(R.string.launch_failed)
    }
}
