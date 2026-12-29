package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Date

/** The page to the left of the home page: all notifications, with the important ones first. */
class NotificationsPage(private val activity: Activity, private val home: HomeScreen, private val host: HomeScreen.Host) {
    private class Row(val entry: NotificationEntry, val app: AppEntry?, val label: String, val isExpanded: Boolean)

    private val message: View = activity.findViewById(R.id.notification_message)
    private val messageText: TextView = activity.findViewById(R.id.notification_message_text)
    private val allow: View = activity.findViewById(R.id.allow_notifications)
    private val list: RecyclerView = activity.findViewById(R.id.notification_list)
    private val expandAll: ImageView = activity.findViewById(R.id.expand_all)
    private val adapter = Adapter()

    /** Keys of notifications that the user expanded, or collapsed when all are expanded. */
    private val toggled = mutableSetOf<String>()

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
        expandAll.setOnClickListener {
            toggled.clear()
            home.update { it.copy(expandNotifications = !it.expandNotifications) }
        }
        activity.findViewById<View>(R.id.manage_notifications).setOnClickListener {
            activity.startActivity(Intent(activity, NotificationAppsActivity::class.java))
        }
    }

    fun render() {
        val apps = host.appList
        toggled.retainAll(Notifications.all.map { it.key }.toSet())
        val rows = visibleNotifications(Notifications.all, home.config).map {
            val app = apps?.byPackage?.get(it.app)
            Row(it, app, app?.label ?: it.appName ?: it.app.name, home.config.expandNotifications != it.key in toggled)
        }
        adapter.show(rows)
        val expanded = home.config.expandNotifications
        expandAll.setImageResource(if (expanded) R.drawable.ic_collapse_all else R.drawable.ic_expand_all)
        expandAll.contentDescription = activity.getString(if (expanded) R.string.collapse_all else R.string.expand_all)
        val allowed = Notifications.isConnected || NotificationListener.isAllowed(activity)
        message.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        messageText.setText(if (allowed) R.string.no_notifications else R.string.notification_access_needed)
        allow.visibility = if (allowed) View.GONE else View.VISIBLE
    }

    private fun toggle(row: Row) {
        val key = row.entry.key
        if (!toggled.remove(key)) toggled += key
        render()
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
        if (send(intent) && row.entry.autoCancel) Notifications.dismiss(row.entry)
    }

    private fun send(intent: PendingIntent, extra: Intent? = null) = try {
        intent.send(activity, 0, extra, null, null, null, allowActivityStart())
        true
    } catch (_: PendingIntent.CanceledException) {
        activity.toast(R.string.launch_failed)
        false
    }

    /** The app itself updates or removes the notification afterwards. */
    private fun run(action: NotificationAction, row: Row) {
        val input = action.input
        if (input == null) {
            send(action.intent)
            return
        }
        val dialog = AlertDialog.Builder(activity).setTitle(row.entry.title.ifEmpty { row.label })
        if (!input.allowFreeFormInput) {
            dialog.setItems(input.choices) { _, choice -> answer(action, input, input.choices[choice]) }.show()
            return
        }
        val content = View.inflate(dialog.context, R.layout.dialog_reply, null)
        val text = content.findViewById<EditText>(R.id.reply)
        text.hint = input.label
        // It would stay open for the page below.
        fun hideKeyboard() = activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(text.windowToken, 0)
        dialog.setView(content)
            .setNegativeButton(android.R.string.cancel) { _, _ -> hideKeyboard() }
            .setPositiveButton(action.title) { _, _ ->
                hideKeyboard()
                answer(action, input, text.text)
            }
        dialog.create().apply {
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            setCanceledOnTouchOutside(false) // The text would be lost.
            show()
            val send = getButton(DialogInterface.BUTTON_POSITIVE)
            send.isEnabled = false
            text.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { send.isEnabled = s.isNotBlank() }
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
            })
            text.requestFocus()
        }
    }

    private fun answer(action: NotificationAction, input: RemoteInput, text: CharSequence) {
        val extra = Intent()
        RemoteInput.addResultsToIntent(arrayOf(input), extra, Bundle().apply { putCharSequence(input.resultKey, text.toString()) })
        if (Build.VERSION.SDK_INT >= 28) {
            RemoteInput.setResultsSource(
                extra, if (input.allowFreeFormInput) RemoteInput.SOURCE_FREE_FORM_INPUT else RemoteInput.SOURCE_CHOICE
            )
        }
        send(action.intent, extra)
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
                        old[a].isExpanded == new[b].isExpanded && old[a].app === new[b].app && old[a].label == new[b].label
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
            view.findViewById<TextView>(R.id.text).apply {
                maxLines = if (row.isExpanded) MAX_LINES else COLLAPSED_LINES
                showOrHide(if (row.isExpanded) row.entry.longText else row.entry.text)
            }
            view.setOnClickListener { tap(row) }
            view.setOnLongClickListener {
                showOptions(row)
                true
            }
            view.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) waitForSecondTap(row)
                false
            }
            view.findViewById<ImageView>(R.id.expand).apply {
                rotation = if (row.isExpanded) 180f else 0f
                contentDescription = activity.getString(if (row.isExpanded) R.string.collapse else R.string.expand, row.label)
                setOnClickListener { toggle(row) }
            }
            view.findViewById<View>(R.id.more).visibility = if (row.isExpanded) View.VISIBLE else View.GONE
            view.findViewById<ViewGroup>(R.id.actions).apply {
                removeAllViews()
                for (action in row.entry.actions) {
                    val button = LayoutInflater.from(context).inflate(R.layout.item_notification_action, this, false) as TextView
                    button.text = action.title
                    button.setOnClickListener { run(action, row) }
                    addView(button)
                }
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

    private companion object {
        const val COLLAPSED_LINES = 2

        /** Of an expanded notification; the rest is in the app. */
        const val MAX_LINES = 12
    }
}
