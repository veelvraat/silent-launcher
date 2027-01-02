package io.github.veelvraat.silentlauncher

import android.content.Context
import android.graphics.Point
import android.os.Build
import android.view.WindowManager
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** A whole display in one orientation, in pixels. A foldable has up to four of these. */
data class Screen(val width: Int, val height: Int, val density: Float) {
    /** The density is left out, so that the display zoom in the system settings does not start a new layout. */
    fun matches(other: Screen) = width == other.width && height == other.height

    /** Small when both the size and the proportions are similar. */
    fun distanceTo(other: Screen) = abs(ln(widthRatio(other))) + abs(ln(heightRatio(other)))

    fun widthRatio(to: Screen) = (to.width / to.density) / (width / density)
    fun heightRatio(to: Screen) = (to.height / to.density) / (height / density)
}

/** The display, not the window, so that a split screen or the keyboard does not start a new layout. */
@Suppress("DEPRECATION")
fun Context.currentScreen(): Screen {
    val windows = getSystemService(WindowManager::class.java)
    val density = resources.displayMetrics.density
    if (Build.VERSION.SDK_INT >= 30) {
        val bounds = windows.maximumWindowMetrics.bounds
        return Screen(bounds.width(), bounds.height(), density)
    }
    val size = Point().also(windows.defaultDisplay::getRealSize)
    return Screen(size.x, size.y, density)
}

/** The screen is null for a layout from a version that had only one; see [Layouts.claimed]. */
data class ScreenLayout(val screen: Screen?, val config: LauncherConfig)

/**
 * The layouts of all screens the user has changed something on. Any other screen shows a copy of the most
 * similar one, made anew each time, so that a layout seen only once by accident never gets outdated.
 *
 * The number and order of pages are shared, and so is everything in [LauncherConfig] from the lock on.
 * The configs in [saved] hold only the pages of these; [forScreen] fills in the others.
 */
data class Layouts(
    val saved: List<ScreenLayout> = emptyList(),
    val locked: Boolean = false,
    val newApps: Boolean = false,
    val notificationRules: List<NotificationRule> = emptyList(),
    val hideStatusBar: Boolean = false,
    val bluetoothName: Boolean = false,
    val mediaControls: Boolean = false,
    val swipeDown: Boolean = true,
    val expandNotifications: Boolean = false,
    val filters: List<NotificationFilter> = emptyList(),
    val hideTimes: List<LocalTime> = emptyList(),
    val themedIcons: Boolean = false,
    val home: Int = 0,
) {
    val widgets get() = saved.flatMap { it.config.widgets }

    val shortcuts get() = saved.flatMap { it.config.shortcuts }

    fun isSaved(screen: Screen) = saved.any { it.screen?.matches(screen) == true }

    /** Gives a layout from an older version to the screen on which it is first used. */
    fun claimed(screen: Screen) =
        if (saved.none { it.screen == null }) this
        else copy(saved = saved.map { if (it.screen == null) it.copy(screen = screen) else it })

    fun forScreen(screen: Screen): LauncherConfig {
        val own = saved.firstOrNull { it.screen?.matches(screen) == true }?.config
        return (own ?: derived(screen))
            .copy(
                newApps = newApps,
                locked = locked, notificationRules = notificationRules, hideStatusBar = hideStatusBar,
                bluetoothName = bluetoothName, mediaControls = mediaControls,
                swipeDown = swipeDown, expandNotifications = expandNotifications, filters = filters, hideTimes = hideTimes,
                themedIcons = themedIcons, home = home,
            )
    }

    private fun derived(screen: Screen): LauncherConfig {
        val source = saved.filter { it.screen != null }.minByOrNull { it.screen!!.distanceTo(screen) }
        return when {
            source != null -> source.config.normalized().adapted(source.screen!!, screen)
            screen.width <= screen.height -> LauncherConfig()
            // The default grid is meant for a portrait screen.
            else -> LauncherConfig().adapted(Screen(screen.height, screen.width, screen.density), screen)
        }
    }

    /** Saves the layout of a screen, unless it is still the same as the copy it would show anyway. */
    fun with(screen: Screen, config: LauncherConfig): Layouts {
        val shared = copy(
            newApps = config.newApps,
            locked = config.locked, notificationRules = config.notificationRules, hideStatusBar = config.hideStatusBar,
            bluetoothName = config.bluetoothName, mediaControls = config.mediaControls,
            swipeDown = config.swipeDown, expandNotifications = config.expandNotifications, filters = config.filters, hideTimes = config.hideTimes,
            themedIcons = config.themedIcons, home = config.home,
        )
        return if (!isSaved(screen) && config == shared.forScreen(screen)) shared else shared.put(screen, config)
    }

    /** Changes the number or order of pages, on all screens. */
    fun withPages(screen: Screen, change: (List<Page>) -> List<Page>): Layouts {
        val all = normalized()
        return all.put(screen, all.forScreen(screen)).mapConfigs { it.copy(pages = change(it.pages)) }.normalized()
    }

    /** Adds an icon on all screens, except where the app already has one. */
    fun withNewApp(screen: Screen, item: AppItem): Layouts {
        val all = normalized()
        val used = if (all.saved.isEmpty()) all.put(screen, all.forScreen(screen)) else all
        return used.mapConfigs { config ->
            val isThere = config.pages.any { page -> page.items.any { it is AppItem && it.packageId == item.packageId } }
            if (isThere) config else config.add(home, item).first
        }.padded()
    }

    /** The screen goes back to a copy of the most similar one. */
    fun without(screen: Screen) = copy(saved = saved.filterNot { it.screen?.matches(screen) == true })

    fun withoutPackage(app: PackageId) = mapConfigs { it.withoutPackage(app) }
        .copy(notificationRules = notificationRules.filter { it.app != app })

    /** Copies of a widget on several screens share its id, so they are connected together. */
    fun withWidgetId(old: Int, new: Int) = mapConfigs { it.mapWidgets { w -> if (w.widgetId == old) w.copy(widgetId = new) else w } }

    fun isPageEmpty(index: Int) = saved.all { it.config.pages.getOrNull(index)?.items.isNullOrEmpty() }

    fun normalized(): Layouts {
        val all = mapConfigs(LauncherConfig::normalized).padded()
        val count = all.saved.maxOfOrNull { it.config.pages.size } ?: 1
        return all.copy(home = all.home.coerceIn(0, (count - 1).coerceAtLeast(0)))
    }

    private fun put(screen: Screen, config: LauncherConfig): Layouts {
        val own = config.copy(
            newApps = false,
            locked = false, notificationRules = emptyList(), hideStatusBar = false, swipeDown = true, filters = emptyList(),
            hideTimes = emptyList(), expandNotifications = false,
            themedIcons = false, bluetoothName = false, mediaControls = false,
            home = 0,
        )
        val layout = ScreenLayout(screen, own)
        val index = saved.indexOfFirst { it.screen?.matches(screen) == true }
        return copy(saved = if (index < 0) saved + layout else saved.toMutableList().also { it[index] = layout }).padded()
    }

    private fun padded(): Layouts {
        val count = saved.maxOfOrNull { it.config.pages.size } ?: return this
        return mapConfigs { it.copy(pages = it.pages + List(count - it.pages.size) { Page() }) }
    }

    private fun mapConfigs(change: (LauncherConfig) -> LauncherConfig) =
        copy(saved = saved.map { it.copy(config = change(it.config)) })

    /**
     * After Android has restored a backup, widgets have other ids: [ids] tells the new one for each old one. An old id
     * that is not there can now belong to another widget, for example for widgets of work apps, which are not restored.
     */
    fun withRestoredWidgets(ids: Map<Int, Int>): Layouts {
        val taken = widgets.map { it.widgetId }.distinct().filter { it !in ids && it in ids.values }
        val unused = minOf(0, widgets.minOfOrNull { it.widgetId } ?: 0) - 1
        val all = ids + taken.withIndex().associate { (i, id) -> id to unused - i }
        return mapConfigs { it.mapWidgets { w -> w.copy(widgetId = all[w.widgetId] ?: w.widgetId) } }
    }

    /** Keeps widgets working when an import holds ones that are already connected on this device. */
    fun reusingWidgets(current: Layouts): Layouts {
        val available = current.widgets.filter { it.widgetId > 0 }.distinctBy { it.widgetId }.toMutableList()
        val ids = mutableMapOf<Pair<Int, AppId>, Int>()
        return mapConfigs { config ->
            config.mapWidgets { widget ->
                widget.copy(widgetId = ids.getOrPut(widget.widgetId to widget.provider) {
                    val match = available.firstOrNull { it.provider == widget.provider }
                    available.remove(match)
                    match?.widgetId ?: -(ids.size + 1)
                })
            }
        }
    }

    /** Widget ids mean nothing on another device. An export only tells which widgets are copies of each other. */
    private fun withoutWidgetIds(): Layouts {
        val ids = widgets.map { it.widgetId }.distinct()
        return mapConfigs { it.mapWidgets { w -> w.copy(widgetId = -(ids.indexOf(w.widgetId) + 1)) } }
    }

    /** Older files have no numbers for unconnected widgets, but [withWidgetId] needs them to differ. */
    private fun withDistinctWidgets(): Layouts {
        var next = minOf(0, widgets.minOfOrNull { it.widgetId } ?: 0)
        return mapConfigs { it.mapWidgets { w -> if (w.widgetId == 0) w.copy(widgetId = --next) else w } }
    }

    fun toJson(withWidgetIds: Boolean): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put(
            "settings",
            JSONObject().put("locked", locked).put("newApps", newApps)
                .put("hideStatusBar", hideStatusBar).put("swipeDown", swipeDown).put("home", home)
                .put("expandNotifications", expandNotifications).put("bluetoothName", bluetoothName)
                .put("mediaControls", mediaControls),
        )
        .put("layouts", JSONArray((if (withWidgetIds) this else withoutWidgetIds()).saved.map { (screen, config) ->
            config.toJson().apply {
                if (screen != null) put("screen", JSONObject().put("width", screen.width).put("height", screen.height)
                    .put("density", screen.density.toDouble()))
            }
        }))
        .put("notificationRules", JSONArray(notificationRules.map {
            JSONObject().put("package", it.app.name).put("profile", it.app.profile)
                .put("label", it.label).put("important", it.important)
        }))
        .put("notificationFilters", JSONArray(filters.map {
            JSONObject().put("important", it.important).put("all", JSONArray(it.expressions.map(Expression::text)))
        }))
        .put("hideTimes", JSONArray(hideTimes.map { it.toString() }))
        .put("icons", JSONObject().put("themed", themedIcons))
        .toString(2)

    companion object {
        private const val FORMAT = "silent-launcher"
        /** Version 1 had a single layout, directly in the file. */
        private const val VERSION = 2

        /** Reads a stored or imported file; call [normalized] before showing it. Throws [JSONException] if it is not ours. */
        fun fromJson(text: String): Layouts {
            val json = JSONObject(text)
            if (json.optString("format") != FORMAT) throw JSONException("Not a Silent Launcher file")
            val version = json.getInt("version")
            if (version > VERSION) throw JSONException("Made by a newer version")
            val saved = if (version < 2) listOf(ScreenLayout(null, LauncherConfig.fromJson(json)))
            else json.getJSONArray("layouts").objects().map {
                ScreenLayout(screenFromJson(it.getJSONObject("screen")), LauncherConfig.fromJson(it))
            }.distinctBy { it.screen!!.width to it.screen.height }
            return Layouts(
                saved = saved,
                locked = json.optJSONObject("settings")?.optBoolean("locked") ?: false,
                newApps = json.optJSONObject("settings")?.optBoolean("newApps") ?: false,
                notificationRules = json.optJSONArray("notificationRules")?.objects().orEmpty().map {
                    val app = PackageId(it.getString("package"), it.optString("profile", PERSONAL))
                    NotificationRule(app, it.optString("label", app.name), it.getBoolean("important"))
                }.distinctBy { it.app },
                hideStatusBar = json.optJSONObject("settings")?.optBoolean("hideStatusBar") ?: false,
                mediaControls = json.optJSONObject("settings")?.optBoolean("mediaControls") ?: false,
                bluetoothName = json.optJSONObject("settings")?.optBoolean("bluetoothName") ?: false,
                swipeDown = json.optJSONObject("settings")?.optBoolean("swipeDown", true) ?: true,
                expandNotifications = json.optJSONObject("settings")?.optBoolean("expandNotifications") ?: false,
                filters = json.optJSONArray("notificationFilters")?.objects().orEmpty().map {
                    val all = it.getJSONArray("all")
                    NotificationFilter((0 until all.length()).map { i -> Expression(all.getString(i)) }, it.getBoolean("important"))
                }.distinct(),
                hideTimes = json.optJSONArray("hideTimes")?.let { times ->
                    recentTimes((0 until times.length()).mapNotNull { timeFromJson(times.optString(it)) })
                }.orEmpty(),
                themedIcons = json.optJSONObject("icons")?.optBoolean("themed") ?: false,
                home = json.optJSONObject("settings")?.optInt("home") ?: 0,
            ).withDistinctWidgets()
        }

        private fun screenFromJson(json: JSONObject): Screen {
            val density = json.optDouble("density", 1.0).toFloat()
            return Screen(
                json.getInt("width").coerceIn(1, 100_000), json.getInt("height").coerceIn(1, 100_000),
                if (density.isNaN()) 1f else density.coerceIn(.5f, 10f),
            )
        }
    }
}

/** A copy for another screen, with cells of about the same size and items in about the same places. */
fun LauncherConfig.adapted(from: Screen, to: Screen): LauncherConfig {
    val newColumns = (columns * from.widthRatio(to)).roundToInt().coerceIn(LauncherConfig.COLUMNS)
    val newRows = (rows * from.heightRatio(to)).roundToInt().coerceIn(LauncherConfig.ROWS)
    if (newColumns == columns && newRows == rows) return this
    /** Keeps the edges at the edges and the middle in the middle. */
    fun shift(at: Int, size: Int, old: Int, newSize: Int, new: Int) =
        if (old <= size) (new - newSize) / 2 else (at * (new - newSize) / (old - size).toFloat()).roundToInt()
    return copy(columns = newColumns, rows = newRows, pages = pages.map { page ->
        // Big items choose their place first, because there are fewer places for them.
        Page(page.items.sortedByDescending { it.w * it.h }.map {
            val w = it.w.coerceAtMost(newColumns)
            val h = it.h.coerceAtMost(newRows)
            it.moved(shift(it.x, it.w, columns, w, newColumns), shift(it.y, it.h, rows, h, newRows), w, h)
        })
    }).normalized()
}
