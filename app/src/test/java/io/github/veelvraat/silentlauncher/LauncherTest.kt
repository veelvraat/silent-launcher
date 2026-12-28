package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherUserInfo
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import androidx.recyclerview.widget.RecyclerView
import org.junit.Before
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
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.TimeUnit

/** Records started apps and marks every other profile as a work profile. */
@Implements(LauncherApps::class)
class FakeLauncherApps : ShadowLauncherApps() {
    val started = mutableListOf<Pair<ComponentName, UserHandle>>()
    val shortcuts = mutableListOf<ShortcutInfo>()
    val startedShortcuts = mutableListOf<ShortcutInfo>()
    var isDefault = true
    var isPaused = false

    /** The shortcuts on the home screen, as the system remembers them. */
    val pinned = mutableSetOf<ShortcutInfo>()
    var pinRequest: LauncherApps.PinItemRequest? = null

    @Implementation
    override fun hasShortcutHostPermission() = isDefault

    @Implementation
    override fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> {
        check(!isPaused)
        val flags = ReflectionHelpers.getField<Int>(query, "mQueryFlags")
        val found = if (flags == LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED) pinned else shortcuts
        return found.filter { it.userHandle == user }
    }

    @Implementation
    override fun pinShortcuts(packageName: String, ids: List<String>, user: UserHandle) {
        check(!isPaused)
        pinned.removeAll { it.`package` == packageName && it.userHandle == user && it.id !in ids }
        pinned += shortcuts.filter { it.`package` == packageName && it.userHandle == user && it.id in ids }
    }

    @Implementation
    fun getPinItemRequest(intent: Intent): LauncherApps.PinItemRequest? = pinRequest

    @Implementation
    fun getShortcutBadgedIconDrawable(shortcut: ShortcutInfo, density: Int): Drawable? = ColorDrawable(Color.CYAN)

    @Implementation
    fun getShortcutIconDrawable(shortcut: ShortcutInfo, density: Int): Drawable? = ColorDrawable(Color.MAGENTA)

    @Implementation
    override fun startShortcut(shortcut: ShortcutInfo, bounds: Rect?, options: Bundle?) { startedShortcuts += shortcut }

    @Implementation
    fun startMainActivity(component: ComponentName, user: UserHandle, bounds: Rect?, options: Bundle?) {
        started += component to user
    }

    var privateUser: UserHandle? = null
    var hidesPrivateSpace = false

    @Implementation(minSdk = 35)
    fun getLauncherUserInfo(user: UserHandle): LauncherUserInfo = mock(LauncherUserInfo::class.java).also {
        `when`(it.userType).thenReturn(
            if (user == privateUser) UserManager.USER_TYPE_PROFILE_PRIVATE else UserManager.USER_TYPE_PROFILE_MANAGED
        )
        if (android.os.Build.VERSION.SDK_INT >= 36) `when`(it.userConfig).thenReturn(
            Bundle().apply { putBoolean(LauncherUserInfo.PRIVATE_SPACE_ENTRYPOINT_HIDDEN, hidesPrivateSpace) }
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33, 36], qualifiers = "pl-rPL-w411dp-h891dp-xhdpi", shadows = [FakeLauncherApps::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class LauncherTest {
    protected val context: Context = RuntimeEnvironment.getApplication()
    protected val launcherApps =
        Shadow.extract<FakeLauncherApps>(context.getSystemService(LauncherApps::class.java))
    protected val personal = Process.myUserHandle()
    protected val work = UserHandle.getUserHandleForUid(10 * 100_000)
    protected lateinit var controller: ActivityController<MainActivity>
    protected val activity get() = controller.get()

    protected val personalNames = listOf(
        "Zegar", "Aparat", "Żółw", "Mapy", "Banan", "Ćwiczenia", "Kalendarz", "Notatki",
        "Pogoda", "Radio", "Sklep", "Telefon", "Wiadomości", "Łódź",
    )

    @Before fun setUp() {
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("pl-PL"))
        personalNames.forEach { addApp(it, personal) }
    }

    protected fun addApp(name: String, user: UserHandle, system: Boolean = false) {
        val info = mock(LauncherActivityInfo::class.java)
        `when`(info.componentName).thenReturn(ComponentName("app.${normalize(name)}", "Main"))
        `when`(info.label).thenReturn(name)
        `when`(info.applicationInfo).thenReturn(ApplicationInfo().apply { if (system) flags = ApplicationInfo.FLAG_SYSTEM })
        `when`(info.getBadgedIcon(anyInt()))
            .thenReturn(ColorDrawable(Color.HSVToColor(floatArrayOf((name.hashCode() and 0xff) * 1.4f, .6f, .9f))))
        launcherApps.addActivity(user, info)
    }

    protected fun addShortcut(name: String, rank: Int, fixed: Boolean = false, user: UserHandle = personal): ShortcutInfo {
        val info = mock(ShortcutInfo::class.java)
        `when`(info.`package`).thenReturn("app.chrome")
        `when`(info.id).thenReturn("id-$name")
        `when`(info.shortLabel).thenReturn(name)
        `when`(info.rank).thenReturn(rank)
        `when`(info.isEnabled).thenReturn(true)
        `when`(info.isDeclaredInManifest).thenReturn(fixed)
        `when`(info.userHandle).thenReturn(user)
        launcherApps.shortcuts += info
        return info
    }

    protected fun addWorkProfile() {
        shadowOf(context.getSystemService(UserManager::class.java)).addUserProfile(work)
        listOf("Poczta", "Mapy", "Arkusze").forEach { addApp(it, work) }
    }

    protected fun start() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        // The app list loads on a background thread.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (list.adapter!!.itemCount == 0 && System.nanoTime() < deadline) { Thread.sleep(10); idle() }
        idle()
    }

    protected fun idle() = shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    protected val list get() = activity.findViewById<RecyclerView>(R.id.list)
    protected val search get() = activity.findViewById<EditText>(R.id.search)
    protected val drawerVisible get() = activity.findViewById<View>(R.id.drawer).visibility == View.VISIBLE

    protected fun swipe(fromY: Float, toY: Float, toX: Float = 400f) {
        fun send(action: Int, x: Float, y: Float) =
            activity.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, y, 0))
        send(MotionEvent.ACTION_DOWN, 400f, fromY)
        send(MotionEvent.ACTION_MOVE, (400f + toX) / 2, (fromY + toY) / 2)
        send(MotionEvent.ACTION_UP, toX, toY)
        idle()
    }

    /** All rows, including those off screen; "|" is the tabs row. */
    protected fun rows(): List<String> {
        val adapter = list.adapter!!
        return (0 until adapter.itemCount).map {
            val holder = adapter.createViewHolder(list, adapter.getItemViewType(it))
            adapter.bindViewHolder(holder, it)
            holder.itemView.contentDescription?.toString() ?: "|"
        }
    }

    protected fun tap(row: Int) {
        list.scrollToPosition(row)
        idle()
        list.findViewHolderForAdapterPosition(row)!!.itemView.performClick()
        idle()
    }

    protected fun screenshot(name: String, screen: Activity = activity) {
        val dir = System.getProperty("screenshots") ?: return
        val view = screen.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap).apply { drawColor(Color.rgb(40, 80, 90)) })
        File(dir).mkdirs()
        File(dir, "$name-${android.os.Build.VERSION.SDK_INT}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
