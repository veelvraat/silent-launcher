package io.github.veelvraat.silentlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherUserInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLauncherApps
import java.io.File
import java.util.concurrent.TimeUnit

/** Records started apps and marks every other profile as a work profile. */
@Implements(LauncherApps::class)
class FakeLauncherApps : ShadowLauncherApps() {
    val started = mutableListOf<Pair<ComponentName, UserHandle>>()

    @Implementation
    fun startMainActivity(component: ComponentName, user: UserHandle, bounds: Rect?, options: Bundle?) {
        started += component to user
    }

    @Implementation(minSdk = 35)
    fun getLauncherUserInfo(user: UserHandle): LauncherUserInfo = mock(LauncherUserInfo::class.java).also {
        `when`(it.userType).thenReturn(UserManager.USER_TYPE_PROFILE_MANAGED)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33, 36], qualifiers = "pl-rPL-w411dp-h891dp-xhdpi", shadows = [FakeLauncherApps::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val launcherApps =
        Shadow.extract<FakeLauncherApps>(context.getSystemService(LauncherApps::class.java))
    private val personal = Process.myUserHandle()
    private val work = UserHandle.getUserHandleForUid(10 * 100_000)
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()

    private val personalNames = listOf(
        "Zegar", "Aparat", "Żółw", "Mapy", "Banan", "Ćwiczenia", "Kalendarz", "Notatki",
        "Pogoda", "Radio", "Sklep", "Telefon", "Wiadomości", "Łódź",
    )

    @Before fun setUp() {
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("pl-PL"))
        personalNames.forEach { addApp(it, personal) }
    }

    private fun addApp(name: String, user: UserHandle) {
        val info = mock(LauncherActivityInfo::class.java)
        `when`(info.componentName).thenReturn(ComponentName("app.${normalize(name)}", "Main"))
        `when`(info.label).thenReturn(name)
        `when`(info.getBadgedIcon(anyInt()))
            .thenReturn(ColorDrawable(Color.HSVToColor(floatArrayOf((name.hashCode() and 0xff) * 1.4f, .6f, .9f))))
        launcherApps.addActivity(user, info)
    }

    private fun addWorkProfile() {
        shadowOf(context.getSystemService(UserManager::class.java)).addUserProfile(work)
        listOf("Poczta", "Mapy", "Arkusze").forEach { addApp(it, work) }
    }

    private fun start() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        // The app list loads on a background thread.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (list.adapter!!.itemCount == 0 && System.nanoTime() < deadline) { Thread.sleep(10); idle() }
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    private val list get() = activity.findViewById<RecyclerView>(R.id.list)
    private val search get() = activity.findViewById<EditText>(R.id.search)
    private val drawerVisible get() = activity.findViewById<View>(R.id.drawer).visibility == View.VISIBLE

    private fun swipe(fromY: Float, toY: Float, toX: Float = 400f) {
        fun send(action: Int, x: Float, y: Float) =
            activity.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, y, 0))
        send(MotionEvent.ACTION_DOWN, 400f, fromY)
        send(MotionEvent.ACTION_MOVE, (400f + toX) / 2, (fromY + toY) / 2)
        send(MotionEvent.ACTION_UP, toX, toY)
        idle()
    }

    /** All rows, including those off screen; "|" is the tabs row. */
    private fun rows(): List<String> {
        val adapter = list.adapter!!
        return (0 until adapter.itemCount).map {
            val holder = adapter.createViewHolder(list, adapter.getItemViewType(it))
            adapter.bindViewHolder(holder, it)
            holder.itemView.contentDescription?.toString() ?: "|"
        }
    }

    private fun tap(row: Int) {
        list.scrollToPosition(row)
        idle()
        list.findViewHolderForAdapterPosition(row)!!.itemView.performClick()
        idle()
    }

    private fun screenshot(name: String) {
        val dir = System.getProperty("screenshots") ?: return
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap).apply { drawColor(Color.rgb(40, 80, 90)) })
        File(dir).mkdirs()
        File(dir, "$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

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
        // The window is 1782 px high; 891 is the middle, where the button is.
        for (fromY in listOf(120f, 300f, 600f, 891f, 1300f, 1700f)) {
            swipe(fromY, fromY - 60)
            assertTrue("from $fromY", drawerVisible)
            controller.newIntent(Intent(Intent.ACTION_MAIN))
            idle()
            assertFalse(drawerVisible)
        }
        assertEquals(null, shadowOf(activity).nextStartedActivity)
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

    @Test @Config(qualifiers = "de-w411dp-h891dp-xhdpi")
    fun otherLanguagesFallBackToEnglish() {
        start()
        assertEquals("Search apps", search.hint)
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
