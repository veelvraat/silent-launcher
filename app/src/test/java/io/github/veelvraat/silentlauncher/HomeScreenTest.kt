package io.github.veelvraat.silentlauncher

import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import java.util.concurrent.TimeUnit

class HomeScreenTest : LauncherTest() {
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
}
