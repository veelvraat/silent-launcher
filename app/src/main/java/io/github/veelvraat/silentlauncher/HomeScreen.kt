package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The home screen pages: shows them, and handles dragging, resizing and editing. */
class HomeScreen(private val activity: Activity, private val store: ConfigStore, private val host: Host) {
    interface Host {
        val appList: AppList?
        fun launch(app: AppEntry)
        fun launch(shortcut: PinnedShortcut)

        /** Loads [AppList.pinned] again and renders. */
        fun refreshShortcuts()

        /** A menu with the app's shortcuts, empty when it has none. More can be added before it is shown. */
        fun appMenu(anchor: View, app: AppEntry): PopupMenu

        /** Sends the rest of the current touch gesture to the handler instead of the views. */
        fun captureGesture(handler: (MotionEvent) -> Unit)
    }

    val widgets = Widgets(activity, this)
    private val shortcuts = Shortcuts(activity)
    val workspace: Workspace = activity.findViewById(R.id.workspace)
    var config = store.load().normalized()
        private set

    private val layer: FrameLayout = activity.findViewById(R.id.drag_layer)
    private val indicator: PageIndicator = activity.findViewById(R.id.indicator)
    private val removeZone: TextView = activity.findViewById(R.id.remove_zone)
    private val resizeFrame: ResizeFrame = activity.findViewById(R.id.resize_frame)
    val welcome = WelcomeCard(activity, workspace, store.isNew)
    private val editor = PageEditor(activity, this)
    private val notifications = NotificationsPage(activity, this, host)
    private var badges: Map<PackageId, Int> = emptyMap()
    private val density = activity.resources.displayMetrics.density
    private var started = false
    private var drag: Drag? = null

    val isBusy get() = editor.isOpen || resizeFrame.visibility == View.VISIBLE || drag != null || workspace.isScrolling

    init {
        workspace.onPageChanged = ::showIndicator
        workspace.onLongPress = ::onLongPress
        render()
    }

    fun onStart() {
        welcome.onStart()
        started = true
        widgets.startListening()
        // The settings screen or a new shortcut may have changed the file.
        readAgain()
        ConfigStore.onChangedElsewhere = ::readAgain
        widgets.deleteUnused()
        NotificationListener.reconnect(activity)
        Notifications.onChanged = ::showNotifications
        showNotifications()
    }

    fun onStop() {
        started = false
        ConfigStore.onChangedElsewhere = null
        Notifications.onChanged = null
        cancelModes()
        widgets.stopListening()
    }

    private fun readAgain() {
        val stored = store.load().normalized()
        if (stored != config) {
            config = stored
            store.save(config)
            keepUsedShortcuts()
            render()
        }
        // New ones, or all of them when this has just become the default launcher.
        val pinned = host.appList?.pinned ?: return
        if (config.shortcuts.any { it !in pinned }) host.refreshShortcuts()
    }

    private fun keepUsedShortcuts() = shortcuts.keepOnly((store.layouts().shortcuts + config.shortcuts).toSet())

    /** Returns true when there was something to close. */
    fun cancelModes(): Boolean {
        val wasBusy = editor.isOpen || resizeFrame.visibility == View.VISIBLE
        drag?.finish(commit = false)
        resizeFrame.hide()
        editor.close()
        return wasBusy
    }

    fun update(change: (LauncherConfig) -> LauncherConfig) {
        // While stopped, the settings screen may have written newer values.
        val base = if (started) config else store.load().normalized()
        val changed = change(base)
        if (changed == config) return
        config = changed
        store.save(changed)
        render()
    }

    /** Changes more than the layout of this screen. */
    fun updateAll(change: (Layouts) -> Layouts) {
        store.update(change)
        val changed = store.load().normalized()
        if (changed == config) return
        config = changed
        render()
    }

    /** The widgets on all screens. */
    fun usedWidgets() = store.layouts().widgets + config.widgets

    fun showPage(index: Int, animate: Boolean = true) = workspace.showPage(index, animate)

    /** Returns true when the notifications were open. */
    fun leaveNotifications(animate: Boolean = true): Boolean {
        if (!workspace.showsNotifications) return false
        showPage(config.home, animate)
        return true
    }

    /** Fills the bottom row of the first page, unless the user has already changed something. */
    fun addStartApps(apps: List<AppEntry>) {
        if (!store.isNew || apps.isEmpty()) return
        update { config ->
            val shown = apps.take(config.columns)
            val left = (config.columns - shown.size) / 2
            config.withPage(config.home, shown.mapIndexed { i, app -> AppItem(app.id, app.label, left + i, config.rows - 1) })
        }
    }

    fun openEditor() {
        leaveNotifications(animate = false)
        resizeFrame.hide()
        editor.open()
    }

    /**
     * Updates the pages, also whenever any app on the phone changes. Widgets that stay on their page are not
     * detached even for a moment, because some would flicker or load their content again.
     */
    fun render() {
        badges = badgeCounts(Notifications.all, config)
        workspace.home = config.home
        while (workspace.pageCount > config.pages.size) workspace.removeViewAt(workspace.childCount - 1)
        while (workspace.pageCount < config.pages.size) workspace.addView(PageLayout(activity))
        config.pages.forEachIndexed { i, page ->
            val layout = workspace.page(i)
            layout.configure(config)
            layout.show(page.items.map { item ->
                item to when (item) {
                    is AppItem -> iconView(item)
                    is ShortcutItem -> shortcutView(item)
                    is WidgetItem -> widgets.viewFor(item) ?: missingWidgetView(i, item)
                }
            })
        }
        drag?.hideSource()
        widgets.forgetViewsExcept(config)
        if (workspace.currentPage >= config.pages.size) workspace.showPage(config.pages.size - 1, animate = false)
        showIndicator()
        notifications.render()
    }

    /** Only updates the badges, so that a notification never disturbs the pages. */
    private fun showNotifications() {
        badges = badgeCounts(Notifications.all, config)
        config.pages.forEachIndexed { i, page ->
            for (item in page.items) if (item is AppItem) {
                workspace.page(i).childFor(item)?.let { showBadge(it, item) }
            }
        }
        notifications.render()
    }

    private fun showBadge(view: View, item: AppItem) {
        val app = host.appList?.byId?.get(item.app) ?: return
        val count = badges[item.app.packageId] ?: 0
        view.findViewById<BadgedIconView>(R.id.icon).badge = count
        view.contentDescription = (app.description(activity) + listOfNotNull(
            if (count > 0) activity.resources.getQuantityString(R.plurals.notification_count, count, count) else null,
        )).joinToString()
    }

    private fun showIndicator() = indicator.show(config.pages.size, workspace.currentPage, config.home)

    /** The size of an icon on a page, as [PageLayout] draws it. */
    fun shownIconPx(): Int {
        val iconPx = (config.iconSize * density).toInt()
        if (workspace.pageCount == 0) return iconPx.coerceAtLeast(1)
        val page = workspace.page(config.home.coerceIn(0, workspace.pageCount - 1))
        if (page.width == 0 || page.height == 0) return iconPx.coerceAtLeast(1)
        val labelHeight = if (!config.showLabels) 0 else labelLineHeight() + (6 * density).toInt()
        return iconPxInCell(iconPx, page.width / config.columns, page.height / config.rows, labelHeight, density)
    }

    private fun labelLineHeight(): Int {
        val page = workspace.page(config.home.coerceIn(0, workspace.pageCount - 1))
        for (i in 0 until page.childCount) {
            page.getChildAt(i).findViewById<TextView>(R.id.label)?.lineHeight?.takeIf { it > 0 }?.let { return it }
        }
        return LayoutInflater.from(activity).inflate(R.layout.item_app, page, false)
            .findViewById<TextView>(R.id.label).lineHeight
    }

    private fun itemView(label: String): View {
        val view = LayoutInflater.from(activity).inflate(R.layout.item_app, workspace, false)
        (view as LinearLayout).gravity = Gravity.CENTER
        view.setPadding(0, 0, 0, 0)
        view.contentDescription = label
        view.findViewById<TextView>(R.id.label).apply {
            text = label
            visibility = if (config.showLabels) View.VISIBLE else View.GONE
            setShadowLayer(4 * density, 0f, density, Color.BLACK)
        }
        return view
    }

    private fun iconView(item: AppItem): View {
        val apps = host.appList
        val app = apps?.byId?.get(item.app)
        val view = itemView(app?.label ?: item.label)
        val icon = view.findViewById<ImageView>(R.id.icon)
        if (app != null) {
            showBadge(view, item)
            icon.setImageDrawable(app.icon)
            if (app.isPaused) view.alpha = PAUSED_ALPHA
            view.setOnClickListener { host.launch(app) }
        } else if (apps != null) {
            icon.setImageDrawable(activity.packageManager.defaultActivityIcon)
            view.alpha = PAUSED_ALPHA
            view.setOnClickListener { activity.toast(R.string.app_missing) }
        }
        return view
    }

    private fun shortcutView(item: ShortcutItem): View {
        val apps = host.appList
        val pinned = apps?.pinned?.get(item.shortcut)
        val view = itemView(pinned?.label?.ifEmpty { null } ?: item.label)
        val icon = view.findViewById<ImageView>(R.id.icon)
        if (apps != null) icon.setImageDrawable(pinned?.icon ?: activity.packageManager.defaultActivityIcon)
        if (pinned != null && pinned.info.isEnabled) {
            view.setOnClickListener { host.launch(pinned) }
        } else if (apps != null) {
            view.alpha = PAUSED_ALPHA
            view.setOnClickListener { activity.toast(R.string.shortcut_missing) }
        }
        return view
    }

    private fun missingWidgetView(page: Int, item: WidgetItem): View =
        TextView(activity).apply {
            setText(R.string.widget_missing)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.panel)
            setOnClickListener { widgets.reconnect(page, item) }
        }

    fun removePackage(packageName: String, profile: String) =
        updateAll { it.withoutPackage(PackageId(packageName, profile)) }

    // Dragging

    private fun onLongPress(x: Float, y: Float) {
        if (workspace.showsNotifications) return
        val pageIndex = workspace.currentPage
        val page = workspace.current()
        val view = page.childAt(x, y)
        workspace.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val item = (view?.layoutParams as? PageLayout.Cells)?.item
        val menu = if (view != null && item is AppItem) shortcutMenu(view, item) else null
        // When locked, every long press leads to the editor, so that the settings are always within reach.
        if (view == null || item == null || config.locked) {
            host.captureGesture {}
            if (menu == null) return openEditor()
            menu.menu.add(R.string.wallpaper_and_settings).setOnMenuItemClickListener { openEditor(); true }
            menu.show()
            return
        }
        val origin = page.windowPosition()
        startDrag(item, pageIndex, view, origin[0] + x, origin[1] + y, menu)
        menu?.show()
    }

    private fun shortcutMenu(view: View, item: AppItem): PopupMenu? {
        val app = host.appList?.byId?.get(item.app) ?: return null
        return host.appMenu(view, app).takeIf { it.menu.size() > 0 }
    }

    /** Starts dragging an app from the drawer to the current page. */
    fun startDragNew(app: AppEntry, x: Float, y: Float) {
        leaveNotifications(animate = false)
        startDrag(AppItem(app.id, app.label), null, null, x, y)
    }

    /** The menu stays open only as long as the finger does not move the item. */
    private fun startDrag(item: HomeItem, fromPage: Int?, source: View?, x: Float, y: Float, menu: PopupMenu? = null) {
        drag?.finish(commit = false)
        val current = Drag(item, fromPage, source, x, y, menu)
        drag = current
        host.captureGesture { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> current.moveTo(event.x, event.y)
                MotionEvent.ACTION_UP -> { current.moveTo(event.x, event.y); current.finish(commit = true) }
                MotionEvent.ACTION_CANCEL -> current.finish(commit = false)
            }
        }
    }

    private inner class Drag(
        private val item: HomeItem,
        private val fromPage: Int?,
        private val source: View?,
        private val startX: Float,
        private val startY: Float,
        private val menu: PopupMenu?,
    ) {
        private val shadow: View
        private val grabX: Float
        private val grabY: Float
        private var moved = fromPage == null
        private var overRemove = false
        private var target: HomeItem? = null
        private var edge = 0
        private val turnPage = object : Runnable {
            override fun run() {
                val next = workspace.currentPage + edge
                if (next !in config.pages.indices) return
                workspace.current().showTarget(null)
                target = null
                showPage(next)
                layer.postDelayed(this, EDGE_REPEAT_MS)
            }
        }

        init {
            val page = workspace.current()
            val width = (page.cellWidth * item.w).roundToInt()
            val height = (page.cellHeight * item.h).roundToInt()
            // An icon gets its own picture, because its view may be reused or removed during the drag.
            val picture = when (item) {
                is AppItem -> iconView(item)
                is ShortcutItem -> shortcutView(item)
                is WidgetItem -> source!!
            }
            if (picture !== source) {
                page.measureItem(picture, width, height)
                picture.layout(0, 0, width, height)
            }
            shadow = SnapshotView(activity, picture)
            layer.addView(shadow, FrameLayout.LayoutParams(width, height))
            if (source != null) {
                val position = source.windowPosition()
                grabX = startX - position[0]
                grabY = startY - position[1]
            } else {
                grabX = width / 2f
                grabY = height / 2f
            }
            source?.visibility = View.INVISIBLE
            shadow.alpha = 0.85f
            position(startX, startY)
        }

        private fun position(x: Float, y: Float) {
            val origin = layer.windowPosition()
            shadow.translationX = x - grabX - origin[0]
            shadow.translationY = y - grabY - origin[1]
        }

        /** The pages can be rebuilt during a drag, for example when an app was updated. */
        fun hideSource() {
            if (fromPage != null && fromPage < workspace.pageCount) {
                workspace.page(fromPage).childFor(item)?.visibility = View.INVISIBLE
            }
        }

        fun moveTo(x: Float, y: Float) {
            if (drag !== this) return
            position(x, y)
            if (!moved) {
                val slop = ViewConfiguration.get(activity).scaledTouchSlop
                if (hypot(x - startX, y - startY) <= slop) return
                moved = true
                menu?.dismiss()
            }
            removeZone.visibility = View.VISIBLE
            overRemove = y < removeZone.windowPosition()[1] + removeZone.height && removeZone.height > 0
            removeZone.isSelected = overRemove
            followEdge(x)
            aim(x, y)
        }

        private fun followEdge(x: Float) {
            val left = layer.windowPosition()[0]
            val now = when {
                overRemove -> 0
                x < left + EDGE_DP * density -> -1
                x > left + layer.width - EDGE_DP * density -> 1
                else -> 0
            }
            if (now == edge) return
            edge = now
            layer.removeCallbacks(turnPage)
            if (edge != 0) layer.postDelayed(turnPage, EDGE_DELAY_MS)
        }

        private fun aim(x: Float, y: Float) {
            val page = workspace.current()
            val wanted = if (overRemove) null else {
                val origin = workspace.windowPosition()
                item.moved(
                    ((x - grabX - origin[0]) / page.cellWidth).roundToInt().coerceIn(0, config.columns - item.w),
                    ((y - grabY - origin[1]) / page.cellHeight).roundToInt().coerceIn(0, config.rows - item.h),
                )
            }
            if (wanted == target) return
            target = wanted?.takeIf { config.place(othersOn(workspace.currentPage), it) != null }
            page.showTarget(target)
        }

        /** What stays on the page while this item is in the air. */
        private fun othersOn(page: Int) =
            config.pages[page].items.let { if (page == fromPage) it - item else it }

        fun finish(commit: Boolean) {
            if (drag !== this) return
            drag = null
            layer.removeCallbacks(turnPage)
            layer.removeView(shadow)
            removeZone.visibility = View.INVISIBLE
            source?.visibility = View.VISIBLE
            for (i in 0 until workspace.pageCount) {
                workspace.page(i).showTarget(null)
                workspace.page(i).childFor(item)?.takeIf { i == fromPage }?.visibility = View.VISIBLE
            }
            if (!commit) return
            val place = target
            when {
                !moved -> if (item is WidgetItem) startResize(item)
                overRemove -> if (fromPage != null) {
                    update { it.withPage(fromPage, it.pages[fromPage].items - item) }
                    if (item is WidgetItem) widgets.deleteUnused()
                    if (item is ShortcutItem) keepUsedShortcuts()
                }
                place != null -> drop(place)
                fromPage == null -> activity.toast(R.string.no_room)
            }
        }

        private fun drop(place: HomeItem) {
            val page = workspace.currentPage
            update { config ->
                val lifted = if (fromPage == null) config
                else config.withPage(fromPage, config.pages[fromPage].items - item)
                lifted.place(lifted.pages[page].items, place)?.let { lifted.withPage(page, it) } ?: config
            }
        }
    }

    // Resizing

    /** Shows handles around a widget on the current page. */
    fun startResize(widget: WidgetItem) {
        val index = workspace.currentPage
        var item = widget
        val page = workspace.page(index)
        fun bounds() = page.boundsOf(item).apply {
            val origin = workspace.windowPosition()
            offset(origin[0].toFloat(), origin[1].toFloat())
        }
        resizeFrame.show(bounds()) { edges ->
            // The edges the user dragged to, snapped to cells.
            val origin = workspace.windowPosition()
            val left = ((edges.left - origin[0]) / page.cellWidth).roundToInt().coerceIn(0, config.columns - 1)
            val top = ((edges.top - origin[1]) / page.cellHeight).roundToInt().coerceIn(0, config.rows - 1)
            val right = ((edges.right - origin[0]) / page.cellWidth).roundToInt().coerceIn(left + 1, config.columns)
            val bottom = ((edges.bottom - origin[1]) / page.cellHeight).roundToInt().coerceIn(top + 1, config.rows)
            val resized = item.moved(left, top, right - left, bottom - top) as WidgetItem
            val others = config.pages[index].items - item
            if (resized != item && others.none(resized::overlaps)) {
                update { it.withPage(index, others + resized) }
                item = resized
            }
            bounds()
        }
    }

    // Pages

    fun addPage(atStart: Boolean) {
        val current = workspace.currentPage
        val home = config.home
        updateAll {
            it.withPages(store.screen) { pages -> if (atStart) listOf(Page()) + pages else pages + Page() }
                .copy(home = if (atStart) home + 1 else home)
        }
        // Keep showing the same page as before.
        if (atStart && current != Workspace.NOTIFICATIONS) showPage(current + 1, animate = false)
    }

    fun reorderPages(order: List<Int>) {
        val current = workspace.currentPage
        val home = order.indexOf(config.home)
        updateAll { it.withPages(store.screen) { pages -> order.map(pages::get) }.copy(home = home) }
        if (current != Workspace.NOTIFICATIONS) showPage(order.indexOf(current), animate = false)
    }

    fun removePage(index: Int, onRemoved: () -> Unit) {
        if (config.pages.size < 2) return
        fun remove() {
            val current = workspace.currentPage
            val home = config.home
            updateAll {
                it.withPages(store.screen) { pages -> pages.filterIndexed { i, _ -> i != index } }
                    .copy(home = when {
                        index < home -> home - 1
                        index == home -> home.coerceAtMost(config.pages.size - 2)
                        else -> home
                    })
            }
            widgets.deleteUnused()
            keepUsedShortcuts()
            if (index < current) showPage(current - 1, animate = false)
            onRemoved()
        }
        val layouts = store.layouts()
        if (config.pages[index].items.isEmpty() && layouts.isPageEmpty(index)) return remove()
        val elsewhere = layouts.without(store.screen)
        AlertDialog.Builder(activity)
            .setMessage(if (elsewhere.isPageEmpty(index)) R.string.remove_page_question else R.string.remove_page_everywhere_question)
            .setPositiveButton(R.string.remove) { _, _ -> remove() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        const val EDGE_DP = 28
        const val EDGE_DELAY_MS = 500L
        const val EDGE_REPEAT_MS = 900L
    }
}

fun View.windowPosition() = IntArray(2).also(::getLocationInWindow)

fun Activity.toast(text: Int) =
    Toast.makeText(this, text, Toast.LENGTH_LONG).show()
