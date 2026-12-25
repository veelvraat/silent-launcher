package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors
import kotlin.math.abs

/** Home screen: the wallpaper, and a drawer with all apps that opens with a swipe up. */
class MainActivity : Activity() {
    private lateinit var launcherApps: LauncherApps
    private lateinit var repository: AppRepository
    private lateinit var recentApps: RecentApps
    private lateinit var adapter: DrawerAdapter
    private lateinit var home: View
    private lateinit var drawer: View
    private lateinit var search: EditText
    private lateinit var list: RecyclerView

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private var appList: AppList? = null
    private var results: List<AppEntry> = emptyList()
    private var columns = 4
    private var workTab = false
    private var drawerOpen = false

    private var downX = 0f
    private var downY = 0f
    private var swipeAllowed = false
    private var swipeDone = false

    private val reloadTask = Runnable {
        loader.execute {
            val loaded = repository.load()
            main.post { if (!isDestroyed) { appList = loaded; render() } }
        }
    }

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()
        override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
        override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
    }

    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        launcherApps = getSystemService(LauncherApps::class.java)
        repository = AppRepository(this)
        recentApps = RecentApps(this)
        home = findViewById(R.id.home)
        drawer = findViewById(R.id.drawer)
        search = findViewById(R.id.search)
        list = findViewById(R.id.list)

        columns = (resources.configuration.screenWidthDp / 84).coerceAtLeast(4)
        adapter = DrawerAdapter(columns, ::launch) { work -> workTab = work; render() }
        list.adapter = adapter
        list.layoutManager = GridLayoutManager(this, columns).apply { spanSizeLookup = adapter.spans }

        findViewById<View>(R.id.change_launcher).setOnClickListener {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { render(); list.scrollToPosition(0) }
        })
        search.setOnEditorActionListener { _, _, _ ->
            results.firstOrNull()?.let(::launch)
            true
        }
        addAccessibleOpenAction()
        applyInsets()

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::closeDrawer)
        }
        launcherApps.registerCallback(packageCallback, main)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(profileReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(profileReceiver, filter)
        reload()
    }

    override fun onStop() {
        super.onStop()
        // Coming back from an app shows the home screen, not the drawer.
        closeDrawer(animate = false)
    }

    override fun onDestroy() {
        launcherApps.unregisterCallback(packageCallback)
        unregisterReceiver(profileReceiver)
        main.removeCallbacksAndMessages(null)
        loader.shutdown()
        super.onDestroy()
    }

    /** The Home button while the launcher is already in front. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        closeDrawer()
    }

    @SuppressLint("GestureBackNavigation") // Newer versions use the callback registered in onCreate.
    @Deprecated("Needed on Android 12 and older")
    override fun onBackPressed() = closeDrawer()

    /**
     * Swipe up opens the drawer from anywhere on the home screen, as soon as the finger has moved a little.
     * Swipe down closes it when its list is at the top, but only on release, so that scrolling does not close it.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val up = downY - event.y
        val density = resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                swipeAllowed = !drawerOpen || !list.canScrollVertically(-1)
                swipeDone = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> swipeAllowed = false
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (swipeAllowed && !swipeDone) {
                val vertical = abs(up) > abs(event.x - downX)
                val released = event.actionMasked == MotionEvent.ACTION_UP
                val open = !drawerOpen && up > OPEN_DISTANCE_DP * density
                val close = drawerOpen && released && -up > CLOSE_DISTANCE_DP * density
                if (vertical && (open || close)) {
                    swipeDone = true
                    // The views below must not treat the swipe as a tap.
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    if (open) openDrawer() else closeDrawer()
                }
            }
        }
        // The rest of a finished swipe must not scroll or tap the drawer that just opened.
        return swipeDone || super.dispatchTouchEvent(event)
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        render()
        list.scrollToPosition(0)
        home.visibility = View.INVISIBLE
        drawer.visibility = View.VISIBLE
        drawer.translationY = drawer.height / 3f
        drawer.alpha = 0f
        drawer.animate().translationY(0f).alpha(1f).setDuration(180).withEndAction(null).start()
        search.requestFocus()
        if (Build.VERSION.SDK_INT >= 30) search.windowInsetsController?.show(WindowInsets.Type.ime())
        else inputMethods().showSoftInput(search, 0)
    }

    private fun closeDrawer() = closeDrawer(animate = true)

    private fun closeDrawer(animate: Boolean) {
        if (!drawerOpen) return
        drawerOpen = false
        inputMethods().hideSoftInputFromWindow(search.windowToken, 0)
        home.visibility = View.VISIBLE
        val finish = Runnable {
            drawer.visibility = View.INVISIBLE
            search.setText("")
            search.clearFocus()
            workTab = false
        }
        drawer.animate().cancel()
        if (animate) drawer.animate().translationY(drawer.height / 3f).alpha(0f).setDuration(150).withEndAction(finish).start()
        else finish.run()
    }

    private fun inputMethods() = getSystemService(InputMethodManager::class.java)

    private fun reload() {
        // Merges bursts of events, such as many apps updating at once.
        main.removeCallbacks(reloadTask)
        main.postDelayed(reloadTask, if (appList == null) 0 else 200)
    }

    private fun render() {
        val data = appList ?: return
        val query = search.text.toString()
        if (query.isBlank()) {
            val byKey = data.apps.associateBy { it.key }
            val recent = recentApps.keys().mapNotNull(byKey::get).take(2 * columns)
            val showWork = workTab && data.hasWorkProfile
            results = emptyList()
            adapter.showAll(recent, data.apps.filter { it.isWork == showWork }, data.hasWorkProfile, showWork)
        } else {
            results = filterByName(data.apps, query) { it.searchName }
            adapter.showResults(results)
        }
        findViewById<View>(R.id.empty).visibility =
            if (query.isNotBlank() && results.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun launch(app: AppEntry) {
        try {
            launcherApps.startMainActivity(app.component, app.user, null, null)
            recentApps.add(app.key)
        } catch (_: RuntimeException) {
            // The app or profile may be gone, or blocked by the administrator.
            Toast.makeText(this, R.string.launch_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** Screen readers cannot swipe up on the home screen, so they get an action instead. */
    private fun addAccessibleOpenAction() {
        home.contentDescription = getString(R.string.app_name)
        home.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.open_apps)
                    )
                )
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action != AccessibilityNodeInfo.ACTION_CLICK) return super.performAccessibilityAction(host, action, args)
                openDrawer()
                return true
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyInsets() {
        drawer.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                view.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                view.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private companion object {
        const val OPEN_DISTANCE_DP = 24
        const val CLOSE_DISTANCE_DP = 64
    }
}
