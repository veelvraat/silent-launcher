package io.github.veelvraat.silentlauncher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** An app or widget provider. The profile is a name, not a device-specific number, so it survives export. */
data class AppId(val component: String, val profile: String) {
    val packageId get() = PackageId(component.substringBefore('/'), profile)
}

/** A whole app, for which the system knows notifications and package changes. */
data class PackageId(val name: String, val profile: String)

/** Where the notifications of an app go. Apps without a rule are in between. The label names apps that are not installed. */
data class NotificationRule(val app: PackageId, val label: String, val important: Boolean)

/** Something that takes up cells on a home screen page. */
sealed interface HomeItem {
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
    override val w get() = 1
    override val h get() = 1
    override fun moved(x: Int, y: Int, w: Int, h: Int) = copy(x = x, y = y)
}

/** widgetId 0 means that the widget is not connected on this device yet. */
data class WidgetItem(
    val provider: AppId, val widgetId: Int,
    override val x: Int, override val y: Int, override val w: Int, override val h: Int,
) : HomeItem {
    override fun moved(x: Int, y: Int, w: Int, h: Int) = copy(x = x, y = y, w = w, h = h)
}

data class Page(val items: List<HomeItem> = emptyList())

data class LauncherConfig(
    val columns: Int = 4,
    val rows: Int = 6,
    val showLabels: Boolean = true,
    val iconSize: Int = 48,
    val pages: List<Page> = listOf(Page()),
    /** Pages cannot be edited, only used. */
    val locked: Boolean = false,
    val notificationRules: List<NotificationRule> = emptyList(),
) {
    val widgets get() = pages.flatMap { it.items }.filterIsInstance<WidgetItem>()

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
        return if (result == this) this else result
    }

    /** Keeps widgets working when an import holds ones that are already connected on this device. */
    fun reusingWidgets(current: LauncherConfig): LauncherConfig {
        val available = current.widgets.filter { it.widgetId != 0 }.toMutableList()
        return copy(pages = pages.map { page ->
            Page(page.items.map { item ->
                if (item !is WidgetItem) return@map item
                val match = available.firstOrNull { it.provider == item.provider }
                available.remove(match)
                item.copy(widgetId = match?.widgetId ?: 0)
            })
        })
    }

    /** Widget ids mean nothing on another device, so an export leaves them out. */
    fun toJson(withWidgetIds: Boolean): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put(
            "settings", JSONObject().put("columns", columns).put("rows", rows)
                .put("showLabels", showLabels).put("iconSize", iconSize).put("locked", locked)
        )
        .put("pages", JSONArray(pages.map { page ->
            JSONObject().put("items", JSONArray(page.items.map { item ->
                val json = JSONObject()
                when (item) {
                    is AppItem -> json.put("type", "app").put("component", item.app.component)
                        .put("profile", item.app.profile).put("label", item.label)
                    is WidgetItem -> json.put("type", "widget").put("component", item.provider.component)
                        .put("profile", item.provider.profile).put("w", item.w).put("h", item.h)
                        .apply { if (withWidgetIds) put("widgetId", item.widgetId) }
                }
                json.put("x", item.x).put("y", item.y)
            }))
        }))
        .put("notificationRules", JSONArray(notificationRules.map {
            JSONObject().put("package", it.app.name).put("profile", it.app.profile)
                .put("label", it.label).put("important", it.important)
        }))
        .toString(2)

    companion object {
        private const val FORMAT = "silent-launcher"
        private const val VERSION = 1
        val COLUMNS = 3..8
        val ROWS = 4..10
        val ICON_SIZES = 32..72

        /** Reads a stored or imported file; call [normalized] before showing it. Throws [JSONException] if it is not ours. */
        fun fromJson(text: String): LauncherConfig {
            val json = JSONObject(text)
            if (json.optString("format") != FORMAT) throw JSONException("Not a Silent Launcher file")
            if (json.getInt("version") > VERSION) throw JSONException("Made by a newer version")
            val defaults = LauncherConfig()
            val settings = json.optJSONObject("settings") ?: JSONObject()
            return LauncherConfig(
                columns = settings.optInt("columns", defaults.columns).coerceIn(COLUMNS),
                rows = settings.optInt("rows", defaults.rows).coerceIn(ROWS),
                showLabels = settings.optBoolean("showLabels", defaults.showLabels),
                iconSize = settings.optInt("iconSize", defaults.iconSize).coerceIn(ICON_SIZES),
                locked = settings.optBoolean("locked", defaults.locked),
                pages = json.getJSONArray("pages").objects().map { page ->
                    Page(page.getJSONArray("items").objects().mapNotNull(::itemFromJson))
                },
                notificationRules = json.optJSONArray("notificationRules")?.objects().orEmpty().map {
                    val app = PackageId(it.getString("package"), it.optString("profile", PERSONAL))
                    NotificationRule(app, it.optString("label", app.name), it.getBoolean("important"))
                }.distinctBy { it.app },
            )
        }

        private fun itemFromJson(json: JSONObject): HomeItem? {
            val app = AppId(json.getString("component"), json.optString("profile", PERSONAL))
            val x = json.optInt("x").coerceIn(0, COLUMNS.last)
            val y = json.optInt("y").coerceIn(0, ROWS.last)
            return when (json.getString("type")) {
                "app" -> AppItem(app, json.optString("label"), x, y)
                "widget" -> WidgetItem(
                    app, json.optInt("widgetId"), x, y,
                    json.optInt("w", 1).coerceIn(1, COLUMNS.last), json.optInt("h", 1).coerceIn(1, ROWS.last),
                )
                else -> null
            }
        }

        private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    }
}

const val PERSONAL = "personal"
const val WORK = "work"
