package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Overview of all pages: add with the + tiles, reorder by dragging, remove, and open settings, wallpapers or widgets.
 * When the layout is locked, it only shows the pages and opens settings and wallpapers.
 */
class PageEditor(private val activity: Activity, private val home: HomeScreen) {
    private val root: View = activity.findViewById(R.id.editor)
    private val list: RecyclerView = activity.findViewById(R.id.pages)
    private val adapter = Adapter()

    /** Page numbers in the order shown now. Differs from the saved order only during a drag. */
    private var order = mutableListOf<Int>()

    private val locked get() = home.config.locked
    /** List position of the first page, after the + tile. */
    private val firstPage get() = if (locked) 0 else 1

    val isOpen get() = root.visibility == View.VISIBLE

    init {
        list.layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)
        list.adapter = adapter
        ItemTouchHelper(DragPages()).attachToRecyclerView(list)
        activity.findViewById<View>(R.id.add_widget).setOnClickListener { home.widgets.pick() }
        activity.findViewById<View>(R.id.open_settings).setOnClickListener {
            activity.startActivity(Intent(activity, SettingsActivity::class.java))
        }
        activity.findViewById<View>(R.id.change_wallpaper).setOnClickListener {
            // Always a choice, because the phone's own wallpapers and the photo apps are all useful here.
            val title = activity.getString(R.string.wallpaper)
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), title))
        }
        root.setOnClickListener { close() }
    }

    fun open() {
        refresh()
        activity.findViewById<View>(R.id.add_widget).visibility = if (locked) View.GONE else View.VISIBLE
        // Not GONE: the pages must keep their size to be drawn as previews.
        home.workspace.visibility = View.INVISIBLE
        home.welcome.isCovered = true
        root.visibility = View.VISIBLE
        scrollTo(home.workspace.currentPage)
    }

    fun close() {
        if (!isOpen) return
        root.visibility = View.INVISIBLE
        home.workspace.visibility = View.VISIBLE
        home.welcome.isCovered = false
    }

    private fun refresh() {
        order = home.config.pages.indices.toMutableList()
        adapter.notifyDataSetChanged()
    }

    private fun scrollTo(page: Int) {
        val offset = (home.workspace.width * (1 - PAGE_SCALE) / 2).toInt()
        (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(page + firstPage, offset)
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        /** Nothing before the first opening, when the pages have no size yet. */
        override fun getItemCount() = if (order.isEmpty()) 0 else order.size + 2 * firstPage
        override fun getItemViewType(position: Int) =
            if (position - firstPage in order.indices) R.layout.item_page else R.layout.item_add_page

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
            return object : RecyclerView.ViewHolder(view) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val view = holder.itemView
            view.layoutParams.height = (home.workspace.height * PAGE_SCALE).toInt()
            if (holder.itemViewType == R.layout.item_add_page) {
                val atStart = position == 0
                view.contentDescription =
                    activity.getString(if (atStart) R.string.add_page_start else R.string.add_page_end)
                view.setOnClickListener {
                    home.addPage(atStart)
                    refresh()
                    scrollTo(if (atStart) 0 else order.size - 1)
                }
                return
            }
            view.layoutParams.width = (home.workspace.width * PAGE_SCALE).toInt()
            val index = position - firstPage
            val page = order[index]
            view.isSelected = page == home.workspace.currentPage
            view.contentDescription = activity.getString(R.string.page_position, index + 1, order.size)
            view.findViewById<FrameLayout>(R.id.preview).apply {
                removeAllViews()
                addView(SnapshotView(activity, home.workspace.page(page)))
            }
            view.setOnClickListener {
                home.showPage(page, animate = false)
                close()
            }
            view.findViewById<View>(R.id.remove_page).apply {
                visibility = if (order.size > 1 && !locked) View.VISIBLE else View.GONE
                setOnClickListener { home.removePage(page, ::refresh) }
            }
        }
    }

    private inner class DragPages : ItemTouchHelper.Callback() {
        override fun getMovementFlags(list: RecyclerView, holder: RecyclerView.ViewHolder) =
            if (holder.itemViewType == R.layout.item_page && !locked)
                makeMovementFlags(ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0)
            else 0

        override fun canDropOver(list: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
            target.itemViewType == R.layout.item_page

        override fun onMove(list: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val from = holder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from < 1 || to < 1) return false
            order.add(to - 1, order.removeAt(from - 1))
            adapter.notifyItemMoved(from, to)
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(list: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(list, holder)
            val wanted = order.toList()
            if (wanted == wanted.sorted()) return
            home.reorderPages(wanted)
            // The list may still be laying out.
            list.post(::refresh)
        }
    }

    private companion object { const val PAGE_SCALE = 0.55f }
}
