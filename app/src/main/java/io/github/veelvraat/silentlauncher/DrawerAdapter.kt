package io.github.veelvraat.silentlauncher

import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** What the row above the apps shows. Pausing is about the profile of the shown tab. */
class DrawerTabs(
    val shown: String = PERSONAL,
    val hasWork: Boolean = false,
    val hasPrivate: Boolean = false,
    val canPause: Boolean = false,
    val isPaused: Boolean = false,
)

/** One scrolling grid: recent apps, the tabs row, then all apps. */
class DrawerAdapter(
    private val columns: Int,
    private val onLaunch: (AppEntry) -> Unit,
    private val onLongPress: (View, AppEntry) -> Unit,
    private val onTab: (String) -> Unit,
    private val onPause: (tab: String, paused: Boolean) -> Unit,
    private val onAddPrivateApps: () -> Unit,
    private val onPrivateSettings: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    /** null is the tabs row. */
    private var rows: List<AppEntry?> = emptyList()
    private var tabs = DrawerTabs()
    var iconPx = 0

    val spans = object : GridLayoutManager.SpanSizeLookup() {
        override fun getSpanSize(position: Int) = if (rows[position] == null) columns else 1
    }

    fun showAll(recent: List<AppEntry>, apps: List<AppEntry>, tabs: DrawerTabs) {
        rows = recent + null + apps
        this.tabs = tabs
        notifyDataSetChanged()
    }

    fun showResults(apps: List<AppEntry>) {
        rows = apps
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] == null) R.layout.item_tabs else R.layout.item_app

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        Holder(LayoutInflater.from(parent.context).inflate(viewType, parent, false))

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val view = holder.itemView
        val app = rows[position]
        if (app == null) {
            bindTabs(view)
            return
        }
        view.findViewById<ImageView>(R.id.icon).apply {
            setImageDrawable(app.icon)
            if (iconPx > 0) layoutParams = layoutParams.apply { width = iconPx; height = iconPx }
        }
        view.findViewById<TextView>(R.id.label).text = app.label
        view.alpha = if (app.isPaused) PAUSED_ALPHA else 1f
        view.contentDescription = app.description(view.context).joinToString()
        view.setOnClickListener { onLaunch(app) }
        view.setOnLongClickListener { onLongPress(view, app); true }
    }

    private fun bindTabs(row: View) {
        fun bind(id: Int, tab: String, isThere: Boolean) = row.findViewById<View>(id).run {
            visibility = if (isThere) View.VISIBLE else View.GONE
            isSelected = tab == tabs.shown
            setOnClickListener { onTab(tab) }
        }
        bind(R.id.tab_personal, PERSONAL, true)
        bind(R.id.tab_work, WORK, tabs.hasWork)
        bind(R.id.tab_private, PRIVATE, tabs.hasPrivate)
        val isPrivate = tabs.shown == PRIVATE
        row.findViewById<TextView>(R.id.pause).apply {
            visibility = if (tabs.canPause) View.VISIBLE else View.GONE
            setText(
                if (isPrivate) if (tabs.isPaused) R.string.private_unlock else R.string.private_lock
                else if (tabs.isPaused) R.string.work_resume else R.string.work_pause
            )
            setOnClickListener { onPause(tabs.shown, !tabs.isPaused) }
        }
        row.findViewById<View>(R.id.private_actions).visibility = if (isPrivate && !tabs.isPaused) View.VISIBLE else View.GONE
        row.findViewById<View>(R.id.private_add).setOnClickListener { onAddPrivateApps() }
        row.findViewById<View>(R.id.private_settings).run {
            // Android 15 has no way to open them from here.
            visibility = if (Build.VERSION.SDK_INT >= 36) View.VISIBLE else View.GONE
            setOnClickListener { onPrivateSettings() }
        }
    }
}

/** Icons that are there but do not open as usual. */
const val PAUSED_ALPHA = 0.5f
