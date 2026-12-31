package io.github.veelvraat.silentlauncher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.UserHandle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowAppWidgetHost
import org.robolectric.shadows.ShadowAppWidgetManager
import org.robolectric.shadows.ShadowChoreographer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.robolectric.shadows.ShadowPopupMenu
import org.robolectric.util.ReflectionHelpers

/** Robolectric does not support binding for a profile. */
@Implements(AppWidgetManager::class)
class FakeWidgetManager : ShadowAppWidgetManager() {
    var bindingAllowed = true

    @Implementation
    fun bindAppWidgetIdIfAllowed(id: Int, user: UserHandle, provider: ComponentName, options: Bundle?): Boolean {
        if (bindingAllowed) addBoundWidget(id, getInstalledProvidersForProfile(user).first { it.provider == provider })
        return bindingAllowed
    }
}

/** Robolectric always hands out id 0, which a real system never does. Like there, all hosts of the app share the widgets. */
@Implements(AppWidgetHost::class)
class FakeWidgetHost : ShadowAppWidgetHost() {
    @Implementation override fun allocateAppWidgetId() = ((ids.maxOrNull() ?: 0) + 1).also(ids::add)
    @Implementation fun deleteAppWidgetId(id: Int) { ids.remove(id) }
    @Implementation fun getAppWidgetIds() = ids.toIntArray()

    companion object { val ids = mutableListOf<Int>() }
}

@Config(shadows = [FakeLauncherApps::class, FakeWidgetManager::class, FakeWidgetHost::class])
class HomeScreenTest : LauncherTest() {
    init { FakeWidgetHost.ids.clear() }

    private val store = ConfigStore(context)
    private val config get() = store.load()
    private val workspace get() = activity.findViewById<Workspace>(R.id.workspace)
    private val pages get() = activity.findViewById<RecyclerView>(R.id.pages)
    private val editorVisible get() = activity.findViewById<View>(R.id.editor).visibility == View.VISIBLE

    private fun app(name: String, x: Int, y: Int, profile: String = PERSONAL) =
        AppItem(AppId("app.${normalize(name)}/Main", profile), name, x, y)

    private fun startWith(vararg pages: List<HomeItem>) {
        store.save(LauncherConfig(pages = pages.map(::Page)))
        start()
    }

    private fun send(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
        activity.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** The middle of a cell on the visible page, in window coordinates. */
    private fun cell(x: Int, y: Int): Pair<Float, Float> {
        val origin = workspace.windowPosition()
        val page = workspace.current()
        return origin[0] + (x + .5f) * page.cellWidth to origin[1] + (y + .5f) * page.cellHeight
    }

    private fun pressLong(at: Pair<Float, Float>) {
        send(MotionEvent.ACTION_DOWN, at.first, at.second)
        pass(ViewConfiguration.getLongPressTimeout() + 50L)
    }

    private fun moveTo(at: Pair<Float, Float>) = send(MotionEvent.ACTION_MOVE, at.first, at.second)
    private fun release(at: Pair<Float, Float>) { send(MotionEvent.ACTION_UP, at.first, at.second); idle() }

    private fun drag(from: Pair<Float, Float>, to: Pair<Float, Float>) {
        pressLong(from)
        moveTo((from.first + to.first) / 2 to (from.second + to.second) / 2)
        moveTo(to)
        release(to)
    }

    private fun openEditor() { val at = cell(3, 5); pressLong(at); release(at) }

    // First start

    private val welcome get() = activity.findViewById<View>(R.id.welcome)

    private fun handle(intent: Intent, packageName: String) = shadowOf(context.packageManager).addResolveInfoForIntent(
        intent, android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply { this.packageName = packageName; name = "Handler" }
        },
    )

    private fun installDefaults() {
        handle(Intent(Intent.ACTION_DIAL), "app.telefon")
        handle(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", "", null)), "app.wiadomosci")
        handle(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "app.aparat")
    }

    @Test fun firstStartShowsBasicAppsAndACard() {
        installDefaults()
        start()
        screenshot("welcome")
        // There is no browser on this phone.
        val expected = listOf(app("Telefon", 0, 5), app("Wiadomości", 1, 5), app("Aparat", 2, 5))
        assertEquals(expected, config.pages.single().items)
        assertEquals(View.VISIBLE, welcome.visibility)

        openEditor()
        assertEquals(View.INVISIBLE, welcome.visibility)
        @Suppress("DEPRECATION") activity.onBackPressed()
        assertEquals(View.VISIBLE, welcome.visibility)
        workspace.scrollTo(100, 0)
        assertEquals("moves with the page", -100f, welcome.translationX)

        welcome.findViewById<View>(R.id.welcome_guide).performClick()
        assertEquals("https://veelvraat.github.io/silent-launcher/pl/", shadowOf(activity).nextStartedActivity.dataString)
        welcome.findViewById<View>(R.id.welcome_close).performClick()
        assertEquals(View.GONE, welcome.visibility)

        // Neither comes back, even when everything was removed.
        store.save(LauncherConfig())
        start()
        assertEquals(View.GONE, welcome.visibility)
        assertTrue(config.pages.single().items.isEmpty())
    }

    private fun makeDefault() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            shadowOf(context.getSystemService(android.app.role.RoleManager::class.java))
                .addHeldRole(android.app.role.RoleManager.ROLE_HOME)
        } else {
            handle(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), context.packageName)
        }
    }

    @Test fun offersToBecomeTheDefaultLauncher() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            handle(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "app.inny")
        }
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val inSettings = controller.get().findViewById<View>(R.id.set_default)
        start()
        val onCard = welcome.findViewById<View>(R.id.welcome_default)
        for (button in listOf(onCard, inSettings)) assertEquals(View.VISIBLE, button.visibility)
        onCard.performClick()
        assertEquals(android.provider.Settings.ACTION_HOME_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        inSettings.performClick()
        assertEquals(android.provider.Settings.ACTION_HOME_SETTINGS, shadowOf(controller.get()).nextStartedActivity.action)
    }

    @Test fun defaultLauncherIsNotAskedAgain() {
        makeDefault()
        start()
        assertEquals(View.VISIBLE, welcome.visibility)
        assertEquals(View.GONE, welcome.findViewById<View>(R.id.welcome_default).visibility)
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertEquals(View.GONE, settings.findViewById<View>(R.id.set_default).visibility)
    }

    @Test fun gesturesWorkOnTheCard() {
        installDefaults()
        start()
        val at = welcome.windowPosition().let { it[0] + 100f to it[1] + 100f }
        send(MotionEvent.ACTION_DOWN, at.first, at.second)
        for (x in 50..500 step 50) { pass(16); send(MotionEvent.ACTION_MOVE, at.first + x, at.second) }
        release(at.first + 500 to at.second)
        assertTrue(workspace.showsNotifications)
        assertEquals(workspace.width.toFloat(), welcome.translationX)
        workspace.showPage(0, animate = false)
        pressLong(at)
        release(at)
        assertTrue(editorVisible)
    }

    @Test @Config(qualifiers = "pl-rPL-w891dp-h411dp-land-xhdpi") fun cardLeavesRoomForTheIconsOnALowScreen() {
        installDefaults()
        start()
        screenshot("welcome-low")
        val icon = workspace.current().getChildAt(0).findViewById<View>(R.id.icon)
        assertTrue(welcome.windowPosition()[1] + welcome.height <= icon.windowPosition()[1])
        resize("+w777dp-h932dp-port")
        screenshot("welcome-wide")
        assertEquals(View.VISIBLE, welcome.visibility)
    }

    @Test fun existingLayoutGetsNoStartScreen() {
        installDefaults()
        startWith(listOf(app("Mapy", 0, 0)))
        assertEquals(View.GONE, welcome.visibility)
        assertEquals(listOf(app("Mapy", 0, 0)), config.pages.single().items)
    }

    @Test fun settingsLinkToTheGuide() {
        val settings = org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.findViewById<View>(R.id.guide).performClick()
        assertEquals("https://veelvraat.github.io/silent-launcher/pl/", shadowOf(settings).nextStartedActivity.dataString)
    }

    @Test fun settingsOpenWhatsNew() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val numbers = settings.findViewById<View>(R.id.version_numbers)
        assertEquals(View.GONE, numbers.visibility)
        settings.findViewById<View>(R.id.version).performClick()
        assertEquals(View.VISIBLE, numbers.visibility)
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals("Nazwa wersji: ${info.versionName}", settings.findViewById<TextView>(R.id.version_name).text)
        assertEquals("Kod wersji: ${info.versionCode}", settings.findViewById<TextView>(R.id.version_code).text)
        settings.findViewById<View>(R.id.version).performClick()
        assertEquals(View.GONE, numbers.visibility)
        val row = settings.findViewById<TextView>(R.id.whats_new)
        assertEquals(View.VISIBLE, row.visibility)
        assertEquals("Co nowego", row.text)
        val system = settings.findViewById<View>(R.id.guide).parent as android.view.ViewGroup
        assertTrue(system.indexOfChild(row) > system.indexOfChild(settings.findViewById(R.id.version_numbers)))
        row.performClick()
        assertEquals(WhatsNewActivity::class.java.name, shadowOf(settings).nextStartedActivity.component!!.className)
        val screen = Robolectric.buildActivity(WhatsNewActivity::class.java).setup().get()
        val notes = screen.findViewById<android.widget.LinearLayout>(R.id.whats_new_notes)
        val shown = (0 until notes.childCount).map { (notes.getChildAt(it) as TextView).text.toString() }
        assertEquals(context.resources.getStringArray(R.array.whats_new).toList(), shown)
    }

    @Test fun iconLaunchesAppAndMissingAppDoesNot() {
        startWith(listOf(app("Mapy", 0, 0), app("Nieznana", 1, 0)))
        val (x, y) = cell(0, 0)
        send(MotionEvent.ACTION_DOWN, x, y)
        pass(20)
        release(x to y)
        assertEquals("app.mapy", launcherApps.started.single().first.packageName)
        val (x2, y2) = cell(1, 0)
        send(MotionEvent.ACTION_DOWN, x2, y2)
        pass(20)
        release(x2 to y2)
        assertEquals(1, launcherApps.started.size)
    }

    @Test fun iconsMoveAndMakeRoom() {
        startWith(listOf(app("Mapy", 0, 0), app("Radio", 2, 2)))
        drag(cell(0, 0), cell(2, 2))
        val items = config.pages[0].items
        assertTrue(app("Mapy", 2, 2) in items)
        assertEquals(2, items.size)
        assertFalse(items[0].overlaps(items[1]))
        assertTrue(launcherApps.started.isEmpty())
    }

    @Test fun iconIsRemovedWhenDroppedAtTheTop() {
        startWith(listOf(app("Mapy", 0, 2), app("Radio", 2, 2)))
        val origin = workspace.windowPosition()
        drag(cell(0, 2), 300f to origin[1] + 10f)
        assertEquals(listOf(app("Radio", 2, 2)), config.pages[0].items)
    }

    @Test fun holdingAtTheEdgeTurnsPages() {
        startWith(listOf(app("Mapy", 0, 0)), emptyList(), emptyList())
        val from = cell(0, 0)
        val edge = workspace.width - 5f to cell(3, 3).second
        pressLong(from)
        moveTo(edge)
        pass(300)
        assertEquals(0, workspace.currentPage)
        pass(300)
        assertEquals(1, workspace.currentPage)
        pass(1000)
        assertEquals(2, workspace.currentPage)
        pass(3000) // There is no page 4.
        val target = cell(1, 3)
        moveTo(target)
        screenshot("drag")
        release(target)
        assertEquals(listOf(Page(), Page(), Page(listOf(app("Mapy", 1, 3)))), config.pages)
    }

    @Test fun swipeSidewaysChangesPageAndUpStillOpensDrawer() {
        startWith(listOf(app("Mapy", 0, 0)), emptyList())
        val (x, y) = cell(3, 3)
        send(MotionEvent.ACTION_DOWN, x, y)
        for (i in 1..10) { pass(16); moveTo(x - i * 50 to y - i * 8) }
        release(x - 500 to y - 80)
        assertEquals(1, workspace.currentPage)
        assertFalse(drawerVisible)
        assertFalse(editorVisible)
        swipe(1200f, 1100f)
        assertTrue(drawerVisible)
    }

    @Test fun homeReturnsToTheFirstPageAndBackDoesNot() {
        startWith(listOf(app("Mapy", 0, 0)), emptyList(), emptyList())
        fun home() { controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)); idle() }
        fun openLastPage() { workspace.showPage(2, animate = false); idle() }

        openLastPage()
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        assertEquals(2, workspace.currentPage)
        home()
        assertEquals(0, workspace.currentPage)
        assertEquals(0, workspace.scrollX)

        openLastPage()
        openEditor()
        assertTrue(editorVisible)
        home()
        assertFalse(editorVisible)
        assertEquals(0, workspace.currentPage)

        // From another app.
        openLastPage()
        controller.pause().stop()
        home()
        controller.restart().start().resume()
        idle()
        assertEquals(0, workspace.currentPage)
        assertEquals(0, workspace.scrollX)
    }

    @Test fun longPressInDrawerAddsAppToPage() {
        addWorkProfile()
        startWith(emptyList())
        swipe(1200f, 700f)
        search.setText("poczta")
        idle()
        val icon = list.findViewHolderForAdapterPosition(0)!!.itemView
        val at = icon.windowPosition().let { it[0] + icon.width / 2f to it[1] + icon.height / 2f }
        pressLong(at)
        assertTrue("a menu until the finger moves", drawerVisible)
        assertTrue(ShadowPopupMenu.getLatestPopupMenu().menu.getItem(0).isEnabled)
        val target = cell(2, 4)
        moveTo(target)
        pass(500)
        assertFalse(drawerVisible)
        moveTo(target)
        release(target)
        assertEquals(listOf(app("Poczta", 2, 4, WORK)), config.pages[0].items)
        assertTrue(launcherApps.started.isEmpty())
    }

    private val menuItems get() = ShadowPopupMenu.getLatestPopupMenu().menu
        .let { menu -> (0 until menu.size()).map { menu.getItem(it).title.toString() } }

    /** What a tap does; the items have no ids to find them by. */
    private fun pick(position: Int) {
        ReflectionHelpers.callInstanceMethod<Boolean>(ShadowPopupMenu.getLatestPopupMenu().menu.getItem(position), "invoke")
    }

    private fun menuIsOpen() = shadowOf(ShadowPopupMenu.getLatestPopupMenu()).isShowing

    @Test fun holdingAnIconShowsItsShortcuts() {
        addShortcut("Anna", 1)
        val second = addShortcut("Bartek", 0)
        addShortcut("Nowa wiadomość", 0, fixed = true)
        startWith(listOf(app("Mapy", 0, 0)))
        pressLong(cell(0, 0))
        release(cell(0, 0))
        assertTrue(menuIsOpen())
        assertEquals(listOf("Nowa wiadomość", "Bartek", "Anna"), menuItems)
        assertEquals(listOf(app("Mapy", 0, 0)), config.pages[0].items)
        pick(1)
        assertSame(second, launcherApps.startedShortcuts.single())
        assertEquals(1, RecentApps(context).keys().size)
        assertTrue(launcherApps.started.isEmpty())
    }

    @Test fun draggingAnIconClosesItsShortcuts() {
        addShortcut("Anna", 0)
        startWith(listOf(app("Mapy", 0, 0)))
        drag(cell(0, 0), cell(2, 2))
        assertFalse(menuIsOpen())
        assertEquals(listOf(app("Mapy", 2, 2)), config.pages[0].items)
    }

    @Test fun lockedLayoutStillShowsShortcutsAndLeadsToTheEditor() {
        addShortcut("Anna", 0)
        store.save(LauncherConfig(locked = true, pages = listOf(Page(listOf(app("Mapy", 0, 0))))))
        start()
        drag(cell(0, 0), cell(2, 2))
        assertEquals(listOf(app("Mapy", 0, 0)), config.pages[0].items)
        assertFalse(editorVisible)
        assertEquals(listOf("Anna", "Tapeta i ustawienia"), menuItems)
        pick(1)
        assertTrue(editorVisible)
    }

    @Test fun shortcutsAreMissingWithoutPermissionOrForAPausedProfile() {
        addShortcut("Anna", 0)
        startWith(listOf(app("Mapy", 0, 0)))
        launcherApps.isDefault = false
        pressLong(cell(0, 0))
        release(cell(0, 0))
        assertNull(ShadowPopupMenu.getLatestPopupMenu())
        launcherApps.isDefault = true
        launcherApps.isPaused = true
        pressLong(cell(0, 0))
        release(cell(0, 0))
        assertNull(ShadowPopupMenu.getLatestPopupMenu())
    }

    @Test fun drawerShowsShortcutsAboveUninstallAndHomeClosesThem() {
        addWorkProfile()
        val shortcut = addShortcut("Nowy list", 0, user = work)
        startWith(emptyList())
        swipe(1200f, 700f)
        search.setText("poczta")
        idle()
        list.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        assertEquals(listOf("Nowy list", "Odinstaluj"), menuItems)
        pick(0)
        assertSame(shortcut, launcherApps.startedShortcuts.single())
        list.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        assertTrue(menuIsOpen())
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        assertFalse(menuIsOpen())
    }

    // Shortcuts that apps put on the home screen

    private fun pinned(name: String, x: Int, y: Int, profile: String = PERSONAL) =
        ShortcutItem(ShortcutId(PackageId("app.chrome", profile), "id-$name"), name, x, y)

    /** Waits for the loader, too. */
    private fun settle() = repeat(10) { Thread.sleep(20); idle() }

    /** An app such as a browser asks to add a shortcut. Like the real system, this one pins it when it is accepted. */
    private fun ask(info: android.content.pm.ShortcutInfo, works: Boolean = true) =
        ask(android.content.pm.LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT, info) {
            if (works) launcherApps.pinned += info
            works
        }

    private fun ask(type: Int, info: android.os.Parcelable, accept: (Bundle?) -> Boolean): PinActivity {
        val inner = Class.forName("android.content.pm.IPinItemRequest")
        val system = java.lang.reflect.Proxy.newProxyInstance(inner.classLoader, arrayOf(inner)) { _, method, arguments ->
            when (method.name) {
                "isValid" -> true
                "getShortcutInfo" -> info as? android.content.pm.ShortcutInfo
                "getAppWidgetProviderInfo" -> info as? AppWidgetProviderInfo
                "accept" -> accept(arguments?.firstOrNull() as Bundle?)
                else -> null
            }
        }
        val request = ReflectionHelpers.callConstructor(
            android.content.pm.LauncherApps.PinItemRequest::class.java,
            ReflectionHelpers.ClassParameter(inner, system), ReflectionHelpers.ClassParameter(Int::class.java, type),
        )
        launcherApps.pinRequest = request
        return Robolectric.buildActivity(PinActivity::class.java).setup().get()
    }

    private fun PinActivity.press(button: Int) = findViewById<View>(button).performClick()

    @Test fun systemFindsTheScreenThatConfirmsShortcutsAndWidgets() {
        for (action in listOf(
            android.content.pm.LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT,
            android.content.pm.LauncherApps.ACTION_CONFIRM_PIN_APPWIDGET,
        )) {
            val found = context.packageManager.queryIntentActivities(Intent(action).setPackage(context.packageName), 0)
                .single().activityInfo
            assertEquals(PinActivity::class.java.name, found.name)
            // The system clears the task it starts this in, which must not be the launcher's.
            assertTrue(found.taskAffinity.isNullOrEmpty())
        }
    }

    private val acceptedWidgets = mutableListOf<Int>()

    private fun askForClock(works: Boolean = true) = ask(
        android.content.pm.LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET,
        AppWidgetManager.getInstance(context).getInstalledProvidersForProfile(personal).single().clone(), // Reading the request converts its sizes.
    ) {
        if (works) acceptedWidgets += it!!.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID)
        works
    }

    @Test fun appAddsAWidget() {
        installClock()
        startWith(listOf(app("Mapy", 0, 0)))
        val question = askForClock()
        screenshot("pin-widget", question)
        question.press(R.id.add)
        idle()
        assertTrue(question.isFinishing)
        val widget = config.widgets.single()
        assertEquals(listOf(widget.widgetId), acceptedWidgets)
        assertTrue(widget.w > 1)
        assertTrue(config.pages[0].items.none { it != widget && it.overlaps(widget) })
        assertTrue(workspace.current().childFor(widget) is AppWidgetHostView)
        controller.pause().stop().restart().start().resume()
        assertEquals(listOf(widget.widgetId), AppWidgetHost(context, 1).appWidgetIds.toList())
    }

    @Test fun widgetsFromABackupAreConnectedAgain() {
        installClock()
        val old = WidgetItem(AppId(clock.flattenToShortString(), PERSONAL), 5, 0, 0, 2, 2)
        val gone = WidgetItem(AppId("app.gone/.Widget", PERSONAL), 6, 2, 0, 2, 2)
        val manager = AppWidgetManager.getInstance(context)
        val host = AppWidgetHost(context, 1)
        FakeWidgetHost.ids += listOf(16, 17)
        manager.bindAppWidgetIdIfAllowed(16, personal, clock, null)
        startWith(listOf(old, gone))
        assertEquals("kept until their new ids are known", listOf(16, 17), host.appWidgetIds.toList())
        assertFalse(workspace.current().childFor(old) is AppWidgetHostView)

        fun news(hostId: Int) = Intent(AppWidgetManager.ACTION_APPWIDGET_HOST_RESTORED).setPackage(context.packageName)
            .putExtra(AppWidgetManager.EXTRA_HOST_ID, hostId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS, intArrayOf(5, 6))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(16, 17))
        assertEquals(1, context.packageManager.queryBroadcastReceivers(news(1), 0).size)
        WidgetsRestoredReceiver().onReceive(context, news(2))
        assertEquals("another host", listOf(5, 6), config.widgets.map { it.widgetId })
        WidgetsRestoredReceiver().onReceive(context, news(1))
        idle()
        assertEquals(listOf(16, 17), config.widgets.map { it.widgetId })
        assertTrue("at once", workspace.current().childFor(old.copy(widgetId = 16)) is AppWidgetHostView)
        assertFalse("its app is not installed yet", workspace.current().childFor(gone.copy(widgetId = 17)) is AppWidgetHostView)

        // Later, ids that nothing uses are freed as always.
        FakeWidgetHost.ids += 18
        manager.bindAppWidgetIdIfAllowed(18, personal, clock, null)
        controller.pause().stop().restart().start().resume()
        assertEquals(listOf(16, 17), host.appWidgetIds.toList())
    }

    @Test fun widgetFromAnAppNeedsThePermission() {
        installClock()
        val widgets = Shadow.extract<FakeWidgetManager>(AppWidgetManager.getInstance(context)).apply { bindingAllowed = false }
        startWith(emptyList())
        val question = askForClock()
        question.press(R.id.add)
        var request = shadowOf(question).nextStartedActivityForResult.intent
        assertEquals(AppWidgetManager.ACTION_APPWIDGET_BIND, request.action)
        shadowOf(question).receiveResult(request, android.app.Activity.RESULT_CANCELED, null)
        assertFalse("can be tried again", question.isFinishing)
        assertTrue(config.widgets.isEmpty())
        assertEquals(0, AppWidgetHost(context, 1).appWidgetIds.size)
        question.press(R.id.add)
        request = shadowOf(question).nextStartedActivityForResult.intent
        val id = request.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        widgets.bindingAllowed = true
        AppWidgetManager.getInstance(context).bindAppWidgetIdIfAllowed(id, personal, clock, null)
        shadowOf(question).receiveResult(request, android.app.Activity.RESULT_OK, null)
        assertEquals(id, config.widgets.single().widgetId)
        assertEquals(listOf(id), acceptedWidgets)
    }

    @Test fun widgetThatTheAppNoLongerWantsLeavesNothing() {
        installClock()
        startWith(emptyList())
        val question = askForClock(works = false)
        question.press(R.id.add)
        assertTrue(question.isFinishing)
        assertTrue(config.widgets.isEmpty())
        assertEquals(0, AppWidgetHost(context, 1).appWidgetIds.size)
    }

    private fun installed(app: String, user: UserHandle = personal, reason: Int = android.content.pm.PackageManager.INSTALL_REASON_USER) {
        val session = org.mockito.Mockito.mock(android.content.pm.PackageInstaller.SessionInfo::class.java)
        org.mockito.Mockito.`when`(session.appPackageName).thenReturn(app)
        org.mockito.Mockito.`when`(session.installReason).thenReturn(reason)
        val news = Intent(android.content.pm.PackageInstaller.ACTION_SESSION_COMMITTED).setPackage(context.packageName)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_SESSION, session).putExtra(Intent.EXTRA_USER, user)
        assertEquals(1, context.packageManager.queryBroadcastReceivers(news, 0).size)
        NewAppReceiver().onReceive(context, news)
        idle()
    }

    @Test fun newAppsAreAddedOnlyWhenWanted() {
        addWorkProfile()
        startWith(listOf(app("Mapy", 0, 0)))
        fun icons() = config.pages.flatMap { it.items }
        installed("app.radio")
        assertEquals("off by default", 1, icons().size)

        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller.pause().stop()
        settings.get().findViewById<Switch>(R.id.new_apps).performClick()
        installed("app.radio")
        settings.pause().stop().destroy()
        controller.restart().start().resume()
        idle()
        assertEquals(listOf(app("Mapy", 0, 0), app("Radio", 1, 0)), icons())

        // At once, when the home screen is visible.
        installed("app.poczta", work)
        assertEquals(app("Poczta", 0, 1, WORK), icons().last())
        assertEquals(3, workspace.current().childCount)
        installed("app.mapy")
        installed("app.noicon")
        installed("app.sklep", reason = android.content.pm.PackageManager.INSTALL_REASON_POLICY)
        assertEquals("already there, without an icon, or not the user's choice", 3, icons().size)
        ConfigStore(context).run { save(load().copy(locked = true)) }
        installed("app.sklep")
        assertEquals("locked", 3, icons().size)
    }

    @Test fun shortcutIsAddedStartedMovedAndRemoved() {
        val info = addShortcut("Caja", 0)
        startWith(listOf(app("Mapy", 0, 0)))
        controller.pause().stop()
        val question = ask(info)
        assertEquals("Caja", question.findViewById<TextView>(R.id.label).text.toString())
        screenshot("pin", question)
        question.press(R.id.add)
        assertTrue(question.isFinishing)
        controller.restart().start().resume()
        settle()
        assertTrue(app("Mapy", 0, 0) in config.pages[0].items)
        val item = config.pages[0].items.filterIsInstance<ShortcutItem>().single()
        val view = workspace.current().childFor(item)!!
        assertEquals(1f, view.alpha)
        screenshot("pinned")
        view.performClick()
        assertSame(info, launcherApps.startedShortcuts.single())
        assertTrue("not an app", RecentApps(context).keys().isEmpty())

        drag(cell(item.x, item.y), cell(2, 3))
        assertTrue(pinned("Caja", 2, 3) in config.pages[0].items)
        assertEquals(setOf(info), launcherApps.pinned)
        drag(cell(2, 3), 300f to workspace.windowPosition()[1] + 10f)
        assertEquals(listOf(app("Mapy", 0, 0)), config.pages[0].items)
        assertTrue("the system can forget it", launcherApps.pinned.isEmpty())
    }

    @Test fun shortcutAppearsWhileTheHomeScreenIsVisible() {
        val info = addShortcut("Caja", 0)
        startWith(listOf(app("Mapy", 0, 0)))
        ask(info).press(R.id.add)
        settle()
        val item = onScreen().filterIsInstance<ShortcutItem>().single()
        assertEquals(1f, workspace.current().childFor(item)!!.alpha)
        // The home screen knows about it, so the next change keeps it.
        drag(cell(0, 0), cell(3, 3))
        assertTrue(item in config.pages[0].items)
    }

    @Test fun shortcutIsNotAddedWhenRefusedFailedOrLocked() {
        val info = addShortcut("Caja", 0)
        startWith(emptyList())
        ask(info).press(R.id.cancel)
        assertTrue(config.pages[0].items.isEmpty())
        ask(info, works = false).press(R.id.add)
        assertTrue(config.pages[0].items.isEmpty())
        store.save(config.copy(locked = true))
        val question = ask(info)
        assertEquals(View.GONE, question.findViewById<View>(R.id.add).visibility)
        assertEquals(View.VISIBLE, question.findViewById<View>(R.id.locked).visibility)
        launcherApps.pinRequest = null
        assertTrue(Robolectric.buildActivity(PinActivity::class.java).setup().get().isFinishing)
    }

    @Test @Config(sdk = [36]) fun shortcutFromThePrivateSpaceIsNotAdded() {
        addWorkProfile()
        launcherApps.privateUser = work
        startWith(emptyList())
        assertTrue(ask(addShortcut("Bank", 0, user = work)).isFinishing)
        assertEquals(emptyList<HomeItem>(), config.pages[0].items)
    }

    @Test fun shortcutFromTheWorkProfileIsKeptApart() {
        addWorkProfile()
        val info = addShortcut("Caja", 0, user = work)
        startWith(emptyList())
        ask(info).press(R.id.add)
        settle()
        assertEquals(listOf(pinned("Caja", 0, 0, WORK)), config.pages[0].items)
    }

    @Test fun missingShortcutIsGreyUntilItIsBack() {
        val info = addShortcut("Caja", 0)
        launcherApps.pinned += info
        launcherApps.isDefault = false
        startWith(listOf(pinned("Caja", 1, 1)))
        fun view() = workspace.current().getChildAt(0)
        assertEquals(.5f, view().alpha)
        assertEquals("Caja", view().findViewById<TextView>(R.id.label).text.toString())
        view().performClick()
        assertTrue(launcherApps.startedShortcuts.isEmpty())
        controller.pause().stop()
        launcherApps.isDefault = true
        controller.restart().start().resume()
        settle()
        assertEquals(1f, view().alpha)
        `when`(info.isEnabled).thenReturn(false)
        activity.refreshShortcuts()
        settle()
        assertEquals(.5f, view().alpha)
    }

    @Test fun removingAPageOrAnAppRemovesItsShortcuts() {
        val info = addShortcut("Caja", 0)
        launcherApps.pinned += info
        startWith(emptyList(), listOf(pinned("Caja", 1, 1)))
        launcherApps.isPaused = true // Must not crash.
        controller.pause().stop()
        store.save(config.copy(pages = listOf(Page())))
        controller.restart().start().resume()
        assertEquals(setOf(info), launcherApps.pinned)
        launcherApps.isPaused = false
        store.save(LauncherConfig(pages = listOf(Page(listOf(pinned("Caja", 1, 1))))))
        launcherApps.notifyPackageRemoved("app.chrome")
        idle()
        assertTrue(config.pages[0].items.isEmpty())
    }

    @Test fun appIsUninstalledFromTheDrawer() {
        addWorkProfile()
        startWith(emptyList())
        swipe(1200f, 700f)
        search.setText("poczta")
        idle()
        val icon = list.findViewHolderForAdapterPosition(0)!!.itemView
        val at = icon.windowPosition().let { it[0] + icon.width / 2f to it[1] + icon.height / 2f }
        pressLong(at)
        release(at)
        assertTrue(drawerVisible)
        assertTrue(config.pages[0].items.isEmpty())
        val menu = ShadowPopupMenu.getLatestPopupMenu().menu
        assertEquals("Odinstaluj", menu.getItem(0).title)
        menu.performIdentifierAction(menu.getItem(0).itemId, 0)
        val request = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_DELETE, request.action)
        assertEquals("package:app.poczta", request.dataString)
        @Suppress("DEPRECATION")
        assertEquals(work, request.getParcelableExtra<android.os.UserHandle>(Intent.EXTRA_USER))
        assertTrue(launcherApps.started.isEmpty())
    }

    @Test fun appThatCameWithThePhoneCannotBeUninstalled() {
        addApp("Fabryczna", android.os.Process.myUserHandle(), system = true)
        startWith(emptyList())
        swipe(1200f, 700f)
        search.setText("fabryczna")
        idle()
        list.findViewHolderForAdapterPosition(0)!!.itemView.performLongClick()
        assertFalse(ShadowPopupMenu.getLatestPopupMenu().menu.getItem(0).isEnabled)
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

    private fun swipeLeft() {
        fun send(action: Int, x: Float) = activity.dispatchTouchEvent(
            MotionEvent.obtain(0, android.os.SystemClock.uptimeMillis(), action, x, 900f, 0)
        )
        send(MotionEvent.ACTION_DOWN, 700f)
        for (x in 650 downTo 100 step 50) send(MotionEvent.ACTION_MOVE, x.toFloat())
        send(MotionEvent.ACTION_UP, 100f)
        idle()
    }

    @Test fun pageAddedOnTheLeftStaysLeftOfNotificationsAndHomeReturnsToMain() {
        startWith(listOf(app("Mapy", 0, 0)))
        openEditor()
        pages.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        idle()
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        assertEquals(2, config.pages.size)
        assertEquals(1, config.home)
        assertEquals("still showing the original main page", 1, workspace.currentPage)
        assertEquals(listOf(app("Mapy", 0, 0)), config.pages[1].items)
        assertTrue(config.pages[0].items.isEmpty())

        swipeRight()
        assertTrue("notifications stay immediately left of the original main page", workspace.showsNotifications)
        swipeRight()
        assertEquals("the new page is further left than notifications", 0, workspace.currentPage)
        swipeLeft()
        assertTrue(workspace.showsNotifications)

        workspace.showPage(0, animate = false)
        idle()
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        idle()
        assertEquals("Home returns to the original main page", 1, workspace.currentPage)
        assertEquals(0, workspace.scrollX)
    }

    @Test fun editorAddsPagesOnBothSidesAndRemovesThem() {
        startWith(listOf(app("Mapy", 0, 0), app("Zegar", 1, 1)))
        openEditor()
        assertTrue(editorVisible)
        assertEquals(3, pages.adapter!!.itemCount)
        for (i in 0..2) assertTrue(pages.findViewHolderForAdapterPosition(i)!!.itemView.height > 500)
        screenshot("editor")
        pages.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
        idle()
        pages.scrollToPosition(pages.adapter!!.itemCount - 1)
        idle()
        pages.findViewHolderForAdapterPosition(3)!!.itemView.performClick()
        idle()
        assertEquals(listOf(0, 2, 0), config.pages.map { it.items.size })
        assertEquals(1, workspace.currentPage)

        pages.scrollToPosition(1)
        idle()
        fun remove(page: Int) {
            pages.findViewHolderForAdapterPosition(page + 1)!!.itemView.findViewById<View>(R.id.remove_page).performClick()
            idle()
        }
        remove(0)
        assertEquals(listOf(2, 0), config.pages.map { it.items.size })
        assertEquals(0, workspace.currentPage)
        pages.scrollToPosition(1)
        idle()
        remove(0) // Not empty, so it asks first.
        assertEquals(2, config.pages.size)
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(listOf(Page()), config.pages)
        @Suppress("DEPRECATION") activity.onBackPressed()
        assertFalse(editorVisible)
    }

    @Test fun pagesAreReorderedByDragging() {
        startWith(listOf(app("Mapy", 0, 0)), listOf(app("Radio", 0, 0)))
        openEditor()
        // Frames must take time, or scrolling at the edge never ends.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val tile = pages.findViewHolderForAdapterPosition(1)!!.itemView
        val y = tile.windowPosition()[1] + tile.height / 2f
        val x = tile.windowPosition()[0] + tile.width / 2f
        pressLong(x to y)
        for (i in 1..12) { moveTo(x + i * 40 to y); pass(16) }
        idle()
        release(x + 480 to y)
        pass(1000) // The tile slides into place first.
        assertEquals(listOf("Radio", "Mapy"), config.pages.map { (it.items.single() as AppItem).label })
        assertEquals(1, workspace.currentPage)
    }

    @Test fun uninstalledAppLeavesTheHomeScreen() {
        startWith(listOf(app("Mapy", 0, 0), app("Mapy", 1, 0, WORK), app("Radio", 2, 0)))
        launcherApps.notifyPackageRemoved("app.mapy")
        idle()
        assertEquals(listOf(app("Mapy", 1, 0, WORK), app("Radio", 2, 0)), config.pages[0].items)
    }

    // Widgets

    private val clock = ComponentName("app.clock", "app.clock.Widget")

    private fun installClock(configure: ComponentName? = null) {
        val info = AppWidgetProviderInfo().apply {
            provider = clock
            minWidth = 300
            minHeight = 200
            initialLayout = android.R.layout.simple_list_item_1
            this.configure = configure
        }
        ReflectionHelpers.setField(info, "providerInfo", android.content.pm.ActivityInfo().apply {
            packageName = clock.packageName
            nonLocalizedLabel = "Zegar"
            applicationInfo = android.content.pm.ApplicationInfo().apply { uid = android.os.Process.myUid() }
        })
        shadowOf(AppWidgetManager.getInstance(context)).addInstalledProvidersForProfile(personal, info)
    }

    private fun pickClock() {
        openEditor()
        activity.findViewById<View>(R.id.add_widget).performClick()
        shadowOf(activity).receiveResult(
            Intent(activity, WidgetPickerActivity::class.java), android.app.Activity.RESULT_OK,
            Intent().putExtra("component", clock.flattenToShortString()).putExtra("profile", PERSONAL),
        )
        idle()
    }

    @Test fun widgetIsBoundPlacedMovedAndResized() {
        installClock()
        startWith(listOf(app("Mapy", 0, 0)))
        pickClock()
        var widget = config.widgets.single()
        assertFalse(widget.overlaps(app("Mapy", 0, 0)))
        val frame = activity.findViewById<View>(R.id.resize_frame)
        assertEquals(View.VISIBLE, frame.visibility)

        // Drag the bottom handle two cells down.
        fun edge(w: WidgetItem): Pair<Float, Float> {
            val origin = workspace.windowPosition()
            val bounds = workspace.current().boundsOf(w)
            return origin[0] + bounds.centerX() to origin[1] + bounds.bottom
        }
        activity.findViewById<View>(R.id.editor).let { if (editorVisible) (activity as MainActivity).onBackPressed() }
        if (frame.visibility != View.VISIBLE) { val at = cell(widget.x, widget.y); pressLong(at); release(at) }
        assertEquals(View.VISIBLE, frame.visibility)
        val from = edge(widget)
        val to = from.first to from.second + 2 * workspace.current().cellHeight
        send(MotionEvent.ACTION_DOWN, from.first, from.second)
        moveTo(to)
        release(to)
        screenshot("resize")
        assertEquals(widget.h + 2, config.widgets.single().h)
        widget = config.widgets.single()

        // A touch elsewhere closes the frame; then the widget can be dragged.
        val away = cell(0, 5)
        send(MotionEvent.ACTION_DOWN, away.first, away.second)
        release(away)
        assertEquals(View.INVISIBLE, frame.visibility)
        val grab = cell(widget.x, widget.y)
        drag(grab, grab.first to grab.second + workspace.current().cellHeight)
        assertEquals(widget.y + 1, config.widgets.single().y)
        assertTrue(workspace.current().childFor(config.widgets.single()) is AppWidgetHostView)
    }

    @Test fun widgetStaysAttachedWhenPagesAreUpdated() {
        installClock()
        startWith(listOf(app("Mapy", 0, 0)))
        pickClock()
        val widget = config.widgets.single()
        val view = workspace.current().childFor(widget)!!
        var detached = 0
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { detached++ }
        })
        val icon = workspace.current().childFor(app("Mapy", 0, 0))
        launcherApps.notifyPackageAdded("app.mapy")
        // The apps are loaded in the background.
        for (attempt in 1..100) {
            idle()
            if (workspace.current().childFor(app("Mapy", 0, 0)) !== icon) break
            Thread.sleep(20)
        }
        assertEquals(0, detached)
        assertSame(view, workspace.current().childFor(widget))
        assertNotSame(icon, workspace.current().childFor(app("Mapy", 0, 0)))
        assertEquals(2, workspace.current().childCount)
    }

    @Test fun widgetWithoutPermissionAsksAndCancelLeavesNothing() {
        installClock()
        Shadow.extract<FakeWidgetManager>(AppWidgetManager.getInstance(context)).bindingAllowed = false
        startWith(emptyList())
        pickClock()
        val request = shadowOf(activity).nextStartedActivityForResult.let {
            if (it.intent.action == AppWidgetManager.ACTION_APPWIDGET_BIND) it else shadowOf(activity).nextStartedActivityForResult
        }
        assertEquals(AppWidgetManager.ACTION_APPWIDGET_BIND, request.intent.action)
        shadowOf(activity).receiveResult(request.intent, android.app.Activity.RESULT_CANCELED, null)
        assertTrue(config.widgets.isEmpty())
    }

    @Test fun importedWidgetShowsPlaceholderAndConnectsOnTap() {
        installClock()
        startWith(listOf(WidgetItem(AppId(clock.flattenToShortString(), PERSONAL), 0, 1, 1, 2, 2)))
        val placeholder = workspace.current().childAt(workspace.current().cellWidth * 1.5f, workspace.current().cellHeight * 1.5f)
        assertEquals(activity.getString(R.string.widget_missing), (placeholder as TextView).text)
        placeholder.performClick()
        idle()
        val widget = config.widgets.single()
        assertTrue(widget.widgetId != 0)
        assertEquals(listOf(1, 1, 2, 2), listOf(widget.x, widget.y, widget.w, widget.h))
    }

    @Test fun wallpaperIsChosenFromTheEditor() {
        startWith(emptyList())
        openEditor()
        activity.findViewById<View>(R.id.change_wallpaper).performClick()
        val chooser = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        assertEquals(Intent.ACTION_SET_WALLPAPER, chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!.action)
    }

    @Test fun lockedLayoutCannotBeChanged() {
        val before = LauncherConfig(locked = true, pages = listOf(Page(listOf(app("Mapy", 0, 0))), Page()))
        store.save(before)
        start()
        drag(cell(0, 0), cell(2, 2))
        // Holding an icon leads to the settings instead, even on a full page.
        assertTrue(editorVisible)
        assertEquals(2, pages.adapter!!.itemCount)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.add_widget).visibility)
        assertEquals(View.GONE, pages.getChildAt(0).findViewById<View>(R.id.remove_page).visibility)
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()

        swipe(1200f, 700f)
        val list = activity.findViewById<RecyclerView>(R.id.list)
        val icon = list.findViewHolderForAdapterPosition(1)!!.itemView
        val at = icon.windowPosition().let { it[0] + icon.width / 2f to it[1] + icon.height / 2f }
        drag(at, at.first to at.second + 300)
        assertTrue(drawerVisible)
        assertEquals(activity.getString(R.string.layout_locked), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertEquals(before, config)
        assertTrue(launcherApps.started.isEmpty())
    }

    @Test fun lockIsSetInSettingsAndHoldsTheGrid() {
        startWith(emptyList())
        controller.pause().stop()
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val columns = settings.findViewById<SeekBar>(R.id.columns)
        assertTrue(columns.isEnabled)
        settings.findViewById<Switch>(R.id.lock_layout).performClick()
        assertFalse(columns.isEnabled)
        assertTrue(config.locked)
        settings.findViewById<Switch>(R.id.lock_layout).performClick()
        assertTrue(columns.isEnabled)
        assertFalse(config.locked)
    }

    // Settings

    @Test fun statusBarIsHiddenAndShownAgain() {
        startWith(emptyList())
        @Suppress("DEPRECATION")
        fun isHidden() = if (Build.VERSION.SDK_INT >= 30) {
            !activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.statusBars())
        } else {
            activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN != 0
        }
        fun toggle() {
            controller.pause().stop()
            val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            settings.get().findViewById<Switch>(R.id.hide_status_bar).performClick()
            settings.pause().stop().destroy()
            controller.restart().start().resume()
            idle()
        }
        assertFalse(isHidden())
        toggle()
        assertTrue(config.hideStatusBar)
        assertTrue(isHidden())
        toggle()
        assertFalse(isHidden())
    }

    @Test fun systemSettingsLinkToOurs() {
        val intent = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            .single().activityInfo
        assertEquals(SettingsActivity::class.java.name, found.name)
        assertTrue("the system must be able to start it", found.exported)
    }

    @Test fun settingsChangeTheHomeScreen() {
        startWith(listOf(app("Mapy", 3, 5)))
        controller.pause().stop()
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.findViewById<SeekBar>(R.id.columns).progress = 0
        settings.findViewById<SeekBar>(R.id.rows).progress = 8
        settings.findViewById<SeekBar>(R.id.icon_size).progress = 20
        settings.findViewById<Switch>(R.id.show_labels).isChecked = false
        controller.restart().start().resume()
        idle()
        assertEquals(LauncherConfig(3, 10, false, 52, listOf(Page(listOf(app("Mapy", 2, 5))))), config)
        val icon = workspace.current().getChildAt(0)
        assertEquals(View.GONE, icon.findViewById<View>(R.id.label).visibility)
        assertEquals(104, icon.findViewById<View>(R.id.icon).width) // 52 dp at 2x.
    }

    private fun drawerIcon(): View {
        swipe(1200f, 700f)
        return (0 until list.childCount).map(list::getChildAt)
            .first { it.findViewById<View>(R.id.icon) != null }
            .findViewById(R.id.icon)
    }

    private fun homeIcon() = workspace.current().getChildAt(0).findViewById<View>(R.id.icon)

    @Test fun drawerIconsMatchTheHomeScreen() {
        startWith(listOf(app("Mapy", 0, 0)))
        val home = homeIcon().width
        assertEquals(96, home) // 48 dp at 2x.
        assertEquals(home, drawerIcon().width)
    }

    @Test fun drawerIconsFollowTheHomeScreenSize() {
        startWith(listOf(app("Mapy", 0, 0)))
        controller.pause().stop()
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.findViewById<SeekBar>(R.id.icon_size).progress = 0
        controller.restart().start().resume()
        idle()
        assertEquals(64, homeIcon().width) // 32 dp at 2x.
        assertEquals(64, drawerIcon().width)
    }

    @Test fun drawerIconsLeaveRoomForACaptionWhenTheHomeScreenHasNone() {
        startWith(listOf(app("Mapy", 0, 0)))
        controller.pause().stop()
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.findViewById<Switch>(R.id.show_labels).isChecked = false
        controller.restart().start().resume()
        idle()
        val home = homeIcon()
        val drawer = drawerIcon()
        val caption = (drawer.parent as View).findViewById<TextView>(R.id.label).lineHeight +
            (4 * activity.resources.displayMetrics.density).toInt()
        assertTrue(drawer.width < home.width)
        assertEquals(home.width, drawer.width + caption)
    }

    @Test fun drawerIconsFollowTheLayoutOfThisScreen() {
        startWith(listOf(app("Mapy", 0, 0)))
        store.save(config.copy(iconSize = 36))
        RuntimeEnvironment.setQualifiers("+w900dp-h820dp-land")
        val unfolded = context.currentScreen()
        RuntimeEnvironment.setQualifiers("pl-rPL-w411dp-h891dp-xhdpi")
        store.update { layouts ->
            layouts.with(store.screen, config.copy(iconSize = 36))
                .with(unfolded, layouts.forScreen(unfolded).copy(iconSize = 60))
        }
        controller.restart().start().resume()
        idle()
        assertEquals(72, homeIcon().width)
        assertEquals(72, drawerIcon().width)
        swipe(700f, 1200f) // Close the drawer.
        unfold()
        idle()
        assertEquals(120, homeIcon().width)
        assertEquals(120, drawerIcon().width)
    }

    @Test fun iconsTakeTheColorsOfTheWallpaper() {
        val apps = context.getSystemService(android.content.pm.LauncherApps::class.java).getActivityList(null, personal)
        fun info(name: String) = apps.first { it.label == name }
        fun plain(color: Int) = android.graphics.drawable.ColorDrawable(color)
        startWith(listOf(app("Mapy", 0, 0), app("Radio", 1, 0), app("Sklep", 2, 0)))
        controller.pause().stop()
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val switch = settings.get().findViewById<Switch>(R.id.themed_icons)
        if (Build.VERSION.SDK_INT < 33) return assertEquals(View.GONE, switch.visibility)
        val picture = plain(1)
        `when`(info("Mapy").getIcon(org.mockito.ArgumentMatchers.anyInt()))
            .thenReturn(android.graphics.drawable.AdaptiveIconDrawable(plain(2), plain(3), picture))
        `when`(info("Radio").getIcon(org.mockito.ArgumentMatchers.anyInt()))
            .thenReturn(android.graphics.drawable.AdaptiveIconDrawable(plain(2), plain(3)))
        fun back(at: Int): Int? {
            val icon = workspace.current().getChildAt(at).findViewById<android.widget.ImageView>(R.id.icon).drawable
            return ((icon as? android.graphics.drawable.AdaptiveIconDrawable)?.background as? android.graphics.drawable.ColorDrawable)?.color
        }
        fun reopen() {
            controller.restart().start().resume()
            repeat(20) { Thread.sleep(10); idle() }
        }
        switch.performClick()
        reopen()
        screenshot("themed")
        assertEquals("only the one with a picture", listOf(context.getColor(android.R.color.system_accent1_100), null, null), (0..2).map(::back))
        controller.pause().stop()
        switch.performClick()
        reopen()
        assertEquals(null, back(0))
    }

    @Test fun exportAndImportThroughFiles() {
        val before = LauncherConfig(5, 5, false, 40, listOf(Page(listOf(app("Mapy", 4, 4))), Page()))
        store.save(before)
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val uri = Uri.parse("content://files/launcher.json")
        val resolver = shadowOf(context.contentResolver)

        fun result(button: Int) {
            settings.findViewById<View>(button).performClick()
            val request = shadowOf(settings).nextStartedActivityForResult
            shadowOf(settings).receiveResult(request.intent, android.app.Activity.RESULT_OK, Intent().setData(uri))
            repeat(20) { Thread.sleep(20); idle() }
        }
        val out = ByteArrayOutputStream()
        resolver.registerOutputStream(uri, out)
        result(R.id.export_settings)
        assertEquals(before, Layouts.fromJson(out.toString("UTF-8")).forScreen(store.screen))

        store.save(LauncherConfig())
        resolver.registerInputStream(uri, ByteArrayInputStream("not json".toByteArray()))
        result(R.id.import_settings)
        assertEquals(LauncherConfig(), config)

        resolver.registerInputStream(uri, ByteArrayInputStream(out.toByteArray()))
        result(R.id.import_settings)
        assertEquals("asks before replacing", LauncherConfig(), config)
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(before, config)
    }

    // Screens

    private fun unfold() = resize("+w900dp-h820dp-land")
    private fun fold() = resize("+w411dp-h891dp-port")
    private fun resize(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller.configurationChange()
        controller.visible() // Robolectric does not show a recreated activity by itself.
        idle()
    }

    private fun onScreen() = workspace.current().let { page -> (0 until page.childCount).map { (page.getChildAt(it).layoutParams as PageLayout.Cells).item } }

    @Test fun unfoldedScreenHasItsOwnLayout() {
        startWith(listOf(app("Mapy", 0, 0), app("Radio", 3, 5)), emptyList())
        val first = activity
        workspace.showPage(1, animate = false)
        unfold()
        assertNotSame(first, activity)
        assertEquals("the same page stays open", 1, workspace.currentPage)
        workspace.showPage(0, animate = false)
        idle()
        assertEquals(listOf(app("Mapy", 0, 0), app("Radio", 8, 5)), onScreen())
        screenshot("unfolded")
        assertEquals("nothing is saved until something changes", 1, store.layouts().saved.size)

        drag(cell(0, 0), cell(5, 2))
        assertTrue(app("Mapy", 5, 2) in onScreen())
        assertEquals(2, store.layouts().saved.size)
        fold()
        assertEquals(listOf(app("Mapy", 0, 0), app("Radio", 3, 5)), onScreen())
        launcherApps.notifyPackageRemoved("app.radio")
        idle()
        unfold()
        assertEquals(listOf(app("Mapy", 5, 2)), onScreen())
    }

    /** The system may keep the activity and only report the new size. */
    @Test fun newSizeRecreatesTheActivityButASplitScreenDoesNot() {
        startWith(listOf(app("Mapy", 0, 0)))
        val first = activity
        first.onConfigurationChanged(android.content.res.Configuration(first.resources.configuration).apply { screenHeightDp = 400 })
        idle()
        assertFalse(first.isDestroyed)
        RuntimeEnvironment.setQualifiers("+w900dp-h820dp-land")
        first.onConfigurationChanged(first.resources.configuration)
        idle()
        assertTrue(first.isDestroyed)
    }

    /** Otherwise newer Android versions say nothing when the screen gets bigger, and the old layout stays. */
    @Test fun activitiesWithALayoutAreToldAboutANewSize() {
        startWith(emptyList())
        for (type in listOf(MainActivity::class.java, SettingsActivity::class.java)) {
            val handled = activity.packageManager.getActivityInfo(android.content.ComponentName(activity, type), 0).configChanges
            val size = android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE or android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
                android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT or android.content.pm.ActivityInfo.CONFIG_ORIENTATION
            assertEquals(type.simpleName, size, handled and size)
        }
    }

    @Test fun iconsShowRightAfterUnfolding() {
        startWith(listOf(app("Mapy", 0, 0)))
        RuntimeEnvironment.setQualifiers("+w900dp-h820dp-land")
        controller.configurationChange()
        assertNotNull(activity.appList)
        assertNotNull(workspace.page(0).getChildAt(0).findViewById<android.widget.ImageView>(R.id.icon).drawable)
    }

    @Test fun widgetRemovedOnOneScreenStaysOnTheOther() {
        installClock()
        startWith(emptyList())
        pickClock()
        val id = config.widgets.single().widgetId
        unfold()
        val widget = onScreen().single() as WidgetItem
        assertEquals(id, widget.widgetId)
        drag(cell(widget.x, widget.y), 300f to workspace.windowPosition()[1] + 10f)
        assertTrue(onScreen().isEmpty())
        fold()
        assertEquals(id, (onScreen().single() as WidgetItem).widgetId)
        assertTrue(workspace.current().getChildAt(0) is AppWidgetHostView)
        val at = cell(onScreen().single().x, onScreen().single().y)
        drag(at, 300f to workspace.windowPosition()[1] + 10f)
        assertEquals(0, AppWidgetHost(context, 1).appWidgetIds.size)
    }

    @Test fun removingAPageAsksWhenItIsUsedOnAnotherScreen() {
        startWith(listOf(app("Mapy", 0, 0)), emptyList())
        store.update { it.with(Screen(1800, 1640, 2f), LauncherConfig(9, 6, pages = listOf(Page(), Page(listOf(app("Radio", 0, 0)))))) }
        workspace.showPage(1, animate = false)
        openEditor()
        pages.scrollToPosition(2)
        idle()
        pages.findViewHolderForAdapterPosition(2)!!.itemView.findViewById<View>(R.id.remove_page).performClick()
        idle()
        assertEquals(2, config.pages.size)
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(listOf(1, 1), store.layouts().saved.map { it.config.pages.size })
    }

    @Test fun settingsStartOverFromTheSimilarScreen() {
        startWith(listOf(app("Mapy", 0, 0)))
        controller.pause().stop()
        store.update { it.with(Screen(1800, 1640, 2f), LauncherConfig(9, 7, pages = listOf(Page()))) }
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val reset = settings.findViewById<View>(R.id.reset_layout)
        assertEquals(View.VISIBLE, reset.visibility)
        reset.performClick()
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(View.GONE, reset.visibility)
        assertTrue(config.pages.single().items.isEmpty())
    }
}
