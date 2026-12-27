package io.github.veelvraat.silentlauncher

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** One scrolling grid: recent apps, the tabs row, then all apps. */
class DrawerAdapter(
    private val columns: Int,
    private val onLaunch: (AppEntry) -> Unit,
    private val onLongPress: (View, AppEntry) -> Unit,
    private val onTab: (work: Boolean) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    /** null is the tabs row. */
    private var rows: List<AppEntry?> = emptyList()
    private var hasWork = false
    private var workTab = false

    val spans = object : GridLayoutManager.SpanSizeLookup() {
        override fun getSpanSize(position: Int) = if (rows[position] == null) columns else 1
    }

    fun showAll(recent: List<AppEntry>, apps: List<AppEntry>, hasWork: Boolean, workTab: Boolean) {
        rows = recent + null + apps
        this.hasWork = hasWork
        this.workTab = workTab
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
            bindTab(view.findViewById(R.id.tab_personal), work = false)
            bindTab(view.findViewById(R.id.tab_work), work = true)
            return
        }
        view.findViewById<ImageView>(R.id.icon).setImageDrawable(app.icon)
        view.findViewById<TextView>(R.id.label).text = app.label
        view.contentDescription =
            if (app.isWork) "${app.label}, ${view.context.getString(R.string.tab_work)}" else app.label
        view.setOnClickListener { onLaunch(app) }
        view.setOnLongClickListener { onLongPress(view, app); true }
    }

    private fun bindTab(tab: View, work: Boolean) {
        tab.visibility = if (hasWork || !work) View.VISIBLE else View.GONE
        tab.isSelected = work == workTab
        tab.setOnClickListener { onTab(work) }
    }
}
