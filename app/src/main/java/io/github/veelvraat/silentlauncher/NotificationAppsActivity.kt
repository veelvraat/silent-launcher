package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

/** Filters, important and hidden apps, and all others, to change which notifications the launcher shows. */
class NotificationAppsActivity : Activity() {
    /** A header when there is no app and no filter. */
    private class Row(
        val label: String,
        val app: PackageId? = null,
        val icon: Drawable? = null,
        val filter: NotificationFilter? = null,
    )

    private val store by lazy { ConfigStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val adapter = Adapter()
    private var apps: AppList? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_apps)
        findViewById<ViewGroup>(R.id.root).padForSystemBars()
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        val themedIcons = store.load().themedIcons
        loader.execute {
            val loaded = AppRepository(this).load(themedIcons)
            main.post { if (!isDestroyed) { apps = loaded; render() } }
        }
    }

    override fun onStart() {
        super.onStart()
        render()
    }

    override fun onDestroy() {
        loader.shutdown()
        super.onDestroy()
    }

    private fun render() {
        val config = store.load()
        val rules = config.notificationRules
        fun filters(important: Boolean) =
            config.filters.filter { it.important == important }.map { Row(it.toString(), filter = it) }
        val installed = apps?.byPackage.orEmpty()
        fun ruled(important: Boolean) = rules.filter { it.important == important }.map {
            val app = installed[it.app]
            Row(app?.label ?: it.label, it.app, app?.icon)
        }.sortedBy { normalize(it.label) }
        val ruledApps = rules.map { it.app }.toSet()
        // The app list is already sorted.
        val others = apps?.apps.orEmpty().distinctBy { it.id.packageId }.filter { it.id.packageId !in ruledApps }
            .map { Row(it.label, it.id.packageId, it.icon) }
        adapter.rows = section(R.string.filters_important, filters(true)) +
            section(R.string.filters_hidden, filters(false)) +
            section(R.string.rule_important, ruled(true)) +
            section(R.string.rule_hidden, ruled(false)) +
            section(R.string.other_apps, others)
        adapter.notifyDataSetChanged()
    }

    private fun section(title: Int, rows: List<Row>) =
        if (rows.isEmpty()) rows else listOf(Row(getString(title))) + rows

    private fun confirmRemove(filter: NotificationFilter) {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_filter_question)
            .setMessage(filter.toString())
            .setPositiveButton(R.string.remove) { _, _ ->
                store.update { it.copy(filters = it.filters - filter) }
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun choose(app: PackageId, label: String) {
        val values = listOf(true, null, false)
        val names = listOf(R.string.rule_important, R.string.rule_normal, R.string.rule_hidden)
        AlertDialog.Builder(this)
            .setTitle(label)
            .setSingleChoiceItems(
                names.map(::getString).toTypedArray(), values.indexOf(store.load().ruleFor(app)?.important)
            ) { dialog, choice ->
                store.save(store.load().withRule(app, label, values[choice]))
                render()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var rows: List<Row> = emptyList()

        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = when {
            rows[position].filter != null -> R.layout.item_filter
            rows[position].app == null -> R.layout.item_header
            else -> R.layout.item_notification_app
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(layoutInflater.inflate(viewType, parent, false)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            val view = holder.itemView
            val work = if (row.app?.profile == WORK) " · ${getString(R.string.tab_work)}" else ""
            view.findViewById<TextView>(R.id.label).text = row.label + work
            row.filter?.let { filter -> view.setOnClickListener { confirmRemove(filter) } }
            val app = row.app ?: return
            view.findViewById<ImageView>(R.id.icon).setImageDrawable(row.icon ?: packageManager.defaultActivityIcon)
            view.setOnClickListener { choose(app, row.label) }
        }
    }
}
