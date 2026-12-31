package io.github.veelvraat.silentlauncher

import android.content.ComponentName
import android.content.Intent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Switch
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@org.robolectric.annotation.Implements(className = "android.app.StatusBarManager", isInAndroidSdk = false)
class FakeStatusBar {
    @org.robolectric.annotation.Implementation fun expandNotificationsPanel() { opened++ }

    companion object { var opened = 0 }
}

class MainActivityTest : LauncherTest() {
    @Test fun swipeUpOpensDrawerWithFocusedSearch() {
        addWorkProfile()
        start()
        screenshot("home")
        assertFalse(drawerVisible)
        swipe(1200f, 1160f) // Too short.
        swipe(1200f, 1100f, toX = 50f) // Sideways.
        assertFalse(drawerVisible)
        swipe(1200f, 700f)
        assertTrue(drawerVisible)
        assertTrue(search.isFocused)
    }

    @Test fun shortSwipeUpOpensDrawerFromAnyHeight() {
        start()
        // The window is 1782 px high.
        for (fromY in listOf(120f, 300f, 600f, 891f, 1300f, 1700f)) {
            swipe(fromY, fromY - 60)
            assertTrue("from $fromY", drawerVisible)
            controller.newIntent(Intent(Intent.ACTION_MAIN))
            idle()
            assertFalse(drawerVisible)
        }
        assertEquals(null, shadowOf(activity).nextStartedActivity)
    }

    @Test @Config(shadows = [FakeStatusBar::class])
    fun swipeDownOpensSystemNotificationsOnlyOnTheHomeScreen() {
        FakeStatusBar.opened = 0
        start()
        swipe(600f, 630f)
        assertEquals("too short", 0, FakeStatusBar.opened)
        swipe(600f, 640f, toX = 700f)
        assertEquals("sideways", 0, FakeStatusBar.opened)
        swipe(600f, 900f)
        assertEquals(1, FakeStatusBar.opened)
        assertFalse(drawerVisible)
        assertTrue(launcherApps.started.isEmpty())

        swipe(1200f, 700f)
        assertTrue(drawerVisible)
        swipe(700f, 1200f)
        assertFalse(drawerVisible)
        assertEquals(1, FakeStatusBar.opened)

        fun toggle() {
            controller.pause().stop()
            val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            settings.get().findViewById<Switch>(R.id.swipe_down).performClick()
            settings.pause().stop().destroy()
            controller.restart().start().resume()
            idle()
        }
        toggle()
        swipe(600f, 900f)
        assertEquals("turned off", 1, FakeStatusBar.opened)
        swipe(1200f, 700f)
        assertTrue(drawerVisible)
        swipe(700f, 1200f)
        assertFalse("still closes the drawer", drawerVisible)
        toggle()
        swipe(600f, 900f)
        assertEquals(2, FakeStatusBar.opened)
    }

    @Test fun systemSwipeUpDoesNotOpenTheDrawer() {
        start()
        val height = activity.window.decorView.height.toFloat()
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val gestures = android.graphics.Insets.of(0, 0, 0, 64)
        @Suppress("DEPRECATION")
        val insets = android.view.WindowInsets.Builder()
            .setSystemWindowInsets(gestures).setMandatorySystemGestureInsets(gestures).build()
        activity.findViewById<View>(R.id.main).dispatchApplyWindowInsets(insets)
        swipe(height - 10, height - 400)
        assertFalse(drawerVisible)
        swipe(height - 70, height - 400)
        assertTrue(drawerVisible)
    }

    @Test fun drawerOpensBeforeTheFingerIsLifted() {
        start()
        fun send(action: Int, y: Float) = activity.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, 400f, y, 0))
        send(MotionEvent.ACTION_DOWN, 300f)
        send(MotionEvent.ACTION_MOVE, 230f)
        assertTrue(drawerVisible)
        // Moving back down in the same gesture must not close it again.
        send(MotionEvent.ACTION_UP, 600f)
        idle()
        assertTrue(drawerVisible)
        assertEquals(emptyList<Any>(), launcherApps.started)
    }

    @Test fun swipeDownBackAndHomeCloseDrawer() {
        start()
        val close = listOf<() -> Unit>(
            { swipe(700f, 1200f) },
            { @Suppress("DEPRECATION") activity.onBackPressed() },
            { controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) },
            { controller.pause().stop() },
        )
        for (action in close) {
            swipe(1200f, 700f)
            search.setText("map")
            assertTrue(drawerVisible)
            action()
            idle()
            assertFalse(drawerVisible)
            assertEquals("", search.text.toString())
        }
    }

    @Test fun tabsShowPersonalAndWorkAppsAlphabetically() {
        addWorkProfile()
        start()
        swipe(1200f, 700f)
        val sorted = listOf(
            "Aparat", "Banan", "Ćwiczenia", "Kalendarz", "Łódź", "Mapy", "Notatki", "Pogoda",
            "Radio", "Sklep", "Telefon", "Wiadomości", "Zegar", "Żółw",
        )
        assertEquals(listOf("|") + sorted, rows())
        list.findViewById<View>(R.id.tab_work).performClick()
        idle()
        assertEquals(listOf("|", "Arkusze, Praca", "Mapy, Praca", "Poczta, Praca"), rows())
        screenshot("work")
    }

    @Test fun workAppsArePausedAndTurnedOnFromTheWorkTab() {
        if (android.os.Build.VERSION.SDK_INT < 29) return // Robolectric cannot pause a profile there.
        val users = context.getSystemService(android.os.UserManager::class.java)
        val managed = 0x20 // UserInfo.FLAG_MANAGED_PROFILE
        shadowOf(users).addProfile(personal.hashCode(), work.hashCode(), "Work", managed)
        listOf("Poczta", "Mapy", "Arkusze").forEach { addApp(it, work) }
        @Suppress("DEPRECATION")
        shadowOf(context.getSystemService(android.app.role.RoleManager::class.java))
            .addHeldRole(android.app.role.RoleManager.ROLE_HOME)
        start()
        swipe(1200f, 700f)
        fun switch() = list.findViewById<TextView>(R.id.pause)
        fun settle() = repeat(20) { Thread.sleep(20); idle() }
        assertEquals("only on the work tab", View.GONE, switch().visibility)
        list.findViewById<View>(R.id.tab_work).performClick()
        idle()
        assertEquals("Wstrzymaj aplikacje służbowe", switch().text.toString())
        switch().performClick()
        settle()
        assertTrue(users.isQuietModeEnabled(work))
        assertEquals(listOf("|", "Arkusze, Praca, wstrzymana", "Mapy, Praca, wstrzymana", "Poczta, Praca, wstrzymana"), rows())
        assertEquals(.5f, list.findViewHolderForAdapterPosition(1)!!.itemView.alpha)
        screenshot("paused")
        switch().performClick()
        settle()
        assertFalse(users.isQuietModeEnabled(work))
        assertEquals(listOf("|", "Arkusze, Praca", "Mapy, Praca", "Poczta, Praca"), rows())
        assertEquals(1f, list.findViewHolderForAdapterPosition(1)!!.itemView.alpha)
    }

    @Test fun anotherDefaultLauncherHidesTheWorkSwitch() {
        if (android.os.Build.VERSION.SDK_INT < 29) return // There, this is the only launcher and so the default one.
        addWorkProfile()
        start()
        swipe(1200f, 700f)
        list.findViewById<View>(R.id.tab_work).performClick()
        idle()
        assertEquals(View.GONE, list.findViewById<View>(R.id.pause).visibility)
    }

    private val hidden = android.os.UserHandle.getUserHandleForUid(11 * 100_000)

    private fun addPrivateSpace() {
        @Suppress("DEPRECATION")
        shadowOf(context.getSystemService(android.os.UserManager::class.java)).addProfile(personal.hashCode(), hidden.hashCode(), "Private", 0x20) // Robolectric pauses only managed ones.
        launcherApps.privateUser = hidden
        addApp("Sekret", hidden)
    }

    private fun settle() = repeat(20) { Thread.sleep(20); idle() }

    @Test @Config(sdk = [36]) fun privateSpaceIsUnlockedUsedAndLocked() {
        addPrivateSpace()
        addWorkProfile()
        val users = context.getSystemService(android.os.UserManager::class.java)
        users.requestQuietModeEnabled(true, hidden)
        start()
        fun find(text: String): List<String> { search.setText(text); idle(); return rows().also { search.setText(""); idle() } }
        swipe(1200f, 700f)
        assertEquals("locked", emptyList<String>(), find("sekret"))
        list.findViewById<View>(R.id.tab_private).performClick()
        idle()
        assertEquals(listOf("|"), rows())
        assertEquals("Obszar prywatny jest zablokowany. Odblokuj", list.findViewById<TextView>(R.id.pause).text.toString())
        assertEquals(View.GONE, list.findViewById<View>(R.id.private_actions).visibility)
        screenshot("private-locked")
        list.findViewById<View>(R.id.pause).performClick()
        settle()
        assertFalse(users.isQuietModeEnabled(hidden))
        assertEquals(listOf("|", "Sekret, Obszar prywatny"), rows())
        assertEquals(View.VISIBLE, list.findViewById<View>(R.id.private_actions).visibility)
        screenshot("private-open")
        tap(1)
        assertEquals(hidden, launcherApps.started.last().second)
        assertEquals("not among the recent ones", listOf("|", "Sekret, Obszar prywatny"), rows())
        assertEquals(listOf("Sekret, Obszar prywatny"), find("sekret"))
        list.findViewById<View>(R.id.tab_personal).performClick()
        idle()
        assertFalse(rows().any { "Sekret" in it })
        list.findViewById<View>(R.id.tab_private).performClick()
        idle()
        list.findViewById<View>(R.id.pause).performClick()
        settle()
        assertTrue(users.isQuietModeEnabled(hidden))
        assertEquals(listOf("|"), rows())
    }

    @Test @Config(sdk = [36]) fun hiddenPrivateSpaceIsFoundOnlyByItsName() {
        addPrivateSpace()
        launcherApps.hidesPrivateSpace = true
        context.getSystemService(android.os.UserManager::class.java).requestQuietModeEnabled(true, hidden)
        start()
        swipe(1200f, 700f)
        assertEquals(View.GONE, list.findViewById<View>(R.id.tab_private).visibility)
        search.setText("obszar")
        idle()
        assertEquals(emptyList<String>(), rows())
        search.setText("Obszar prywatny")
        idle()
        assertEquals(listOf("|"), rows())
        assertEquals(View.VISIBLE, list.findViewById<View>(R.id.tab_private).visibility)
        list.findViewById<View>(R.id.tab_personal).performClick()
        idle()
        assertEquals("", search.text.toString())
        assertEquals(View.GONE, list.findViewById<View>(R.id.tab_private).visibility)
        assertTrue("Mapy" in rows())
    }

    @Test @Config(sdk = [36]) fun archivedAppIsNamedForScreenReaders() {
        val apps = context.getSystemService(android.content.pm.LauncherApps::class.java)
        apps.getActivityList(null, personal).first { it.label == "Banan" }.applicationInfo.isArchived = true
        start()
        assertTrue("Banan, zarchiwizowana" in rows())
    }

    @Test @Config(qualifiers = "de-w411dp-h891dp-xhdpi")
    fun otherLanguagesFallBackToEnglish() {
        start()
        assertEquals("Search apps", search.hint)
    }

    /** The system may have sent them before the launcher stopped listening. */
    @Test fun newsAboutAppsAfterTheActivityIsGoneDoNoHarm() {
        start()
        controller.pause().stop().destroy()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "reload")
        idle()
        activity.refreshShortcuts()
        idle()
    }

    @Test fun withoutWorkProfileThereIsNoWorkTab() {
        start()
        swipe(1200f, 700f)
        assertEquals(View.GONE, list.findViewById<View>(R.id.tab_work).visibility)
    }

    @Test fun recentAppsFillAtMostTwoRowsNewestFirst() {
        addWorkProfile()
        start()
        val columns = (list.layoutManager as GridLayoutManager).spanCount
        swipe(1200f, 700f)
        // Starts every personal app from the search box, then one work app.
        for (name in personalNames + "Poczta") {
            search.setText(name)
            search.onEditorAction(EditorInfo.IME_ACTION_GO)
        }
        search.setText("")
        idle()
        assertEquals(personalNames.size + 1, launcherApps.started.size)
        assertEquals(work, launcherApps.started.last().second)
        val expected = (listOf("Poczta, Praca") + personalNames.reversed()).take(2 * columns)
        assertEquals(expected, rows().takeWhile { it != "|" })
        screenshot("drawer")
    }

    private fun key(code: Int, down: Boolean = true, meta: Int = 0) {
        val action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        activity.dispatchKeyEvent(KeyEvent(0, 0, action, code, 0, meta))
    }

    @Test fun startKeyOpensDrawerWithFocusedSearchAndStartAgainClosesIt() {
        start()
        key(KeyEvent.KEYCODE_META_LEFT)
        key(KeyEvent.KEYCODE_META_LEFT, down = false)
        idle()
        assertTrue(drawerVisible)
        assertTrue(search.isFocused)
        key(KeyEvent.KEYCODE_META_LEFT)
        key(KeyEvent.KEYCODE_META_LEFT, down = false)
        idle()
        assertFalse(drawerVisible)

        key(KeyEvent.KEYCODE_SEARCH)
        idle()
        assertTrue(drawerVisible)
        assertTrue(search.isFocused)
        key(KeyEvent.KEYCODE_ESCAPE)
        idle()
        assertFalse(drawerVisible)
    }

    @Test fun allAppsIntentOpensDrawerWithFocusedSearch() {
        start()
        controller.newIntent(Intent(Intent.ACTION_ALL_APPS))
        idle()
        assertTrue(drawerVisible)
        assertTrue(search.isFocused)
    }

    @Test fun startKeyCanStartTheLauncher() {
        controller = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_ALL_APPS)).setup()
        idle()
        assertTrue(drawerVisible)
        assertTrue(search.isFocused)
    }

    @Test fun altTabOpensThePreviousApp() {
        OpenApps.forget()
        start()
        swipe(1200f, 700f)
        search.setText("Mapy")
        search.onEditorAction(EditorInfo.IME_ACTION_GO)
        search.setText("Zegar")
        search.onEditorAction(EditorInfo.IME_ACTION_GO)
        idle()
        assertEquals(2, launcherApps.started.size)

        key(KeyEvent.KEYCODE_ALT_LEFT, meta = KeyEvent.META_ALT_ON)
        key(KeyEvent.KEYCODE_TAB, meta = KeyEvent.META_ALT_ON)
        idle()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.switcher).visibility)
        key(KeyEvent.KEYCODE_TAB, down = false, meta = KeyEvent.META_ALT_ON)
        key(KeyEvent.KEYCODE_ALT_LEFT, down = false)
        idle()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.switcher).visibility)
        assertEquals("app.zegar", launcherApps.started.last().first.packageName)

        key(KeyEvent.KEYCODE_TAB, meta = KeyEvent.META_ALT_ON)
        key(KeyEvent.KEYCODE_TAB, meta = KeyEvent.META_ALT_ON)
        key(KeyEvent.KEYCODE_ALT_LEFT, down = false)
        idle()
        assertEquals("app.mapy", launcherApps.started.last().first.packageName)
    }

    @Test fun typingFiltersBothProfilesAndTapLaunches() {
        addWorkProfile()
        start()
        swipe(1200f, 700f)
        search.setText("ma")
        idle()
        assertEquals(setOf("Mapy", "Mapy, Praca"), rows().toSet())
        screenshot("search")
        tap(rows().indexOf("Mapy, Praca"))
        assertEquals(listOf(ComponentName("app.mapy", "Main") to work), launcherApps.started)

        search.setText("xyz")
        idle()
        assertEquals(emptyList<String>(), rows())
        assertEquals(View.VISIBLE, activity.findViewById<TextView>(R.id.empty).visibility)
    }
}
