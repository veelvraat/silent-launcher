package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.Collator
import java.util.concurrent.Executors

/** Lists all widgets, personal and work, grouped by app. Returns the chosen one. */
class WidgetPickerActivity : Activity() {
    private class Entry(val info: AppWidgetProviderInfo, val label: String, val app: String, val profile: String)

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val adapter = Adapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_widgets)
        findViewById<View>(R.id.root).padForSystemBars()
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        loader.execute {
            val loaded = load()
            main.post {
                adapter.entries = loaded
                adapter.notifyDataSetChanged()
                findViewById<View>(R.id.empty).visibility = if (loaded.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onDestroy() {
        loader.shutdownNow()
        super.onDestroy()
    }

    private fun load(): List<Entry> {
        val repository = AppRepository(this)
        val manager = AppWidgetManager.getInstance(this)
        val collator = Collator.getInstance()
        return repository.profiles.flatMap { user ->
            val profile = repository.profileOf(user)
            // Pages can always be seen.
            if (profile == PRIVATE) return@flatMap emptyList()
            manager.getInstalledProvidersForProfile(user).map { info ->
                Entry(info, info.loadLabel(packageManager), appName(info.provider.packageName), profile)
            }
        }.sortedWith { a, b ->
            collator.compare(a.app, b.app).takeIf { it != 0 } ?: collator.compare(a.label, b.label)
        }
    }

    private fun appName(packageName: String) = try {
        packageManager.getApplicationInfo(packageName, 0).loadLabel(packageManager).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    private fun preview(info: AppWidgetProviderInfo): Drawable? {
        val density = resources.displayMetrics.densityDpi
        return info.loadPreviewImage(this, density) ?: info.loadIcon(this, density)
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var entries: List<Entry> = emptyList()

        override fun getItemCount() = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(layoutInflater.inflate(R.layout.item_widget, parent, false)) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val entry = entries[position]
            val view = holder.itemView
            view.findViewById<TextView>(R.id.label).text = entry.label
            view.findViewById<TextView>(R.id.app).text =
                if (entry.profile == WORK) "${entry.app} · ${getString(R.string.tab_work)}" else entry.app
            view.setOnClickListener {
                setResult(
                    RESULT_OK,
                    Intent().putExtra(EXTRA_COMPONENT, entry.info.provider.flattenToShortString())
                        .putExtra(EXTRA_PROFILE, entry.profile)
                )
                finish()
            }
            // Previews can be large, so only the visible ones are loaded.
            val image = view.findViewById<ImageView>(R.id.preview)
            image.setImageDrawable(null)
            image.tag = entry
            if (loader.isShutdown) return
            loader.execute {
                val drawable = preview(entry.info)
                main.post { if (image.tag === entry) image.setImageDrawable(drawable) }
            }
        }
    }

    companion object {
        const val EXTRA_COMPONENT = "component"
        const val EXTRA_PROFILE = "profile"
    }
}
