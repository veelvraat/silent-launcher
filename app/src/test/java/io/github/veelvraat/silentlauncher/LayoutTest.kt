package io.github.veelvraat.silentlauncher

import java.time.LocalTime
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LayoutTest {
    private val phone = Screen(1080, 2520, 2.625f)
    private val sideways = Screen(2520, 1080, 2.625f)
    private val unfolded = Screen(2504, 2256, 2.625f)
    private val unfoldedUpright = Screen(2256, 2504, 2.625f)

    private fun app(name: String, x: Int, y: Int, profile: String = PERSONAL) =
        AppItem(AppId("app.$name/.Main", profile), name, x, y)

    private fun widget(x: Int, y: Int, w: Int, h: Int, id: Int = 7) =
        WidgetItem(AppId("app.clock/.Widget", PERSONAL), id, x, y, w, h)

    private fun assertNoOverlaps(config: LauncherConfig) = config.pages.forEach { page ->
        page.items.forEach { a ->
            assertTrue(config.fits(a))
            assertFalse(page.items.any { it !== a && it.overlaps(a) })
        }
    }

    @Test fun placingMovesWhatIsInTheWay() {
        val config = LauncherConfig(columns = 4, rows = 6)
        val result = config.place(listOf(app("a", 0, 0), app("b", 3, 5)), widget(0, 0, 2, 2))!!
        assertNoOverlaps(config.withPage(0, result))
        assertTrue(widget(0, 0, 2, 2) in result)
        assertTrue(app("b", 3, 5) in result)
        assertEquals(3, result.size)
    }

    @Test fun placingFailsWithoutRoomOrOutsideTheGrid() {
        val config = LauncherConfig(columns = 4, rows = 6)
        assertNull(config.place(listOf(widget(0, 0, 4, 5)), widget(0, 0, 4, 2, id = 8)))
        assertNull(config.place(emptyList(), widget(3, 0, 2, 1)))
    }

    @Test fun shortcutsSurviveAnExport() {
        val shortcut = ShortcutItem(ShortcutId(PackageId("app.chrome", WORK), "a/b \"c\""), "Caja", 2, 3)
        val layouts = Layouts().with(phone, LauncherConfig(pages = listOf(Page(listOf(shortcut, app("a", 0, 0))))))
        val read = Layouts.fromJson(layouts.toJson(withWidgetIds = false))
        assertEquals(layouts, read)
        assertEquals(listOf(shortcut.shortcut), read.shortcuts)
        assertTrue(read.withoutPackage(PackageId("app.chrome", PERSONAL)).shortcuts.isNotEmpty())
        assertTrue(read.withoutPackage(PackageId("app.chrome", WORK)).shortcuts.isEmpty())
    }

    @Test fun shrinkingTheGridKeepsEverything() {
        val apps = (0 until 6).flatMap { y -> (0 until 5).map { x -> app("$x-$y", x, y) } }
        val big = LauncherConfig(columns = 5, rows = 6, pages = listOf(Page(apps), Page(listOf(widget(0, 0, 5, 6)))))
        val small = big.copy(columns = 3, rows = 4).normalized()
        assertNoOverlaps(small)
        assertEquals(31, small.pages.sumOf { it.items.size })
        assertEquals(app("0-0", 0, 0), small.pages[0].items[0])
    }

    private val filters = listOf(
        NotificationFilter(listOf(Expression("+extras.android.title~^a\\.b$"), Expression("-Notification.category~msg")), true),
        NotificationFilter(listOf(Expression("+extras.x~(broken")), false),
    )

    private val hideTimes = listOf(LocalTime.of(18, 30), LocalTime.of(7, 5))

    @Test fun jsonKeepsEverythingButWidgetIds() {
        val config = LauncherConfig(
            5, 7, false, 60,
            listOf(Page(listOf(app("a", 1, 2, WORK), widget(0, 3, 3, 2))), Page(), Page(listOf(app("Żółw", 0, 0)))),
            notificationRules = listOf(NotificationRule(PackageId("app.a", WORK), "A", true), NotificationRule(PackageId("b", PERSONAL), "B", false)),
            home = 1,
        )
        val layouts = Layouts().with(phone, config).with(unfolded, config.copy(columns = 9, locked = true, hideStatusBar = true, bluetoothName = true, mediaControls = true, swipeDown = false, expandNotifications = true, filters = filters, hideTimes = hideTimes, themedIcons = true))
        assertEquals(layouts, Layouts.fromJson(layouts.toJson(withWidgetIds = true)))
        val imported = Layouts.fromJson(layouts.toJson(withWidgetIds = false))
        assertEquals("not connected, but still the same widget", listOf(-1, -1), imported.widgets.map { it.widgetId })
        assertEquals(layouts, imported.reusingWidgets(layouts))
    }

    @Test fun oneConnectedWidgetIsReusedOnlyOnce() {
        val current = Layouts().with(phone, LauncherConfig(pages = listOf(Page(listOf(widget(0, 0, 1, 1))))))
        val imported = Layouts().with(phone, LauncherConfig(pages = listOf(Page(listOf(widget(0, 0, 1, 1, -1), widget(1, 0, 1, 1, -2))))))
        assertEquals(listOf(7, -2), imported.reusingWidgets(current).widgets.map { it.widgetId })
    }

    @Test fun restoredWidgetsGetTheirNewIds() {
        val page = LauncherConfig(pages = listOf(Page(listOf(widget(0, 0, 1, 1, 5), widget(1, 0, 1, 1, 6), widget(2, 0, 1, 1, 7), widget(3, 0, 1, 1, 9)))))
        val restored = Layouts().with(phone, page).with(unfolded, page.copy(columns = 9)).withRestoredWidgets(mapOf(5 to 6, 6 to 7))
        val ids = listOf(6, 7, -1, 9)
        assertEquals("all at once, and 7 is another widget now", ids + ids, restored.widgets.map { it.widgetId })
    }

    @Test fun badFilesAreRefused() {
        for (text in listOf("", "x", "[]", "{}", """{"format":"other","version":1,"pages":[]}""",
            """{"format":"silent-launcher","version":99,"pages":[]}""", """{"format":"silent-launcher","version":1}""",
            """{"format":"silent-launcher","version":1,"pages":[{"items":[{"type":"app"}]}]}""",
            """{"format":"silent-launcher","version":2,"pages":[]}""",
            """{"format":"silent-launcher","version":2,"layouts":[{"pages":[]}]}""")) {
            assertThrows(text, JSONException::class.java) { Layouts.fromJson(text) }
        }
    }

    @Test fun wildValuesAreTamed() {
        val config = Layouts.fromJson(
            """{"format":"silent-launcher","version":1,"settings":{"columns":900,"rows":-1,"iconSize":9999},"pages":[{"items":[
            {"type":"widget","component":"a/b","x":-5,"y":2000000000,"w":2000000000,"h":0},
            {"type":"app","component":"a/b","x":0,"y":0},{"type":"app","component":"c/d","x":0,"y":0},
            {"type":"future","component":"a/b"}]}]}"""
        ).normalized().saved.single().config
        assertEquals(Triple(12, 2, 72), Triple(config.columns, config.rows, config.iconSize))
        assertEquals(3, config.pages.sumOf { it.items.size })
        assertNoOverlaps(config)
        assertEquals(1, LauncherConfig(pages = emptyList()).normalized().pages.size)
    }

    // Screens

    private val icons = LauncherConfig(pages = listOf(Page(listOf(app("a", 0, 0), app("b", 3, 0), app("c", 0, 5), app("d", 3, 5)))))

    @Test fun newScreenStartsWithACopyThatFitsIt() {
        val wide = Layouts().with(phone, icons.copy(iconSize = 60, showLabels = false)).forScreen(unfolded)
        assertEquals(listOf(9, 5, 60), listOf(wide.columns, wide.rows, wide.iconSize))
        assertFalse(wide.showLabels)
        assertEquals("the corners stay corners", setOf(0 to 0, 8 to 0, 0 to 4, 8 to 4), wide.pages.single().items.map { it.x to it.y }.toSet())
    }

    @Test fun copyKeepsEverythingAndFits() {
        val full = (0 until 6).flatMap { y -> (0 until 4).map { x -> app("$x-$y", x, y) } }
        val source = LauncherConfig(pages = listOf(Page(full), Page(listOf(widget(0, 0, 4, 5), app("z", 2, 5)))))
        val screens = listOf(phone, sideways, unfolded, unfoldedUpright)
        for (from in screens) for (to in screens) {
            val copy = source.adapted(Screen(1080, 2520, 2.625f), from).adapted(from, to)
            assertNoOverlaps(copy)
            assertEquals(26, copy.pages.sumOf { it.items.size })
        }
    }

    @Test fun unchangedScreenFollowsTheMostSimilarOne() {
        var all = Layouts().with(phone, icons)
        assertEquals("only looking saves nothing", all, all.with(unfolded, all.forScreen(unfolded)))
        all = all.with(phone, icons.withPage(0, listOf(app("new", 0, 0))))
        assertEquals(1, all.forScreen(unfolded).pages[0].items.size)

        val own = all.forScreen(unfolded).withPage(0, listOf(app("x", 0, 0), app("y", 1, 0)))
        all = all.with(unfolded, own).with(phone, icons)
        assertEquals(own, all.forScreen(unfolded))
        assertEquals(icons, all.forScreen(phone))
        assertEquals("the unfolded one is closer than the phone", 2, all.forScreen(unfoldedUpright).pages[0].items.size)
        assertEquals(4, all.without(unfolded).forScreen(unfolded).pages[0].items.size)
    }

    @Test fun otherResolutionOrZoomKeepsTheGrid() {
        val all = Layouts().with(phone, icons)
        assertEquals(icons, all.forScreen(phone.copy(density = 3f)))
        assertEquals(icons, all.forScreen(Screen(1440, 3360, 3.5f)))
    }

    @Test fun lockAndRulesAreSharedWithoutSavingALayout() {
        val rule = NotificationRule(PackageId("a", PERSONAL), "A", true)
        val before = Layouts().with(phone, icons)
        val all = before.with(unfolded, before.forScreen(unfolded).copy(locked = true, notificationRules = listOf(rule), hideStatusBar = true, bluetoothName = true, mediaControls = true, swipeDown = false, expandNotifications = true, filters = filters))
        assertFalse(all.isSaved(unfolded))
        assertEquals(icons.copy(locked = true, notificationRules = listOf(rule), hideStatusBar = true, bluetoothName = true, mediaControls = true, swipeDown = false, expandNotifications = true, filters = filters), all.forScreen(phone))
    }

    @Test fun newAppGoesToAllScreensThatDoNotHaveIt() {
        val first = Layouts(newApps = true).withNewApp(phone, app("n", 0, 0))
        assertEquals(first, Layouts.fromJson(first.toJson(withWidgetIds = true)))
        assertTrue(first.forScreen(unfolded).newApps)
        assertEquals(listOf(app("n", 0, 0)), first.forScreen(phone).pages[0].items)
        val full = LauncherConfig(3, 2, pages = listOf(Page((0..5).map { app("$it", it % 3, it / 3) })))
        val all = Layouts().with(phone, full).with(unfolded, LauncherConfig(9, 5, pages = listOf(Page(listOf(app("u", 0, 0))))))
            .withNewApp(sideways, app("n", 0, 0))
        assertEquals("a new page, when there is no room", listOf(6, 1), all.forScreen(phone).pages.map { it.items.size })
        assertEquals(listOf(2, 0), all.forScreen(unfolded).pages.map { it.items.size })
        assertFalse(all.isSaved(sideways))
        assertEquals(all, all.withNewApp(phone, app("n", 0, 0)))
    }

    @Test fun pagesAreTheSameOnAllScreens() {
        var all = Layouts().with(phone, icons).with(unfolded, LauncherConfig(9, 5, pages = listOf(Page(), Page(listOf(app("u", 0, 0))))))
        assertEquals(2, all.forScreen(phone).pages.size)
        assertFalse(all.isPageEmpty(1))
        all = all.withPages(phone) { it.reversed() }
        assertEquals(listOf(0, 4), all.forScreen(phone).pages.map { it.items.size })
        assertEquals(listOf(1, 0), all.forScreen(unfolded).pages.map { it.items.size })
        all = all.withPages(sideways) { it.drop(1) }
        assertEquals(listOf(1, 1, 1), listOf(phone, unfolded, sideways).map { all.forScreen(it).pages.size })
    }

    @Test fun addingAPageOnTheLeftKeepsHomeAndNotificationsTogether() {
        var all = Layouts().with(phone, icons)
        all = all.withPages(phone) { listOf(Page()) + it }.copy(home = 1)
        assertEquals(1, all.forScreen(phone).home)
        assertEquals(2, all.forScreen(unfolded).pages.size)
        assertEquals(1, all.forScreen(unfolded).home)
        assertEquals(all, Layouts.fromJson(all.toJson(withWidgetIds = true)))
        val older = org.json.JSONObject(all.toJson(withWidgetIds = true))
        older.getJSONObject("settings").remove("home")
        assertEquals("an older file still starts at the first page", 0, Layouts.fromJson(older.toString()).home)
    }

    @Test fun layoutFromAnOlderVersionGoesToTheFirstScreen() {
        val old = Layouts.fromJson("""{"format":"silent-launcher","version":1,"settings":{"columns":5,"rows":7,"locked":true},
            "pages":[{"items":[{"type":"app","component":"a/b","x":4,"y":6}]}]}""").claimed(phone)
        val config = old.forScreen(phone)
        assertEquals(listOf(5, 7, true), listOf(config.columns, config.rows, config.locked))
        assertTrue("on in files that do not know it", config.swipeDown)
        assertEquals(old, old.claimed(unfolded))
        assertEquals(12, old.forScreen(unfolded).columns)
    }

    @Test fun hideTimesAreReadFromTheFileAndCleaned() {
        val json = Layouts(hideTimes = listOf(LocalTime.of(18, 30))).toJson(withWidgetIds = false)
        assertTrue(json.contains("\"18:30\""))
        val edited = json.replace("\"18:30\"", "\"noon\", \"25:00\", \"18:30\", \"18:30:20\", \"07:05\", \"09:00\"")
        assertEquals(hideTimes, Layouts.fromJson(edited).hideTimes)
        assertEquals("a file from an older version", emptyList<LocalTime>(), Layouts.fromJson(json.replace("hideTimes", "x")).hideTimes)
    }

    @Test fun hideTimeIsTodayOrTomorrow() {
        val now = java.time.ZonedDateTime.of(2026, 3, 28, 18, 30, 0, 0, java.time.ZoneId.of("Europe/Warsaw"))
        assertEquals("2026-03-28T19:00", now.next(LocalTime.of(19, 0)).toLocalDateTime().toString())
        assertEquals("2026-03-29T18:30", now.next(LocalTime.of(18, 30)).toLocalDateTime().toString())
        // The clocks change that night, so the morning comes an hour sooner.
        assertEquals(12 * 60 + 30L, java.time.Duration.between(now, now.tomorrow(MORNING)).toMinutes())
    }
}
