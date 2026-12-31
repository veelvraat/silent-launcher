package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.LayoutInflater
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/** The launcher: home screen pages, and a drawer with all apps that opens with a swipe up. */
class MainActivity : Activity(), HomeScreen.Host {
    private lateinit var launcherApps: LauncherApps
    private lateinit var repository: AppRepository
    private lateinit var recentApps: RecentApps
    private lateinit var shortcuts: Shortcuts
    private lateinit var adapter: DrawerAdapter
    private lateinit var home: View
    private lateinit var store: ConfigStore
    private lateinit var homeScreen: HomeScreen
    private lateinit var drawer: View
    private lateinit var search: EditText
    private lateinit var list: RecyclerView
    private lateinit var switcher: View
    private lateinit var switcherApps: LinearLayout

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    override var appList: AppList? = null
        private set
    private var results: List<AppEntry> = emptyList()
    private var columns = 4
    private var tab = PERSONAL
    private var drawerOpen = false
    private var appMenu: PopupMenu? = null
    private val keys = KeyboardTracker()
    private var switcherOpen = false
    private var switchIndex = 0
    private var switchApps: List<AppEntry> = emptyList()

    private var downX = 0f
    private var downY = 0f
    private var swipeAllowed = false
    private var swipeDone = false
    private var lastX = 0f
    private var lastY = 0f

    /** Gets all touch events until the finger is lifted. */
    private var systemGestureHeight = 0
    private var gestureHandler: ((MotionEvent) -> Unit)? = null

    /** News about apps can still arrive just after this activity was destroyed, for example by unfolding the phone. */
    private fun load(task: () -> Unit) {
        if (!loader.isShutdown) loader.execute(task)
    }

    private var themedIcons = false

    private val reloadTask = Runnable {
        val themed = homeScreen.config.themedIcons
        themedIcons = themed
        load {
            val loaded = repository.load(themed).withPinned(shortcuts.pinned())
            val startApps = if (store.isNew) startApps(this, loaded) else emptyList()
            main.post {
                if (isDestroyed) return@post
                appList = loaded
                render()
                homeScreen.addStartApps(startApps)
                homeScreen.render()
                applyDrawerIconSize()
            }
        }
    }

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            homeScreen.removePackage(packageName, repository.profileOf(user))
            reload()
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) = reload()
        override fun onPackageChanged(packageName: String, user: UserHandle) = reload()
        override fun onShortcutsChanged(packageName: String, changed: MutableList<ShortcutInfo>, user: UserHandle) {
            val app = PackageId(packageName, repository.profileOf(user))
            if (homeScreen.config.shortcuts.any { it.app == app }) refreshShortcuts()
        }
        override fun onPackagesSuspended(names: Array<out String>, user: UserHandle) = reload()
        override fun onPackagesUnsuspended(names: Array<out String>, user: UserHandle) = reload()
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
        shortcuts = Shortcuts(this)
        home = findViewById(R.id.home)
        drawer = findViewById(R.id.drawer)
        search = findViewById(R.id.search)
        list = findViewById(R.id.list)
        switcher = findViewById(R.id.switcher)
        switcherApps = findViewById(R.id.switcher_apps)

        columns = drawerColumns(resources.configuration)
        adapter = DrawerAdapter(
            columns, ::launch, ::holdInDrawer, ::showTab, ::pause,
            onAddPrivateApps = {
                openForPrivateSpace { if (Build.VERSION.SDK_INT >= 35) launcherApps.getAppMarketActivityIntent(null, it) else null }
            },
            onPrivateSettings = {
                openForPrivateSpace { if (Build.VERSION.SDK_INT >= 36) launcherApps.privateSpaceSettingsIntent else null }
            },
        )
        list.adapter = adapter
        list.layoutManager = GridLayoutManager(this, columns).apply { spanSizeLookup = adapter.spans }

        // After unfolding or rotating, the icons show at once instead of when the list has loaded again.
        @Suppress("DEPRECATION")
        appList = lastNonConfigurationInstance as? AppList
        store = ConfigStore(this)
        homeScreen = HomeScreen(this, store, this)
        savedInstanceState?.let {
            homeScreen.widgets.restoreState(it)
            homeScreen.showPage(it.getInt("page"), animate = false)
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
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::goBack)
        }
        launcherApps.registerCallback(packageCallback, main)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            if (Build.VERSION.SDK_INT >= 35) {
                addAction(Intent.ACTION_PROFILE_ADDED)
                addAction(Intent.ACTION_PROFILE_REMOVED)
                addAction(Intent.ACTION_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(profileReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(profileReceiver, filter)
        reload()
    }

    override fun onStart() {
        super.onStart()
        homeScreen.onStart()
        // It can be seen only after this becomes the default launcher.
        if (appList?.let { (it.privateSpace == null) != (repository.privateSpace() == null) } == true) reload()
        // The settings screen may have changed it.
        window.hideStatusBar(homeScreen.config.hideStatusBar)
        if (homeScreen.config.themedIcons != themedIcons) reload()
        registerAllAppsAction(this)
        home.post(::applyDrawerIconSize)
    }

    override fun onResume() {
        super.onResume()
        visible = true
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    /** The system does not always recreate the activity for a new size, but the layout depends on it. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!currentScreen().matches(store.screen) || drawerColumns(newConfig) != columns) recreate()
    }

    private fun drawerColumns(of: Configuration) = (of.screenWidthDp / 84).coerceAtLeast(4)

    @Deprecated("The replacement needs AndroidX")
    override fun onRetainNonConfigurationInstance(): Any? = appList

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", homeScreen.workspace.currentPage)
        homeScreen.widgets.saveState(outState)
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        homeScreen.widgets.onActivityResult(requestCode, resultCode, data)
    }

    override fun onStop() {
        super.onStop()
        gestureHandler = null
        appMenu?.dismiss()
        homeScreen.onStop()
        hideSwitcher()
        keys.reset()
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

    /** The Home button or the system's swipe up, from an app or from the launcher itself. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            Intent.ACTION_ALL_APPS, ACTION_START_MENU -> toggleStartMenu()
            ACTION_SWITCH -> stepSwitcher(
                intent.getBooleanExtra(EXTRA_SWITCH_BACK, false),
                intent.getBooleanExtra(EXTRA_FROM_APP, false),
            )
            ACTION_SWITCH_COMMIT -> commitSwitcher()
            ACTION_SWITCH_CANCEL -> hideSwitcher()
            else -> {
                hideSwitcher()
                goBack()
                homeScreen.showPage(homeScreen.config.home, animate = hasWindowFocus())
            }
        }
    }

    /**
     * Start opens the app list with the search box ready. Alt+Tab moves through apps opened from this launcher.
     * These keys are handled here when Android delivers them to the launcher.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val press = keys.press(event)
        if (press.action != KeyAction.NONE) {
            when (press.action) {
                KeyAction.START -> toggleStartMenu()
                KeyAction.SWITCH_FORWARD -> stepSwitcher(back = false, fromApp = false)
                KeyAction.SWITCH_BACK -> stepSwitcher(back = true, fromApp = false)
                KeyAction.SWITCH_COMMIT -> commitSwitcher()
                KeyAction.SWITCH_CANCEL -> hideSwitcher()
                KeyAction.ESCAPE -> if (switcherOpen) hideSwitcher() else goBack()
                KeyAction.NONE -> Unit
            }
        }
        return press.used || super.dispatchKeyEvent(event)
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data?.add(
            KeyboardShortcutGroup(
                getString(R.string.app_name),
                listOf(
                    KeyboardShortcutInfo(getString(R.string.open_apps), KeyEvent.KEYCODE_META_LEFT, 0),
                    KeyboardShortcutInfo(getString(R.string.switch_apps), KeyEvent.KEYCODE_TAB, KeyEvent.META_ALT_ON),
                ),
            ),
        )
    }

    @SuppressLint("GestureBackNavigation") // Newer versions use the callback registered in onCreate.
    @Deprecated("Needed on Android 12 and older")
    override fun onBackPressed() = goBack()

    /** Closes whatever is open, the notifications too, but stays on the same page. */
    private fun goBack() {
        appMenu?.dismiss()
        if (switcherOpen) {
            hideSwitcher()
            return
        }
        val wasOpen = homeScreen.cancelModes() || drawerOpen
        closeDrawer()
        if (!wasOpen) homeScreen.leaveNotifications()
    }

    /** With gesture navigation, a swipe up from the very bottom means Home and must not open the drawer. */
    private fun startsSystemGesture(event: MotionEvent) = event.y >= window.decorView.height - systemGestureHeight

    /**
     * Swipe up opens the drawer from anywhere on the home screen, as soon as the finger has moved a little.
     * Swipe down on the home screen opens the system notifications in the same way.
     * In the drawer, swipe down closes it when its list is at the top, but only on release, so that scrolling does not close it.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        lastX = event.x
        lastY = event.y
        gestureHandler?.let { handler ->
            val ends = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
            if (event.actionMasked != MotionEvent.ACTION_DOWN) {
                if (ends) gestureHandler = null
                handler(event)
                return true
            }
            gestureHandler = null
        }
        val up = downY - event.y
        val density = resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                swipeAllowed = if (drawerOpen) !list.canScrollVertically(-1)
                else !homeScreen.isBusy && !startsSystemGesture(event) && !homeScreen.workspace.scrollsVerticallyAt(downX, downY)
                swipeDone = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> swipeAllowed = false
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (swipeAllowed && !swipeDone && !homeScreen.workspace.isScrolling) {
                val vertical = abs(up) > abs(event.x - downX)
                val released = event.actionMasked == MotionEvent.ACTION_UP
                val open = !drawerOpen && up > OPEN_DISTANCE_DP * density
                val notifications = !drawerOpen && homeScreen.config.swipeDown && -up > OPEN_DISTANCE_DP * density
                val close = drawerOpen && released && -up > CLOSE_DISTANCE_DP * density
                if (vertical && (open || notifications || close)) {
                    swipeDone = true
                    cancelTouchInViews()
                    when {
                        open -> openDrawer()
                        notifications -> openSystemNotifications()
                        else -> closeDrawer()
                    }
                }
            }
        }
        // The rest of a finished swipe must not scroll or tap the drawer that just opened.
        return swipeDone || super.dispatchTouchEvent(event)
    }

    /** Android has no public way to do this, but launchers have always used this one. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun openSystemNotifications() {
        try {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel")
                .invoke(getSystemService("statusbar"))
        } catch (e: ReflectiveOperationException) {
            Log.w("SilentLauncher", "Cannot open the system notifications", e)
        }
    }

    /** The views must not treat the rest of the gesture as a tap or a scroll. */
    private fun cancelTouchInViews() {
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, lastX, lastY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun captureGesture(handler: (MotionEvent) -> Unit) {
        cancelTouchInViews()
        gestureHandler = handler
    }

    /** Long press in the drawer: shows a menu, but when the finger moves, the app follows it to the home screen. */
    private fun holdInDrawer(view: View, app: AppEntry) {
        list.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val menu = appMenu(view, app)
        menu.menu.add(R.string.uninstall).setEnabled(app.canUninstall).setOnMenuItemClickListener {
            uninstall(app)
            true
        }
        menu.show()
        val startX = lastX
        val startY = lastY
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        captureGesture { event ->
            if (event.actionMasked != MotionEvent.ACTION_MOVE) return@captureGesture
            if (hypot(event.x - startX, event.y - startY) <= slop) return@captureGesture
            menu.dismiss()
            if (homeScreen.config.locked || app.profile == PRIVATE) {
                gestureHandler = {}
                toast(if (app.profile == PRIVATE) R.string.private_only_in_list else R.string.layout_locked)
            } else {
                closeDrawer()
                homeScreen.startDragNew(app, event.x, event.y)
            }
        }
    }

    override fun appMenu(anchor: View, app: AppEntry): PopupMenu {
        val menu = PopupMenu(this, anchor)
        for (shortcut in shortcuts.of(app)) {
            menu.menu.add(shortcut.shortLabel).setIcon(shortcuts.icon(shortcut)).setOnMenuItemClickListener {
                start(app) { shortcuts.start(shortcut) }
                true
            }
        }
        if (Build.VERSION.SDK_INT >= 29) menu.setForceShowIcon(true)
        appMenu = menu
        return menu
    }

    /** The list loads again when the system reports the change. */
    private fun pause(profile: String, paused: Boolean) {
        if (Build.VERSION.SDK_INT < 28) return
        load {
            try {
                repository.pause(profile, paused)
            } catch (_: SecurityException) {
                main.post { toast(R.string.work_pause_failed) }
            }
        }
    }

    /** The store or the system settings, inside the private space. */
    private fun openForPrivateSpace(screen: (UserHandle) -> IntentSender?) {
        try {
            val sender = repository.userFor(PRIVATE)?.let(screen) ?: return toast(R.string.launch_failed)
            startIntentSender(sender, null, 0, 0, 0)
        } catch (_: IntentSender.SendIntentException) {
            toast(R.string.launch_failed)
        } catch (_: RuntimeException) {
            toast(R.string.launch_failed)
        }
    }

    /** The system asks before it does anything. */
    private fun uninstall(app: AppEntry) {
        val request = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", app.component.packageName, null))
            .putExtra(Intent.EXTRA_USER, app.user)
        try {
            startActivity(request)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.launch_failed)
        }
    }

    /** Start opens the list, or closes it when the search box already has the keys. */
    private fun toggleStartMenu() {
        if (switcherOpen) hideSwitcher()
        if (drawerOpen && search.hasFocus()) closeDrawer() else showStartMenu()
    }

    private fun showStartMenu() {
        appMenu?.dismiss()
        homeScreen.cancelModes()
        homeScreen.leaveNotifications(animate = false)
        hideSwitcher()
        if (drawerOpen) focusSearch() else openDrawer()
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
        focusSearch()
    }

    /** The search box takes the keys at once, so a hardware keyboard can type the name straight away. */
    private fun focusSearch() {
        search.isFocusable = true
        search.isFocusableInTouchMode = true
        search.requestFocus()
        search.post {
            if (!drawerOpen || isDestroyed) return@post
            search.requestFocus()
        }
        val hardKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS &&
            resources.configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        if (hardKeyboard) inputMethods().hideSoftInputFromWindow(search.windowToken, 0)
        else if (Build.VERSION.SDK_INT >= 30) search.windowInsetsController?.show(WindowInsets.Type.ime())
        else inputMethods().showSoftInput(search, 0)
    }

    private fun recentEntries(): List<AppEntry> {
        val data = appList ?: return emptyList()
        val byKey = data.apps.associateBy { it.key }
        return recentApps.keys().mapNotNull(byKey::get)
    }

    /**
     * The first Alt+Tab chooses the previous app: the newest one from the home screen, or the one before
     * that when another app is in front. Further Tabs move the choice. Releasing Alt opens it.
     */
    private fun stepSwitcher(back: Boolean, fromApp: Boolean) {
        if (!switcherOpen) {
            switchApps = recentEntries().take(SWITCH_LIMIT)
            if (switchApps.isEmpty()) return
            switchIndex = if (fromApp && switchApps.size > 1) 1 else 0
            if (back) switchIndex = switchApps.lastIndex
            switcherOpen = true
            appMenu?.dismiss()
            homeScreen.cancelModes()
            closeDrawer(animate = false)
            showSwitcher()
        } else if (switchApps.isNotEmpty()) {
            val count = switchApps.size
            switchIndex = if (back) (switchIndex - 1 + count) % count else (switchIndex + 1) % count
            showSwitcher()
        }
    }

    private fun showSwitcher() {
        switcherApps.removeAllViews()
        val inflater = LayoutInflater.from(this)
        switchApps.forEachIndexed { index, app ->
            val item = inflater.inflate(R.layout.item_app, switcherApps, false)
            item.findViewById<ImageView>(R.id.icon).apply {
                setImageDrawable(app.icon)
                val size = minOf(drawerIconPx(), (80 * resources.displayMetrics.density).toInt())
                layoutParams = layoutParams.apply { width = size; height = size }
            }
            item.findViewById<TextView>(R.id.label).text = app.label
            item.setBackgroundResource(R.drawable.switcher_item)
            item.isSelected = index == switchIndex
            item.contentDescription = app.description(this).joinToString()
            item.setOnClickListener {
                switchIndex = index
                commitSwitcher()
            }
            val size = (88 * resources.displayMetrics.density).toInt()
            switcherApps.addView(item, LinearLayout.LayoutParams(size, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        switcher.visibility = View.VISIBLE
        switcherApps.getChildAt(switchIndex)?.let { chosen ->
            switcher.post { (switcher as android.widget.HorizontalScrollView).smoothScrollTo(chosen.left, 0) }
        }
    }

    private fun commitSwitcher() {
        if (!switcherOpen) return
        val app = switchApps.getOrNull(switchIndex)
        hideSwitcher()
        if (app != null) launch(app)
    }

    private fun hideSwitcher() {
        if (!switcherOpen && switcher.visibility != View.VISIBLE) return
        switcherOpen = false
        switchApps = emptyList()
        switcher.visibility = View.GONE
        switcherApps.removeAllViews()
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
            tab = PERSONAL
        }
        drawer.animate().cancel()
        if (animate) drawer.animate().translationY(drawer.height / 3f).alpha(0f).setDuration(150).withEndAction(finish).start()
        else finish.run()
    }

    override fun refreshShortcuts() = load {
        val pinned = shortcuts.pinned()
        main.post {
            if (isDestroyed) return@post
            appList = appList?.withPinned(pinned)
            homeScreen.render()
        }
    }

    private fun inputMethods() = getSystemService(InputMethodManager::class.java)

    private fun reload() {
        // Merges bursts of events, such as many apps updating at once.
        main.removeCallbacks(reloadTask)
        main.postDelayed(reloadTask, if (appList == null) 0 else 200)
    }

    private fun showTab(chosen: String) {
        tab = chosen
        if (search.text.isNotEmpty()) search.setText("") else render()
    }

    /**
     * The layout of this screen decides how large the icons are, so the drawer follows whenever that layout changes.
     */
    private fun applyDrawerIconSize() {
        val size = drawerIconPx()
        if (adapter.iconPx == size) return
        adapter.iconPx = size
        adapter.notifyDataSetChanged()
    }

    private fun drawerIconPx(): Int {
        val density = resources.displayMetrics.density
        val caption = captionPx()
        val room = drawerCellPx() - (8 * density).toInt()
        return drawerIconPx(homeScreen.shownIconPx(), homeScreen.config.showLabels, caption, room)
    }

    private fun captionPx(): Int {
        val density = resources.displayMetrics.density
        val sample = (0 until list.childCount).map(list::getChildAt).firstOrNull { it.findViewById<View>(R.id.label) != null }
            ?: LayoutInflater.from(this).inflate(R.layout.item_app, list, false)
        return sample.findViewById<TextView>(R.id.label).lineHeight + (4 * density).toInt()
    }

    /** Width of one cell in the drawer, or of the whole screen before the list has been laid out. */
    private fun drawerCellPx(): Int {
        val width = list.width.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels - list.paddingLeft - list.paddingRight)
        return (width / columns).coerceAtLeast(1)
    }

    private fun render() {
        applyDrawerIconSize()
        val data = appList ?: return
        val query = search.text.toString()
        // As in other launchers, this is how to get to it when it is hidden.
        val findsPrivate = data.privateSpace != null && normalize(query).trim() == normalize(getString(R.string.private_space))
        if (query.isBlank() || findsPrivate) {
            val byKey = data.apps.associateBy { it.key }
            val recent = recentApps.keys().mapNotNull(byKey::get).take(2 * columns)
            val hasPrivate = findsPrivate || data.privateSpace?.isHidden == false
            val shown = when {
                findsPrivate || tab == PRIVATE && hasPrivate -> PRIVATE
                tab == WORK && data.hasWorkProfile -> WORK
                else -> PERSONAL
            }
            results = emptyList()
            adapter.showAll(
                if (findsPrivate) emptyList() else recent,
                data.apps.filter { it.tab == shown },
                DrawerTabs(
                    shown, data.hasWorkProfile, hasPrivate,
                    canPause = shown == PRIVATE || shown == WORK && Build.VERSION.SDK_INT >= 28 && isDefaultLauncher(),
                    isPaused = if (shown == PRIVATE) data.privateSpace?.isLocked == true else data.isWorkPaused,
                ),
            )
        } else {
            results = filterByName(data.apps, query) { it.searchName }
            adapter.showResults(results)
        }
        findViewById<View>(R.id.empty).visibility =
            if (query.isNotBlank() && !findsPrivate && results.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun launch(app: AppEntry) = start(app) {
        launcherApps.startMainActivity(app.component, app.user, null, null)
    }

    override fun launch(shortcut: PinnedShortcut) = start(null) { shortcuts.start(shortcut.info) }

    private fun start(app: AppEntry?, action: () -> Unit) {
        try {
            action()
            // The recent apps are also visible while the private space is locked.
            if (app != null && app.profile != PRIVATE) recentApps.add(app.key)
        } catch (_: RuntimeException) {
            // The app or profile may be gone, or blocked by the administrator.
            toast(R.string.launch_failed)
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
                info.addAction(
                    AccessibilityNodeInfo.AccessibilityAction(
                        AccessibilityNodeInfo.ACTION_LONG_CLICK, getString(R.string.edit_pages)
                    )
                )
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                when (action) {
                    AccessibilityNodeInfo.ACTION_CLICK -> openDrawer()
                    AccessibilityNodeInfo.ACTION_LONG_CLICK -> homeScreen.openEditor()
                    else -> return super.performAccessibilityAction(host, action, args)
                }
                return true
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyInsets() {
        if (Build.VERSION.SDK_INT >= 29) {
            findViewById<View>(R.id.main).setOnApplyWindowInsetsListener { view, insets ->
                @Suppress("DEPRECATION")
                systemGestureHeight = insets.mandatorySystemGestureInsets.bottom
                view.onApplyWindowInsets(insets)
            }
        }
        home.padForSystemBars()
        findViewById<View>(R.id.editor).padForSystemBars()
        drawer.padForSystemBars(keyboard = true)
        window.drawBehindSystemBars()
    }

    companion object {
        /** The keyboard service uses this to know whether Alt+Tab starts from another app. */
        @JvmField @Volatile var visible = false
        private const val OPEN_DISTANCE_DP = 24
        private const val CLOSE_DISTANCE_DP = 64
        private const val SWITCH_LIMIT = 8
    }
}
