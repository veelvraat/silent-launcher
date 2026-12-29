package io.github.veelvraat.silentlauncher

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.app.TimePickerDialog
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.util.concurrent.TimeUnit

class NotificationsTest : LauncherTest() {
    private val store = ConfigStore(context)
    private val workspace get() = activity.findViewById<Workspace>(R.id.workspace)
    private val shown get() = activity.findViewById<RecyclerView>(R.id.notification_list)
    private val mapy = PackageId("app.mapy", PERSONAL)
    private val radio = PackageId("app.radio", PERSONAL)

    @After fun forget() {
        Notifications.onChanged = null
        Notifications.connect(null, emptyList())
    }

    private fun entry(app: PackageId, title: String, time: Long, group: String = title, summary: Boolean = false) =
        NotificationEntry(title, app, title, "Treść: $title", time, group, summary)

    private fun allow() = Settings.Secure.putString(
        context.contentResolver, "enabled_notification_listeners",
        "other/.Service:" + ComponentName(context, NotificationListener::class.java).flattenToString(),
    )

    private fun startWithIcons() {
        val icons = listOf("Mapy" to PERSONAL, "Radio" to PERSONAL, "Mapy" to WORK).mapIndexed { x, (name, profile) ->
            AppItem(AppId("app.${normalize(name)}/Main", profile), name, x, 0)
        }
        store.save(LauncherConfig(pages = listOf(Page(icons), Page())))
        start()
    }

    private fun swipeRight() {
        fun send(action: Int, x: Float) = activity.dispatchTouchEvent(
            MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), action, x, 900f, 0)
        )
        send(MotionEvent.ACTION_DOWN, 100f)
        for (x in 150..700 step 50) send(MotionEvent.ACTION_MOVE, x.toFloat())
        send(MotionEvent.ACTION_UP, 700f)
        idle()
    }

    private fun badge(x: Int) = workspace.page(0).getChildAt(x).findViewById<BadgedIconView>(R.id.icon).badge
    private fun row(i: Int) = shown.findViewHolderForAdapterPosition(i)!!.itemView
    private fun titles() = (0 until shown.adapter!!.itemCount).map { row(it).findViewById<TextView>(R.id.title).text }

    private fun choose(row: Int, option: Int) {
        row(row).performLongClick()
        idle()
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(option)
        idle()
    }

    @Test fun badgesCountNotificationsPerProfile() {
        addWorkProfile()
        startWithIcons()
        assertEquals(listOf(0, 0, 0), (0..2).map(::badge))
        Notifications.put(entry(mapy, "a", 1))
        Notifications.put(entry(mapy, "b", 2))
        Notifications.put(entry(PackageId("app.mapy", WORK), "c", 3))
        assertEquals(listOf(2, 0, 1), (0..2).map(::badge))
        assertEquals("Mapy, 2 powiadomienia", workspace.page(0).getChildAt(0).contentDescription)
        assertEquals("Mapy, Praca, 1 powiadomienie", workspace.page(0).getChildAt(2).contentDescription)
        for (i in 1..120) Notifications.put(entry(radio, "r$i", 3))
        screenshot("badges")
        Notifications.remove("a")
        assertEquals(1, badge(0))
        Notifications.update { it.copy(canBadge = false) }
        assertEquals(0, badge(0))
        // Counted again after the launcher was in the background.
        controller.pause().stop()
        Notifications.put(entry(mapy, "d", 5))
        controller.restart().start().resume()
        idle()
        assertEquals(1, badge(0))
    }

    @Test fun groupSummariesCountOnlyWhenAlone() {
        val all = listOf(
            entry(mapy, "s", 1, "g", summary = true), entry(mapy, "a", 2, "g"), entry(mapy, "b", 3, "g"),
            entry(radio, "alone", 4, "h", summary = true),
        )
        assertEquals(listOf("alone", "b", "a"), visibleNotifications(all, LauncherConfig()).map { it.title })
    }

    @Test fun listIsLeftOfTheFirstPageAndHomeReturns() {
        startWithIcons()
        swipeRight()
        assertTrue(workspace.showsNotifications)
        swipeRight() // There is nothing further.
        assertTrue(workspace.showsNotifications)
        screenshot("notifications-access")
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.allow_notifications).visibility)
        activity.findViewById<View>(R.id.allow_notifications).performClick()
        assertTrue(shadowOf(activity).nextStartedActivity.action!!.contains("NOTIFICATION_LISTENER"))
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        idle()
        assertEquals(0, workspace.currentPage)
        // The drawer opens from here too. Back closes one thing at a time.
        swipeRight()
        swipe(1200f, 1100f)
        assertTrue(drawerVisible)
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        assertFalse(drawerVisible)
        assertTrue(workspace.showsNotifications)
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        assertEquals(0, workspace.currentPage)
        activity.recreate()
        idle()
    }

    @Test fun notificationIsHiddenUntilATime() {
        val service = mock(NotificationListener::class.java)
        allow()
        startWithIcons()
        Notifications.connect(service, listOf(entry(mapy, "a", 1)))
        swipeRight()
        val hour = 3_600_000L
        fun items() = shadowOf(ShadowAlertDialog.getLatestAlertDialog()).items.map { it.toString() }
        /** What the service was asked for by the last choice. */
        fun hiddenFor(action: () -> Unit): Long {
            clearInvocations(service)
            choose(0, 3)
            action()
            idle()
            return mockingDetails(service).invocations.single { it.method.name == "snoozeNotification" }
                .also { assertEquals("a", it.getArgument<String>(0)) }.getArgument(1)
        }
        fun hideFor(option: Int) = hiddenFor { shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(option) }
        fun pick(hourOfDay: Int, minute: Int) = hiddenFor {
            shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(items().lastIndex)
            idle()
            val picker = ShadowDialog.getLatestDialog() as TimePickerDialog
            picker.updateTime(hourOfDay, minute)
            picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        assertEquals(hour.toDouble(), hideFor(0).toDouble(), 5000.0)
        assertEquals(4 * hour.toDouble(), hideFor(1).toDouble(), 5000.0)
        assertTrue(hideFor(2) in 7 * hour..33 * hour)
        choose(0, 3)
        assertEquals(listOf("+1 godzina", "+4 godziny", "Jutro rano, 08:00", "Inna godzina…"), items())

        for ((h, m) in listOf(6 to 15, 18 to 30, 6 to 15, 21 to 0)) assertTrue(pick(h, m) in 0..25 * hour)
        assertEquals("the last two, each once", listOf(LocalTime.of(21, 0), LocalTime.of(6, 15)), store.load().hideTimes)
        choose(0, 3)
        assertEquals(6, items().size)
        assertEquals(listOf("21:00", "06:15"), items().subList(3, 5).map { it.removePrefix("Jutro, ") })
        assertTrue(hideFor(3) in 0..25 * hour)
    }

    @Test fun appsAreMarkedImportantHiddenAndRestored() {
        allow()
        startWithIcons()
        Notifications.put(entry(mapy, "stare", 1))
        Notifications.put(entry(radio, "nowe", 2))
        swipeRight()
        assertEquals(listOf("nowe", "stare"), titles())
        choose(1, 1)
        assertEquals(listOf("stare", "nowe"), titles())
        screenshot("notifications")
        choose(1, 2)
        assertEquals(listOf("stare"), titles())
        assertEquals(0, badge(1))
        assertEquals(
            listOf(NotificationRule(mapy, "Mapy", true), NotificationRule(radio, "Radio", false)),
            store.load().notificationRules,
        )
        choose(0, 0)
        val settings = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        assertEquals("app.mapy", settings.getStringExtra(Settings.EXTRA_APP_PACKAGE))

        controller.pause().stop()
        val settingsScreen = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        settingsScreen.pause().stop()
        val screen = Robolectric.buildActivity(NotificationAppsActivity::class.java).setup().get()
        val apps = screen.findViewById<RecyclerView>(R.id.list)
        val deadline = System.nanoTime() + 20_000_000_000
        while (apps.adapter!!.itemCount < 6 && System.nanoTime() < deadline) { Thread.sleep(10); idle() }
        fun labels() = (0..4).map {
            apps.findViewHolderForAdapterPosition(it)!!.itemView.findViewById<TextView>(R.id.label).text.toString()
        }
        assertEquals(listOf("Ważne", "Mapy", "Nieważne (ukryte)", "Radio", "Pozostałe aplikacje"), labels())
        apps.findViewHolderForAdapterPosition(3)!!.itemView.performClick()
        idle()
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(1)
        idle()
        assertEquals(listOf(NotificationRule(mapy, "Mapy", true)), store.load().notificationRules)

        // The settings screen must not bring the old rule back.
        settingsScreen.restart().start().resume()
        settingsScreen.get().findViewById<android.widget.Switch>(R.id.show_labels).isChecked = false
        controller.restart().start().resume()
        idle()
        assertEquals(1, store.load().notificationRules.size)
        assertEquals(listOf("stare", "nowe"), titles())
        assertEquals(1, badge(1))
    }

    @Test fun tapOpensTheNotification() {
        startWithIcons()
        val intent = PendingIntent.getActivity(context, 0, Intent("open.it"), PendingIntent.FLAG_IMMUTABLE)
        Notifications.put(entry(mapy, "a", 2).copy(open = intent))
        Notifications.put(entry(radio, "b", 1))
        swipeRight()
        row(0).performClick()
        idle()
        assertEquals("open.it", shadowOf(context as android.app.Application).nextStartedActivity.action)
        assertTrue(launcherApps.started.isEmpty())
        row(1).performClick() // Has nothing to open, so the app starts.
        idle()
        assertEquals("app.radio", launcherApps.started.single().first.packageName)
    }

    @Test fun arrowExpandsANotification() {
        startWithIcons()
        val long = "Pierwsza linia\n" + "bardzo długi tekst ".repeat(12)
        val first = entry(mapy, "a", 2).copy(text = long.take(180), longText = long)
        Notifications.put(first)
        Notifications.put(entry(radio, "b", 1))
        swipeRight()
        fun arrow(i: Int) = row(i).findViewById<View>(R.id.expand)
        fun expanded() = (0..1).map { row(it).findViewById<View>(R.id.more).visibility == View.VISIBLE }
        fun text() = row(0).findViewById<TextView>(R.id.text).text.toString()
        assertEquals(listOf(false, false), expanded())
        assertEquals(long.take(180), text())
        assertEquals(2, row(0).findViewById<TextView>(R.id.text).maxLines)
        screenshot("notification-long")
        assertEquals("Rozwiń: Mapy", arrow(0).contentDescription)
        arrow(0).performClick()
        idle()
        assertEquals(listOf(true, false), expanded())
        assertEquals(long, text())
        assertEquals("Zwiń: Mapy", arrow(0).contentDescription)
        screenshot("notification-expanded")
        row(0).findViewById<View>(R.id.options).performClick()
        idle()
        assertEquals("Mapy", shadowOf(ShadowAlertDialog.getLatestAlertDialog()).title)
        // It stays so when its app changes it, but a later one with the same key starts anew.
        Notifications.put(first.copy(title = "zmieniony"))
        idle()
        assertEquals(listOf(true, false), expanded())
        Notifications.remove("a")
        idle()
        Notifications.put(first)
        idle()
        assertEquals(listOf(false, false), expanded())

        // The button at the top changes all, also those changed one by one, and is remembered.
        val all = activity.findViewById<View>(R.id.expand_all)
        arrow(0).performClick()
        idle()
        assertEquals("Rozwiń wszystkie", all.contentDescription)
        all.performClick()
        idle()
        assertEquals("Zwiń wszystkie", all.contentDescription)
        assertTrue(store.load().expandNotifications)
        screenshot("notification-all")
        assertEquals(listOf(true, true), expanded())
        arrow(1).performClick()
        idle()
        assertEquals(listOf(true, false), expanded())
        all.performClick()
        idle()
        assertEquals(listOf(false, false), expanded())
        assertFalse(store.load().expandNotifications)
        assertTrue(launcherApps.started.isEmpty())
    }

    private fun reply(vararg choices: String, free: Boolean = true) =
        RemoteInput.Builder("answer").setLabel("Wiadomość").setChoices(choices).setAllowFreeFormInput(free).build()

    @Test fun buttonsOfANotificationWork() {
        startWithIcons()
        val service = mock(NotificationListener::class.java)
        fun intent(name: String) = PendingIntent.getBroadcast(
            context, 0, Intent(name), if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        )
        val sent = mutableListOf<Intent>()
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) { sent += intent }
        }
        val names = android.content.IntentFilter().apply { listOf("read", "reply", "pick").forEach(::addAction) }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver, names, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        Notifications.connect(service, listOf(
            entry(mapy, "Anna", 2).copy(actions = listOf(
                NotificationAction("Oznacz jako przeczytane", intent("read")),
                NotificationAction("Odpowiedz", intent("reply"), reply()),
                NotificationAction("Szybka odpowiedź", intent("pick"), reply("Tak", "Nie", free = false)),
            )),
            entry(radio, "b", 1),
        ))
        swipeRight()
        screenshot("notification-collapsed")
        row(0).findViewById<View>(R.id.expand).performClick()
        idle()
        val buttons = row(0).findViewById<ViewGroup>(R.id.actions)
        screenshot("notification-actions")
        assertEquals(3, buttons.childCount)
        assertTrue("in the next line", buttons.getChildAt(2).top >= buttons.getChildAt(0).bottom)
        assertTrue((0..2).all { buttons.getChildAt(it).right <= buttons.width })

        buttons.getChildAt(0).performClick()
        idle()
        assertEquals("read", sent.removeAt(0).action)

        buttons.getChildAt(1).performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("Anna", shadowOf(dialog).title)
        val send = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val text = dialog.findViewById<EditText>(R.id.reply)
        assertEquals("Wiadomość", text.hint)
        assertFalse(send.isEnabled)
        text.setText("Już jadę")
        assertTrue(send.isEnabled)
        send.performClick()
        idle()
        val answer = sent.removeAt(0)
        assertEquals("reply", answer.action)
        assertEquals("Już jadę", RemoteInput.getResultsFromIntent(answer).getCharSequence("answer"))

        buttons.getChildAt(2).performClick()
        idle()
        shadowOf(ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(1)
        idle()
        assertEquals("Nie", RemoteInput.getResultsFromIntent(sent.single()).getCharSequence("answer"))
        verifyNoMoreInteractions(service) // The app decides what happens to the notification.
        assertTrue(launcherApps.started.isEmpty())
        context.unregisterReceiver(receiver)
    }

    @Test fun doubleTapDismissesTheNotification() {
        startWithIcons()
        val service = mock(NotificationListener::class.java)
        Notifications.connect(service, listOf(
            entry(mapy, "a", 4, group = "g"), entry(mapy, "b", 3, group = "g"),
            entry(mapy, "summary", 2, group = "g", summary = true), entry(radio, "c", 1),
        ))
        swipeRight()
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 100f, 30f, 0)
        fun wait(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

        // The second tap begins in time, but ends after the limit.
        row(0).performClick()
        wait(250)
        row(0).dispatchTouchEvent(down)
        wait(150)
        row(0).performClick()
        idle()
        verify(service).cancelNotification("a")
        verifyNoMoreInteractions(service)
        Notifications.remove("a")
        idle()
        assertEquals(listOf("b", "c"), titles())

        // The last one takes the summary of its group with it.
        repeat(2) { row(0).performClick() }
        idle()
        verify(service).cancelNotification("b")
        verify(service).cancelNotification("summary")
        Notifications.remove("b")
        Notifications.remove("summary")
        idle()
        assertTrue(launcherApps.started.isEmpty())

        // Two slow taps are not a double tap.
        repeat(2) { row(0).performClick(); idle() }
        verifyNoMoreInteractions(service)
        assertEquals(2, launcherApps.started.size)
    }

    @Test fun uninstalledAppLosesItsRule() {
        store.save(LauncherConfig().withRule(mapy, "Mapy", false).withRule(radio, "Radio", true))
        start()
        launcherApps.notifyPackageRemoved("app.mapy")
        idle()
        assertEquals(listOf("Radio"), store.load().notificationRules.map { it.label })
    }

    // The service

    @Test @Config(sdk = [33, 36]) fun serviceReadsTheButtons() {
        val service = Robolectric.buildService(NotificationListener::class.java).create().get()
        val intent = PendingIntent.getBroadcast(context, 0, Intent("a"), PendingIntent.FLAG_IMMUTABLE)
        fun action(title: String?, to: PendingIntent? = intent) = Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_add), title, to)
        val picture = RemoteInput.Builder("p").setAllowFreeFormInput(false).setAllowDataType("image/png", true).build()
        val news = posted(1, "Anna")
        news.notification.actions = arrayOf(
            action(" Odpowiedz ").addRemoteInput(picture).addRemoteInput(reply()).build(),
            action("Zdjęcie").addRemoteInput(picture).build(), action("").build(), action("Nic", null).build(),
            action("Mapa").setContextual(true).build(),
        )
        service.onNotificationPosted(news, null)
        val actions = Notifications.all.single().actions
        assertEquals(listOf("Odpowiedz", "Zdjęcie"), actions.map { it.title })
        assertEquals(listOf("answer", null), actions.map { it.input?.resultKey })
    }

    private fun posted(id: Int, title: String?, user: UserHandle = Process.myUserHandle(), flags: Int = 0): StatusBarNotification {
        val notification = Notification.Builder(context, "channel").setSmallIcon(R.drawable.ic_add)
            .setContentTitle(title).setContentText("Tekst").build().apply { this.flags = this.flags or flags }
        @Suppress("DEPRECATION")
        return StatusBarNotification("app.mapy", "app.mapy", id, null, 1000, 0, 0, notification, user, 5L)
    }

    /** Not on 28, where Robolectric gives the service an empty ranking that a real system never sends. */
    @Test @Config(sdk = [33, 36]) fun serviceKeepsOnlyNotificationsThatCanBeCleared() {
        addWorkProfile()
        val service = Robolectric.buildService(NotificationListener::class.java).create().get()
        shadowOf(service).addActiveNotification(posted(1, "Stara"))
        service.onListenerConnected()
        assertTrue(Notifications.isConnected)
        service.onNotificationPosted(posted(2, "Muzyka", flags = Notification.FLAG_ONGOING_EVENT), null)
        service.onNotificationPosted(posted(3, null, user = work, flags = Notification.FLAG_AUTO_CANCEL), null)
        assertEquals(listOf("Stara", ""), Notifications.all.map { it.title })
        assertEquals(listOf(PERSONAL, WORK), Notifications.all.map { it.app.profile })
        assertEquals(listOf(false, true), Notifications.all.map { it.autoCancel })
        assertEquals("Tekst", Notifications.all.first().text)
        service.onNotificationRemoved(posted(1, "Stara"))
        assertEquals(1, Notifications.all.size)
        // It can turn into a running task.
        service.onNotificationPosted(posted(3, "Pobieranie", user = work, flags = Notification.FLAG_NO_CLEAR), null)
        assertTrue(Notifications.all.isEmpty())
        service.onListenerDisconnected()
        assertFalse(Notifications.isConnected)
    }

    @Test @Config(sdk = [33, 36]) fun detailsShowEverythingInTheNotification() {
        startWithIcons()
        val service = Robolectric.buildService(NotificationListener::class.java).create().get()
        val person = Person.Builder().setName("Anna").build()
        val open = PendingIntent.getActivity(context, 0, Intent("open.it"), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, "chat").setSmallIcon(R.drawable.ic_add)
            .setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true).setContentIntent(open)
            .setStyle(Notification.MessagingStyle(person).addMessage("Cześć\nco słychać?", 1000L, person))
            .addAction(Notification.Action.Builder(null, "Odpowiedz", open).build())
            .build()
        @Suppress("DEPRECATION")
        val sbn = StatusBarNotification(
            "app.mapy", "app.mapy", 7, "tag", 1000, 0, 0, notification, Process.myUserHandle(), 5L
        )
        shadowOf(service).addActiveNotification(sbn)
        service.onListenerConnected()
        swipeRight()
        choose(0, 4)
        val intent = shadowOf(activity).nextStartedActivity
        fun open() = Robolectric.buildActivity(NotificationDetailsActivity::class.java, intent)
        var controller = open().setup()
        var screen = controller.get()
        fun line(start: String) = screen.findViewById<ViewGroup>(R.id.details).let { list ->
            (0 until list.childCount).map { list.getChildAt(it) as TextView }.first { it.text.trim().startsWith(start) }
        }
        fun expression(i: Int) = screen.findViewById<ViewGroup>(R.id.expressions).getChildAt(i)
        fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
        screen.findViewById<View>(R.id.copy).performClick()
        val text = context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text
        for (part in listOf(
            "packageName: app.mapy", "tag: tag", "channelId: chat", "category: msg", "(AUTO_CANCEL)",
            "contentIntent: PendingIntent of ${context.packageName}", "title: Odpowiedz", "android.messages[0]",
            "text: Cześć\n      co słychać?", "sender: Anna", "Person Anna", "\n\nextras\n",
        )) assertTrue(part, part in text)

        // Tapped fields become expressions that are true for this notification.
        assertEquals(View.GONE, screen.findViewById<View>(R.id.filter).visibility)
        line("text: Cześć").performClick()
        line("category").performClick()
        line("tag").performClick()
        assertEquals("extras.android.messages[0].text~^Cześć\\nco słychać\\?$", expression(0).text(R.id.expression))
        assertEquals("Prawda dla tego powiadomienia", expression(0).text(R.id.result))
        expression(1).findViewById<View>(R.id.sign).performClick()
        assertEquals("Fałsz dla tego powiadomienia", expression(1).text(R.id.result))
        screenshot("filter", screen)
        controller = controller.recreate()
        screen = controller.get()
        assertEquals("-", expression(1).text(R.id.sign))
        expression(2).findViewById<View>(R.id.remove).performClick()

        val category = expression(1).findViewById<EditText>(R.id.expression)
        category.setText("Notification.category~(call")
        screen.findViewById<View>(R.id.add_hidden).performClick()
        assertEquals("To nie jest poprawne wyrażenie", expression(1).text(R.id.result))
        assertFalse(screen.isFinishing)
        category.setText("Notification.category~call")
        screen.findViewById<View>(R.id.add_hidden).performClick()
        assertTrue(screen.isFinishing)
        val filter = store.load().filters.single()
        assertFalse(filter.important)
        assertEquals("-Notification.category~call", filter.expressions[1].text)

        // It hides the notification, until it is removed in the settings.
        this.controller.pause().stop()
        this.controller.restart().start().resume()
        idle()
        assertEquals(0, shown.adapter!!.itemCount)
        this.controller.pause().stop()
        val settings = Robolectric.buildActivity(NotificationAppsActivity::class.java).setup().get()
        idle()
        val rows = settings.findViewById<RecyclerView>(R.id.list)
        assertEquals("Filtry: nieważne (ukryte)", rows.findViewHolderForAdapterPosition(0)!!.itemView.text(R.id.label))
        screenshot("filters", settings)
        rows.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertTrue(store.load().filters.isEmpty())
        this.controller.restart().start().resume()
        idle()
        assertEquals(1, shown.adapter!!.itemCount)

        service.cancelNotification(sbn.key)
        assertTrue(open().create().get().isFinishing)
        assertEquals("Tego powiadomienia już nie ma", ShadowToast.getTextOfLatestToast())
    }

    @Test fun nestedExtrasHavePaths() {
        val sbn = posted(1, "Tytuł")
        sbn.notification.extras.putBundle("own", Bundle().apply { putIntArray("numbers", intArrayOf(1, 2)) })
        val lines = describe(sbn, null)
        assertTrue(lines.text(), "android.title: Tytuł" in lines.text() && "own\n    numbers: [1, 2]" in lines.text())
        assertEquals("[1, 2]", lines.fields()["extras.own.numbers"])
        assertEquals("app.mapy", lines.fields()["StatusBarNotification.packageName"])
    }

    @Test @Config(sdk = [33, 36]) fun rankingIsFilteredAndFollowsTheSystem() {
        allow()
        startWithIcons()
        fun ranking(importance: Int, channel: String?) = mock(Ranking::class.java).also {
            `when`(it.importance).thenReturn(importance)
            `when`(it.channel).thenReturn(channel?.let { name -> NotificationChannel("id", name, 3) })
        }
        val fields = describe(posted(1, "a"), ranking(2, "Promocje")).fields()
        assertEquals("2 (LOW)", fields["Ranking.importance"])
        assertTrue(Expression("+Ranking.channel.name~^Promo").let { it.isValid && it.matches(fields) })
        assertEquals("extras.android.title", describe(posted(1, "a"), null).first { it.value == "a" }.path)

        store.save(store.load().copy(filters = listOf(NotificationFilter(listOf(Expression("+Ranking.importance~^[12] ")), false))))
        controller.pause().stop()
        controller.restart().start().resume()
        Notifications.put(entry(mapy, "a", 1).copy(fields = mapOf("Ranking.importance" to "3 (DEFAULT)")))
        swipeRight()
        assertEquals(listOf("a"), titles())
        Notifications.update { it.copy(fields = mapOf("Ranking.importance" to "2 (LOW)")) }
        idle()
        assertEquals(0, shown.adapter!!.itemCount)
    }

    @Test fun expressions() {
        val fields = mapOf("extras.android.title" to "Wyprzedaż (-50%)\nteraz", "Notification.category" to "promo")
        fun check(text: String) = Expression(text).let { if (it.isValid) it.matches(fields) else null }
        assertEquals(true, check("+extras.android.title~Wyprzedaż"))
        assertEquals(false, check("-extras.android.title~Wyprzedaż"))
        assertEquals(false, check("+extras.android.title~wyprzedaż"))
        assertEquals(true, check("+extras.android.title~(?i)wyprzedaż.*50%"))
        assertEquals(false, check("+Notification.category~^pro$"))
        assertEquals("missing", false, check("+extras.android.text~"))
        assertEquals("missing", true, check("-extras.android.text~"))
        for (text in listOf("", "+", "extras.a~b", "+extras.a", "+extras.~b", "+extras~b", "+Other.rank~1", "+extras.a~(b")) {
            assertEquals(text, null, check(text))
        }
        for (value in listOf("a.b|c\\d [x] {1} (?) ^$ *+\nend", "", "y".repeat(59) + "😀 long")) {
            val expression = Expression.forValue("extras.a", value)
            assertTrue(expression.text, expression.isValid && expression.matches(mapOf("extras.a" to value)))
            assertFalse(expression.text, expression.matches(mapOf("extras.a" to "z$value")))
        }
    }

    @Test fun filtersWinOverAppsAndImportantOnesOverTheRest() {
        fun of(app: PackageId, title: String, time: Long) = entry(app, title, time).copy(fields = mapOf("extras.t" to title))
        val all = listOf(of(mapy, "a", 1), of(mapy, "b", 2), of(radio, "c", 3), of(radio, "both", 4), of(radio, "d", 5))
        fun filter(important: Boolean, vararg all: String) = NotificationFilter(all.map(::Expression), important)
        val config = LauncherConfig(filters = listOf(
            filter(true, "+extras.t~a"), filter(false, "+extras.t~c"), filter(true, "+extras.t~both"),
            filter(false, "+extras.t~both"), filter(false, "+extras.t~d", "-extras.t~d"), filter(false), filter(false, "+extras.t~(d"),
        )).withRule(mapy, "Mapy", false)
        assertEquals(listOf("both", "a", "d"), visibleNotifications(all, config).map { it.title })
        assertEquals(mapOf(mapy to 1, radio to 2), badgeCounts(all, config))
    }

    @Test fun accessIsReadFromTheSystemSetting() {
        assertFalse(NotificationListener.isAllowed(context))
        allow()
        assertTrue(NotificationListener.isAllowed(context))
    }
}
