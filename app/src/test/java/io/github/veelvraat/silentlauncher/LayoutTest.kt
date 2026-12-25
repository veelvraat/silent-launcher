package io.github.veelvraat.silentlauncher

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

    @Test fun shrinkingTheGridKeepsEverything() {
        val apps = (0 until 6).flatMap { y -> (0 until 5).map { x -> app("$x-$y", x, y) } }
        val big = LauncherConfig(columns = 5, rows = 6, pages = listOf(Page(apps), Page(listOf(widget(0, 0, 5, 6)))))
        val small = big.copy(columns = 3, rows = 4).normalized()
        assertNoOverlaps(small)
        assertEquals(31, small.pages.sumOf { it.items.size })
        assertEquals(app("0-0", 0, 0), small.pages[0].items[0])
    }

    @Test fun jsonKeepsEverythingButWidgetIds() {
        val config = LauncherConfig(
            5, 7, false, 60,
            listOf(Page(listOf(app("a", 1, 2, WORK), widget(0, 3, 3, 2))), Page(), Page(listOf(app("Żółw", 0, 0)))),
            notificationRules = listOf(NotificationRule(PackageId("app.a", WORK), "A", true), NotificationRule(PackageId("b", PERSONAL), "B", false)),
        )
        assertEquals(config, LauncherConfig.fromJson(config.toJson(withWidgetIds = true)))
        val exported = config.toJson(withWidgetIds = false)
        assertFalse("widgetId" in exported)
        val imported = LauncherConfig.fromJson(exported)
        assertEquals(0, imported.widgets.single().widgetId)
        assertEquals(config, imported.reusingWidgets(config))
    }

    @Test fun oneConnectedWidgetIsReusedOnlyOnce() {
        val current = LauncherConfig(pages = listOf(Page(listOf(widget(0, 0, 1, 1)))))
        val imported = LauncherConfig(pages = listOf(Page(listOf(widget(0, 0, 1, 1, 0), widget(1, 0, 1, 1, 0)))))
        assertEquals(listOf(7, 0), imported.reusingWidgets(current).widgets.map { it.widgetId })
    }

    @Test fun badFilesAreRefused() {
        for (text in listOf("", "x", "[]", "{}", """{"format":"other","version":1,"pages":[]}""",
            """{"format":"silent-launcher","version":99,"pages":[]}""", """{"format":"silent-launcher","version":1}""",
            """{"format":"silent-launcher","version":1,"pages":[{"items":[{"type":"app"}]}]}""")) {
            assertThrows(text, JSONException::class.java) { LauncherConfig.fromJson(text) }
        }
    }

    @Test fun wildValuesAreTamed() {
        val config = LauncherConfig.fromJson(
            """{"format":"silent-launcher","version":1,"settings":{"columns":900,"rows":-1,"iconSize":9999},"pages":[{"items":[
            {"type":"widget","component":"a/b","x":-5,"y":2000000000,"w":2000000000,"h":0},
            {"type":"app","component":"a/b","x":0,"y":0},{"type":"app","component":"c/d","x":0,"y":0},
            {"type":"future","component":"a/b"}]}]}"""
        ).normalized()
        assertEquals(Triple(8, 4, 72), Triple(config.columns, config.rows, config.iconSize))
        assertEquals(3, config.pages.sumOf { it.items.size })
        assertNoOverlaps(config)
        assertEquals(1, LauncherConfig(pages = emptyList()).normalized().pages.size)
    }
}
