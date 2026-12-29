package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/** Asks before an app adds a shortcut or a widget to the home screen. Closing it in any other way than "Add" refuses. */
class PinActivity : Activity() {
    private lateinit var request: LauncherApps.PinItemRequest
    private lateinit var store: ConfigStore
    private lateinit var host: AppWidgetHost

    /** The widget that waits for the permission to be shown here. */
    private var widgetId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val asked = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        if (asked == null || !asked.isValid) return finish()
        request = asked
        store = ConfigStore(this)
        host = AppWidgetHost(applicationContext, Widgets.HOST_ID)
        widgetId = savedInstanceState?.getInt("widget") ?: 0

        val shortcut = request.shortcutInfo
        val widget = request.getAppWidgetProviderInfo(this)
        val user = shortcut?.userHandle ?: widget?.profile
        if (user != null && AppRepository(this).profileOf(user) == PRIVATE) {
            toast(R.string.private_only_in_list)
            return finish()
        }
        when {
            shortcut != null -> {
                val label = shortcut.shortLabel?.toString().orEmpty()
                show(label, Shortcuts(this).icon(shortcut, ICON_DP), ICON_DP) { addShortcut(shortcut, label) }
            }
            widget != null -> {
                val density = resources.displayMetrics.densityDpi
                val picture = widget.loadPreviewImage(this, density) ?: widget.loadIcon(this, density)
                show(widget.loadLabel(packageManager), picture, PREVIEW_DP) { addWidget(widget) }
            }
            else -> finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("widget", widgetId)
    }

    private fun show(label: String, picture: Drawable?, sizeDp: Int, onAdd: () -> Unit) {
        setContentView(R.layout.activity_pin)
        findViewById<TextView>(R.id.label).text = label
        findViewById<ImageView>(R.id.icon).apply {
            setImageDrawable(picture)
            val size = (sizeDp * resources.displayMetrics.density).toInt()
            layoutParams = layoutParams.apply { width = size; height = size }
        }
        findViewById<View>(R.id.cancel).setOnClickListener { finish() }
        val add = findViewById<View>(R.id.add)
        if (store.load().locked) {
            findViewById<View>(R.id.locked).visibility = View.VISIBLE
            add.visibility = View.GONE
        }
        add.setOnClickListener { onAdd() }
    }

    private fun addShortcut(info: ShortcutInfo, label: String) {
        if (accept(null)) place(ShortcutItem(Shortcuts(this).idOf(info), label)) else toast(R.string.shortcut_missing)
        finish()
    }

    private fun accept(options: Bundle?) = try {
        request.accept(options)
    } catch (_: RuntimeException) {
        false
    }

    private fun place(item: HomeItem) {
        val config = store.load().normalized()
        store.save(config.add(config.home, item).first)
        ConfigStore.onChangedElsewhere?.invoke()
    }

    private fun addWidget(info: AppWidgetProviderInfo) {
        if (widgetId != 0) return
        widgetId = host.allocateAppWidgetId()
        val manager = AppWidgetManager.getInstance(this)
        if (manager.bindAppWidgetIdIfAllowed(widgetId, info.profile, info.provider, null)) return placeWidget()
        try {
            startActivityForResult(Widgets.bindRequest(widgetId, info.provider, info.profile), REQUEST_BIND)
        } catch (_: ActivityNotFoundException) {
            fail()
        }
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_BIND || widgetId == 0) return
        if (resultCode == RESULT_OK) return placeWidget()
        host.deleteAppWidgetId(widgetId)
        widgetId = 0
    }

    /** The app sets its widget up itself, so there are no questions about that, unlike in [Widgets]. */
    private fun placeWidget() {
        // The home screen deletes widgets that it does not know, if the user went there in the meantime.
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId) ?: return fail()
        val options = Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId) }
        if (!accept(options)) return fail()
        val config = store.load()
        val cellWidth = store.screen.width / config.columns.toFloat()
        val (w, h) = Widgets.sizeInCells(info, cellWidth, store.screen.height / config.rows.toFloat())
        val provider = AppId(info.provider.flattenToShortString(), AppRepository(this).profileOf(info.profile))
        place(WidgetItem(provider, widgetId, 0, 0, w, h))
        finish()
    }

    private fun fail() {
        host.deleteAppWidgetId(widgetId)
        toast(R.string.widget_unavailable)
        finish()
    }

    private companion object {
        const val ICON_DP = 56
        const val PREVIEW_DP = 160
        const val REQUEST_BIND = 1
    }
}
