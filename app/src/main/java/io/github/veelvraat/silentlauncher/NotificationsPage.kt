package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Date

/** The page to the left of the home screen: all notifications, with the important ones first. */
class NotificationsPage(private val activity: Activity, private val home: HomeScreen, private val host: HomeScreen.Host) {
    private class Row(val entry: NotificationEntry, val app: AppEntry?, val label: String)

    private val message: View = activity.findViewById(R.id.notification_message)
    private val messageText: TextView = activity.findViewById(R.id.notification_message_text)
    private val allow: View = activity.findViewById(R.id.allow_notifications)
    private val list: RecyclerView = activity.findViewById(R.id.notification_list)
    private val adapter = Adapter()

    /** Tapped once; opens unless a second tap comes in time. */
    private var tapped: Row? = null
    private val openTapped = Runnable {
        tapped?.let(::open)
        tapped = null
    }

    init {
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = adapter
        allow.setOnClickListener { activity.openNotificationAccess() }
        activity.findViewById<View>(R.id.manage_notifications).setOnClickListener {
            activity.startActivity(Intent(activity, NotificationAppsActivity::class.java))
        }
    }

    fun render() {
        val apps = host.appList
        val rows = visibleNotifications(Notifications.all, home.config).map {
            val app = apps?.byPackage?.get(it.app)
            Row(it, app, app?.label ?: it.appName ?: it.app.name)
        }
        adapter.show(rows)
        val allowed = Notifications.isConnected || NotificationListener.isAllowed(activity)
        message.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        messageText.setText(if (allowed) R.string.no_notifications else R.string.notification_access_needed)
        allow.visibility = if (allowed) View.GONE else View.VISIBLE
    }

    /** One tap opens the notification, two dismiss it. */
    private fun tap(row: Row) {
        val isSecond = tapped?.entry?.key == row.entry.key
        list.removeCallbacks(openTapped)
        tapped = if (isSecond) null else row
        if (isSecond) Notifications.dismiss(row.entry)
        else list.postDelayed(openTapped, ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    /** A click comes when the finger goes up, so a second tap that has begun gets time to finish. */
    private fun waitForSecondTap(row: Row) {
        if (tapped?.entry?.key != row.entry.key) return
        list.removeCallbacks(openTapped)
        list.postDelayed(openTapped, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun open(row: Row) {
        val intent = row.entry.open
        if (intent == null) {
            row.app?.let(host::launch)
            return
        }
        try {
            intent.send(activity, 0, null, null, null, null, allowActivityStart())
        } catch (_: PendingIntent.CanceledException) {
            activity.toast(R.string.launch_failed)
            return
        }
        if (row.entry.autoCancel) Notifications.dismiss(row.entry)
    }

    /** Since Android 14 the sender has to agree that the other app opens a screen. */
    @Suppress("DEPRECATION")
    private fun allowActivityStart(): Bundle? {
        if (Build.VERSION.SDK_INT < 34) return null
        val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    private fun showOptions(row: Row) {
        val app = row.entry.app
        val important = home.config.ruleFor(app)?.important == true
        val names = listOf(
            R.string.notification_settings,
            if (important) R.string.mark_normal else R.string.mark_important,
            R.string.mark_hidden,
            R.string.hide_until,
            R.string.notification_details,
        )
        AlertDialog.Builder(activity)
            .setTitle(row.label)
            .setItems(names.map(activity::getString).toTypedArray()) { _, choice ->
                when (choice) {
                    0 -> openSettings(row)
                    1 -> home.update { it.withRule(app, row.label, if (important) null else true) }
                    2 -> {
                        home.update { it.withRule(app, row.label, false) }
                        activity.toast(R.string.hidden_done)
                    }
                    3 -> chooseHideTime(row)
                    4 -> activity.startActivity(NotificationDetailsActivity.intent(activity, row.entry, row.label))
                }
            }
            .show()
    }

    private fun chooseHideTime(row: Row) {
        val now = ZonedDateTime.now()
        val choices = listOf(
            activity.getString(R.string.hide_1_hour) to { ZonedDateTime.now().plusHours(1) },
            activity.getString(R.string.hide_4_hours) to { ZonedDateTime.now().plusHours(4) },
            activity.getString(R.string.hide_morning, format(MORNING)) to { ZonedDateTime.now().tomorrow(MORNING) },
        ) + home.config.hideTimes.map { time ->
            val name = if (now.next(time).toLocalDate() == now.toLocalDate()) format(time)
            else activity.getString(R.string.hide_tomorrow, format(time))
            name to { ZonedDateTime.now().next(time) }
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.hide_until)
            .setItems((choices.map { it.first } + activity.getString(R.string.hide_custom)).toTypedArray()) { _, choice ->
                if (choice < choices.size) hide(row, choices[choice].second()) else pickHideTime(row)
            }
            .show()
    }

    private fun pickHideTime(row: Row) {
        val start = LocalTime.now().plusHours(1)
        val onPicked = TimePickerDialog.OnTimeSetListener { _, hour, minute ->
            val time = LocalTime.of(hour, minute)
            home.update { it.copy(hideTimes = recentTimes(listOf(time) + it.hideTimes)) }
            hide(row, ZonedDateTime.now().next(time))
        }
        TimePickerDialog(activity, onPicked, start.hour, 0, DateFormat.is24HourFormat(activity)).show()
    }

    private fun hide(row: Row, until: ZonedDateTime) {
        Notifications.hide(row.entry, Duration.between(ZonedDateTime.now(), until).toMillis())
        activity.toast(R.string.hide_done)
    }

    private fun format(time: LocalTime): String =
        DateFormat.getTimeFormat(activity).format(Date.from(ZonedDateTime.now().with(time).toInstant()))

    private fun openSettings(row: Row) {
        val app = row.entry.app
        try {
            if (app.profile == PERSONAL) {
                activity.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.name)
                )
            } else {
                // Other profiles only let us open the app info, which leads to the notification settings.
                val user = AppRepository(activity).userFor(app.profile) ?: throw ActivityNotFoundException()
                val component = row.app?.component ?: ComponentName(app.name, app.name)
                activity.getSystemService(LauncherApps::class.java).startAppDetailsActivity(component, user, null, null)
            }
        } catch (_: RuntimeException) {
            activity.toast(R.string.launch_failed)
        }
    }

    private fun iconOf(row: Row): Drawable =
        row.app?.icon ?: row.entry.icon?.loadDrawable(activity) ?: activity.packageManager.defaultActivityIcon

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var rows: List<Row> = emptyList()

        /** Changes only the rows that differ, so that a new notification does not disturb a tap or the scrolling. */
        fun show(new: List<Row>) {
            val old = rows
            val changes = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = old.size
                override fun getNewListSize() = new.size
                override fun areItemsTheSame(a: Int, b: Int) = old[a].entry.key == new[b].entry.key
                override fun areContentsTheSame(a: Int, b: Int) =
                    // The ranking changes often, but only the filters look at the fields.
                    old[a].entry.copy(fields = emptyMap()) == new[b].entry.copy(fields = emptyMap()) &&
                        old[a].app === new[b].app && old[a].label == new[b].label
            })
            rows = new
            val atTop = !list.canScrollVertically(-1)
            changes.dispatchUpdatesTo(this)
            // Otherwise a new first row would stay out of sight.
            if (atTop) list.scrollToPosition(0)
        }

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            object : RecyclerView.ViewHolder(
                LayoutInflater.from(parent.context).inflate(R.layout.item_notification, parent, false)
            ) {}

        @SuppressLint("ClickableViewAccessibility") // Only watches touches; the click listener handles the taps.
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            val view = holder.itemView
            val time = DateUtils.formatSameDayTime(
                row.entry.time, System.currentTimeMillis(), java.text.DateFormat.SHORT, java.text.DateFormat.SHORT
            )
            val work = if (row.entry.app.profile == WORK) activity.getString(R.string.tab_work) else null
            view.findViewById<ImageView>(R.id.icon).setImageDrawable(iconOf(row))
            view.findViewById<TextView>(R.id.app).text = listOfNotNull(row.label, work, time).joinToString(" · ")
            view.findViewById<TextView>(R.id.title).showOrHide(row.entry.title)
            view.findViewById<TextView>(R.id.text).showOrHide(row.entry.text)
            view.setOnClickListener { tap(row) }
            view.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) waitForSecondTap(row)
                false
            }
            view.findViewById<View>(R.id.options).apply {
                contentDescription = activity.getString(R.string.notification_options, row.label)
                setOnClickListener { showOptions(row) }
            }
        }

        private fun TextView.showOrHide(value: String) {
            text = value
            visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
        }
    }
}
