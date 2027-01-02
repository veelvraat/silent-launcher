package io.github.veelvraat.silentlauncher

import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

/** An app or widget provider. The profile is a name, not a device-specific number, so it survives export. */
data class AppId(val component: String, val profile: String) {
    val packageId get() = PackageId(component.substringBefore('/'), profile)
}

/** A whole app, for which the system knows notifications and package changes. */
data class PackageId(val name: String, val profile: String)

/** Where the notifications of an app go. Apps without a rule are in between. The label names apps that are not installed. */
data class NotificationRule(val app: PackageId, val label: String, val important: Boolean)

/** A shortcut that an app put on the home screen. The app chose the id. */
data class ShortcutId(val app: PackageId, val id: String)

/** Something that takes up cells on a home screen page. */
sealed interface HomeItem {
    val packageId: PackageId
    val x: Int
    val y: Int
    val w: Int
    val h: Int

    fun moved(x: Int, y: Int, w: Int = this.w, h: Int = this.h): HomeItem
    fun covers(cx: Int, cy: Int) = cx in x until x + w && cy in y until y + h
    fun overlaps(o: HomeItem) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
}

/** The label is kept to name apps that are not installed, for example after an import. */
data class AppItem(val app: AppId, val label: String, override val x: Int = 0, override val y: Int = 0) : HomeItem {
    override val packageId get() = app.packageId
    override val w get() = 1
    override val h get() = 1
    override fun moved(x: Int, y: Int, w: Int, h: Int) = copy(x = x, y = y)
}

/** A single thing in an app, such as a web page or a chat, which the app asked to add. */
data class ShortcutItem(
    val shortcut: ShortcutId, val label: String, override val x: Int = 0, override val y: Int = 0,
) : HomeItem {
    override val packageId get() = shortcut.app
    override val w get() = 1
    override val h get() = 1
    override fun moved(x: Int, y: Int, w: Int, h: Int) = copy(x = x, y = y)
}

/** Without a positive widgetId, the widget is not connected on this device yet. Copies on other screens have the same id. */
data class WidgetItem(
    val provider: AppId, val widgetId: Int,
    override val x: Int, override val y: Int, override val w: Int, override val h: Int,
) : HomeItem {
    override val packageId get() = provider.packageId
    override fun moved(x: Int, y: Int, w: Int, h: Int) = copy(x = x, y = y, w = w, h = h)
}

data class Page(val items: List<HomeItem> = emptyList())

/** What one screen shows. [Layouts] keeps one for each screen. */
data class LauncherConfig(
    val columns: Int = 4,
    val rows: Int = 6,
    val showLabels: Boolean = true,
    val iconSize: Int = 48,
    val pages: List<Page> = listOf(Page()),
    /** Pages cannot be edited, only used. */
    val locked: Boolean = false, // This and everything below is the same on all screens.
    /** Apps that the user installs get an icon on a page. */
    val newApps: Boolean = false,
    val notificationRules: List<NotificationRule> = emptyList(),
    val hideStatusBar: Boolean = false,
    /** The name of connected Bluetooth headphones, in the row shown instead of the status bar. */
    val bluetoothName: Boolean = false,
    /** Buttons for what is playing, in the same row. */
    val mediaControls: Boolean = false,
    /** Swiping down on the home screen opens the system notifications. */
    val swipeDown: Boolean = true,
    /** Notifications show their whole text and buttons without a tap. */
    val expandNotifications: Boolean = false,
    /** Times picked last for hiding a notification, the newest first. */
    val hideTimes: List<LocalTime> = emptyList(),
    val filters: List<NotificationFilter> = emptyList(),
    /** Icons in the colors of the wallpaper, for apps that have them. */
    val themedIcons: Boolean = false,
    /**
     * The page Home returns to. Pages before it sit to the left of the notifications page;
     * this page and the ones after it sit to the right.
     */
    val home: Int = 0,
) {
    val widgets get() = pages.flatMap { it.items }.filterIsInstance<WidgetItem>()
    val shortcuts get() = pages.flatMap { it.items }.filterIsInstance<ShortcutItem>().map { it.shortcut }

    fun ruleFor(app: PackageId) = notificationRules.firstOrNull { it.app == app }

    /** Null removes the rule: the app is neither important nor hidden. */
    fun withRule(app: PackageId, label: String, important: Boolean?) = copy(
        notificationRules = notificationRules.filter { it.app != app } +
            listOfNotNull(important?.let { NotificationRule(app, label, it) })
    )

    fun fits(i: HomeItem) = i.x >= 0 && i.y >= 0 && i.x + i.w <= columns && i.y + i.h <= rows

    fun withPage(index: Int, items: List<HomeItem>) =
        copy(pages = pages.mapIndexed { i, page -> if (i == index) Page(items) else page })

    /** The item at the free place closest to its position, or null when there is no room. */
    fun findRoom(items: List<HomeItem>, item: HomeItem): HomeItem? =
        (0..rows - item.h).flatMap { y -> (0..columns - item.w).map { x -> item.moved(x, y) } }
            .filter { place -> items.none(place::overlaps) }
            .minByOrNull { (it.x - item.x) * (it.x - item.x) + (it.y - item.y) * (it.y - item.y) }

    /** Puts the item exactly where it asks to be and moves what is in the way. Null when that is impossible. */
    fun place(items: List<HomeItem>, item: HomeItem): List<HomeItem>? {
        if (!fits(item)) return null
        val (inTheWay, others) = items.partition(item::overlaps)
        var result = others + item
        for (displaced in inTheWay.sortedByDescending { it.w * it.h }) {
            result = result + (findRoom(result, displaced) ?: return null)
        }
        return result
    }

    /** Adds the item near its position on the given page, else on a later page, else on a new one. */
    fun add(page: Int, item: HomeItem): Pair<LauncherConfig, Int> {
        val sized = item.moved(item.x, item.y, item.w.coerceIn(1, columns), item.h.coerceIn(1, rows))
        for (i in page until pages.size) {
            findRoom(pages[i].items, sized)?.let { return withPage(i, pages[i].items + it) to i }
        }
        return copy(pages = pages + Page(listOf(sized.moved(0, 0)))) to pages.size
    }

    /** Makes everything fit the grid: after the grid shrank, or after an import. */
    fun normalized(): LauncherConfig {
        val overflow = mutableListOf<Pair<Int, HomeItem>>()
        var result = copy(pages = pages.ifEmpty { listOf(Page()) }.mapIndexed { index, page ->
            val kept = mutableListOf<HomeItem>()
            val homeless = page.items.filter { item ->
                val ok = fits(item) && kept.none(item::overlaps)
                if (ok) kept += item
                !ok
            }
            for (item in homeless) {
                val sized = item.moved(item.x, item.y, item.w.coerceIn(1, columns), item.h.coerceIn(1, rows))
                val place = findRoom(kept, sized)
                if (place != null) kept += place else overflow += index to sized
            }
            Page(kept)
        })
        for ((page, item) in overflow) result = result.add(page, item).first
        val home = result.home.coerceIn(0, result.pages.lastIndex)
        return if (result == this && home == this.home) this else result.copy(home = home)
    }

    fun mapWidgets(change: (WidgetItem) -> WidgetItem) =
        copy(pages = pages.map { page -> Page(page.items.map { if (it is WidgetItem) change(it) else it }) })

    fun withoutPackage(app: PackageId) =
        copy(pages = pages.map { page -> Page(page.items.filterNot { it.packageId == app }) })

    /** Only what belongs to one screen; [Layouts] adds the rest. */
    fun toJson(): JSONObject = JSONObject()
        .put(
            "settings", JSONObject().put("columns", columns).put("rows", rows)
                .put("showLabels", showLabels).put("iconSize", iconSize)
        )
        .put("pages", JSONArray(pages.map { page ->
            JSONObject().put("items", JSONArray(page.items.map { item ->
                val json = JSONObject()
                when (item) {
                    is AppItem -> json.put("type", "app").put("component", item.app.component)
                        .put("profile", item.app.profile).put("label", item.label)
                    is ShortcutItem -> json.put("type", "shortcut").put("package", item.shortcut.app.name)
                        .put("profile", item.shortcut.app.profile).put("id", item.shortcut.id).put("label", item.label)
                    is WidgetItem -> json.put("type", "widget").put("component", item.provider.component)
                        .put("profile", item.provider.profile).put("w", item.w).put("h", item.h)
                        .put("widgetId", item.widgetId)
                }
                json.put("x", item.x).put("y", item.y)
            }))
        }))

    companion object {
        val COLUMNS = 3..12
        val ROWS = 2..10
        val ICON_SIZES = 32..72

        fun fromJson(json: JSONObject): LauncherConfig {
            val defaults = LauncherConfig()
            val settings = json.optJSONObject("settings") ?: JSONObject()
            return LauncherConfig(
                columns = settings.optInt("columns", defaults.columns).coerceIn(COLUMNS),
                rows = settings.optInt("rows", defaults.rows).coerceIn(ROWS),
                showLabels = settings.optBoolean("showLabels", defaults.showLabels),
                iconSize = settings.optInt("iconSize", defaults.iconSize).coerceIn(ICON_SIZES),
                pages = json.getJSONArray("pages").objects().map { page ->
                    Page(page.getJSONArray("items").objects().mapNotNull(::itemFromJson))
                },
            )
        }

        private fun itemFromJson(json: JSONObject): HomeItem? {
            val profile = json.optString("profile", PERSONAL)
            fun app() = AppId(json.getString("component"), profile)
            val x = json.optInt("x").coerceIn(0, COLUMNS.last)
            val y = json.optInt("y").coerceIn(0, ROWS.last)
            return when (json.getString("type")) {
                "app" -> AppItem(app(), json.optString("label"), x, y)
                "shortcut" -> ShortcutItem(
                    ShortcutId(PackageId(json.getString("package"), profile), json.getString("id")),
                    json.optString("label"), x, y,
                )
                "widget" -> WidgetItem(
                    app(), json.optInt("widgetId"), x, y,
                    json.optInt("w", 1).coerceIn(1, COLUMNS.last), json.optInt("h", 1).coerceIn(1, ROWS.last),
                )
                else -> null
            }
        }
    }
}

const val PERSONAL = "personal"
const val WORK = "work"

/** Android's private space, which stays out of sight while it is locked. */
const val PRIVATE = "private"

fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
