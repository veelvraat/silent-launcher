package io.github.veelvraat.silentlauncher

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.TextView

/**
 * The apps that were in front, the newest first, in memory only. The launcher knows those that it opened;
 * the keyboard service also sees others, such as those opened from a link.
 */
object OpenApps {
    /** Loaded by the launcher, or by the keyboard service when it starts first. */
    var installed: AppList? = null
    private var keys: List<String> = emptyList()

    fun inFront(key: String) {
        keys = (listOf(key) + (keys - key)).take(LIMIT)
    }

    /** Android does not tell the profile, so of a personal and a work app it is the one opened last. */
    fun packageInFront(name: String, recent: RecentApps) {
        val all = installed?.apps?.filter { it.component.packageName == name && it.profile != PRIVATE }.orEmpty()
        val known = keys + recent.keys()
        val app = all.minByOrNull { app -> known.indexOf(app.key).let { if (it < 0) Int.MAX_VALUE else it } } ?: return
        inFront(app.key)
    }

    /** After these come the ones that were opened from the launcher earlier. */
    fun list(recent: RecentApps): List<AppEntry> {
        val byKey = installed?.apps.orEmpty().associateBy { it.key }
        return (keys + recent.keys()).distinct().mapNotNull(byKey::get).take(SHOWN)
    }

    fun forget() {
        keys = emptyList()
    }

    private const val LIMIT = 40
    private const val SHOWN = 8
}

/** The row of apps for Alt+Tab, in the launcher or above another app. */
class AppSwitcher(private val view: HorizontalScrollView, private val open: (AppEntry) -> Unit) {
    private val row: ViewGroup = view.findViewById(R.id.switcher_apps)
    private var apps: List<AppEntry> = emptyList()
    private var chosen = 0

    val isOpen get() = apps.isNotEmpty()

    /** The first step chooses the app before the one in front, or the newest one when the launcher is in front. */
    fun step(back: Boolean, fromApp: Boolean, list: () -> List<AppEntry>) {
        if (!isOpen) {
            apps = list()
            if (!isOpen) return
            show()
            choose(if (back) apps.lastIndex else if (fromApp && apps.size > 1) 1 else 0)
        } else {
            choose((chosen + (if (back) apps.size - 1 else 1)) % apps.size)
        }
    }

    fun commit() {
        val app = apps.getOrNull(chosen)
        close()
        app?.let(open)
    }

    fun close() {
        apps = emptyList()
        view.visibility = View.GONE
        row.removeAllViews()
    }

    private fun show() {
        val context: Context = view.context
        val width = (ITEM_DP * context.resources.displayMetrics.density).toInt()
        row.removeAllViews()
        apps.forEachIndexed { index, app ->
            val item = LayoutInflater.from(context).inflate(R.layout.item_app, row, false)
            item.findViewById<ImageView>(R.id.icon).setImageDrawable(app.icon)
            item.findViewById<TextView>(R.id.label).text = app.label
            item.setBackgroundResource(R.drawable.switcher_item)
            item.contentDescription = app.description(context).joinToString()
            item.setOnClickListener {
                chosen = index
                commit()
            }
            row.addView(item, ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        view.visibility = View.VISIBLE
    }

    private fun choose(index: Int) {
        chosen = index
        for (i in 0 until row.childCount) row.getChildAt(i).isSelected = i == index
        val item = row.getChildAt(index)
        view.post { view.smoothScrollTo(item.left - (view.width - item.width) / 2, 0) }
    }

    private companion object { const val ITEM_DP = 88 }
}
