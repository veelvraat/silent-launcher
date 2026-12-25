package io.github.veelvraat.silentlauncher

import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

class HomeScreenTest : LauncherTest() {
    private val store = ConfigStore(context)
    private val config get() = store.load()
    private val workspace get() = activity.findViewById<Workspace>(R.id.workspace)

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
        swipe(1200f, 1100f)
        assertTrue(drawerVisible)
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
        assertFalse(drawerVisible)
        val target = cell(2, 4)
        moveTo(target)
        release(target)
        assertEquals(listOf(app("Poczta", 2, 4, WORK)), config.pages[0].items)
        assertTrue(launcherApps.started.isEmpty())
    }

    @Test fun uninstalledAppLeavesTheHomeScreen() {
        startWith(listOf(app("Mapy", 0, 0), app("Mapy", 1, 0, WORK), app("Radio", 2, 0)))
        launcherApps.notifyPackageRemoved("app.mapy")
        idle()
        assertEquals(listOf(app("Mapy", 1, 0, WORK), app("Radio", 2, 0)), config.pages[0].items)
    }
}
