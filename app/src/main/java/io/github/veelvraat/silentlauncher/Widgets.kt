package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import kotlin.math.ceil

/** Connects widgets to the system: pick, ask for permission, configure, then place. */
class Widgets(private val activity: Activity, private val home: HomeScreen) {
    /** The widget being added. With a position, it replaces the unconnected widget there. */
    private data class Pending(val id: Int, val provider: AppId, val page: Int, val x: Int, val y: Int)

    private val manager = AppWidgetManager.getInstance(activity)
    private val host = AppWidgetHost(activity.applicationContext, HOST_ID)
    private val repository = AppRepository(activity)
    private val views = mutableMapOf<Int, AppWidgetHostView>()
    private var pending: Pending? = null

    fun startListening() = host.startListening()
    fun stopListening() = host.stopListening()

    fun saveState(state: Bundle) {
        val p = pending ?: return
        state.putStringArray("widget", arrayOf(p.provider.component, p.provider.profile))
        state.putIntArray("widgetPlace", intArrayOf(p.id, p.page, p.x, p.y))
    }

    fun restoreState(state: Bundle) {
        val (component, profile) = state.getStringArray("widget") ?: return
        val (id, page, x, y) = state.getIntArray("widgetPlace") ?: return
        pending = Pending(id, AppId(component, profile), page, x, y)
    }

    /** The live view, or null when the widget is not connected on this device. */
    fun viewFor(item: WidgetItem): AppWidgetHostView? {
        val info = manager.getAppWidgetInfo(item.widgetId)
        if (item.widgetId == 0 || info == null) return null
        // After restoring a backup, an id may belong to another widget.
        if (info.provider != ComponentName.unflattenFromString(item.provider.component)) return null
        val view = views.getOrPut(item.widgetId) { host.createView(activity.applicationContext, item.widgetId, info) }
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    fun forgetViewsExcept(config: LauncherConfig) = views.keys.retainAll(config.widgets.map { it.widgetId }.toSet())

    fun delete(id: Int) {
        if (id != 0) host.deleteAppWidgetId(id)
        views.remove(id)
    }

    /** Frees ids that nothing uses, such as after an import or an interrupted "add widget". */
    fun deleteUnused(config: LauncherConfig) {
        val used = config.widgets.map { it.widgetId } + listOfNotNull(pending?.id)
        host.appWidgetIds.filter { it !in used }.forEach(::delete)
    }

    fun pick() = activity.startActivityForResult(Intent(activity, WidgetPickerActivity::class.java), REQUEST_PICK)

    fun reconnect(page: Int, item: WidgetItem) = add(item.provider, page, item.x, item.y)

    private fun add(provider: AppId, page: Int, x: Int = -1, y: Int = -1) {
        val component = ComponentName.unflattenFromString(provider.component)
        val user = repository.userFor(provider.profile)
        if (component == null || user == null) return activity.toast(R.string.widget_unavailable)
        cancel()
        val id = host.allocateAppWidgetId()
        pending = Pending(id, provider, page, x, y)
        if (manager.bindAppWidgetIdIfAllowed(id, user, component, null)) return configure()
        val request = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, component)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, user)
        try {
            activity.startActivityForResult(request, REQUEST_BIND)
        } catch (_: ActivityNotFoundException) {
            fail()
        }
    }

    private fun configure() {
        val id = pending?.id ?: return
        val info = manager.getAppWidgetInfo(id) ?: return fail()
        if (!needsConfiguration(info)) return place()
        try {
            host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQUEST_CONFIGURE, allowActivityStart())
        } catch (_: ActivityNotFoundException) {
            fail()
        } catch (_: SecurityException) {
            fail()
        }
    }

    private fun needsConfiguration(info: AppWidgetProviderInfo): Boolean {
        if (info.configure == null) return false
        if (Build.VERSION.SDK_INT < 28) return true
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or
            AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        return info.widgetFeatures and optional != optional
    }

    /** Android 14+ wants the launcher to state that the widget's settings may open on top of it. */
    @Suppress("DEPRECATION")
    private fun allowActivityStart(): Bundle? {
        if (Build.VERSION.SDK_INT < 34) return null
        return ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            .toBundle()
    }

    /** Returns true when the result was for a widget. */
    fun onActivityResult(request: Int, result: Int, data: Intent?): Boolean {
        val ok = result == Activity.RESULT_OK
        when (request) {
            REQUEST_PICK -> {
                val component = data?.getStringExtra(WidgetPickerActivity.EXTRA_COMPONENT)
                val profile = data?.getStringExtra(WidgetPickerActivity.EXTRA_PROFILE)
                if (ok && component != null && profile != null) {
                    add(AppId(component, profile), home.workspace.currentPage)
                }
            }
            REQUEST_BIND -> if (ok) configure() else cancel()
            REQUEST_CONFIGURE -> if (ok) place() else cancel()
            else -> return false
        }
        return true
    }

    private fun fail() {
        cancel()
        activity.toast(R.string.widget_unavailable)
    }

    private fun cancel() {
        pending?.let { delete(it.id) }
        pending = null
    }

    private fun place() {
        val p = pending ?: return
        val info = manager.getAppWidgetInfo(p.id) ?: return fail()
        pending = null
        if (p.x >= 0) {
            home.update { config ->
                config.copy(pages = config.pages.mapIndexed { i, page ->
                    if (i != p.page) page else Page(page.items.map {
                        if (it is WidgetItem && it.provider == p.provider && it.x == p.x && it.y == p.y)
                            it.copy(widgetId = p.id) else it
                    })
                })
            }
            deleteUnused(home.config)
            return
        }
        val (w, h) = sizeInCells(info)
        val item = WidgetItem(p.provider, p.id, 0, 0, w, h)
        val (config, page) = home.config.add(p.page.coerceIn(home.config.pages.indices), item)
        home.update { config }
        home.showPage(page)
        // The handles need the page to be laid out first.
        home.workspace.post {
            home.config.widgets.firstOrNull { it.widgetId == p.id }?.let(home::startResize)
        }
    }

    private fun sizeInCells(info: AppWidgetProviderInfo): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0 && info.targetCellHeight > 0) {
            return info.targetCellWidth to info.targetCellHeight
        }
        val page = home.workspace.current()
        fun cells(size: Int, cell: Float) = if (cell > 0) ceil(size / cell).toInt().coerceAtLeast(1) else 1
        return cells(info.minWidth, page.cellWidth) to cells(info.minHeight, page.cellHeight)
    }

    private companion object {
        const val HOST_ID = 1
        const val REQUEST_PICK = 10
        const val REQUEST_BIND = 11
        const val REQUEST_CONFIGURE = 12
    }
}
