package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/** Asks before an app adds a shortcut to the home screen. Closing it in any other way than "Add" refuses. */
class PinShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        val info = request?.shortcutInfo
        if (info == null || !request.isValid) return finish()

        setContentView(R.layout.activity_pin_shortcut)
        val shortcuts = Shortcuts(this)
        val label = info.shortLabel?.toString().orEmpty()
        findViewById<ImageView>(R.id.icon).setImageDrawable(shortcuts.icon(info, ICON_DP))
        findViewById<TextView>(R.id.label).text = label
        findViewById<View>(R.id.cancel).setOnClickListener { finish() }

        val store = ConfigStore(this)
        val add = findViewById<View>(R.id.add)
        if (store.load().locked) {
            findViewById<View>(R.id.locked).visibility = View.VISIBLE
            add.visibility = View.GONE
        }
        add.setOnClickListener {
            val accepted = try {
                request.accept()
            } catch (_: RuntimeException) {
                false
            }
            if (accepted) {
                store.save(store.load().normalized().add(0, ShortcutItem(shortcuts.idOf(info), label)).first)
                ConfigStore.onChangedElsewhere?.invoke()
            } else {
                toast(R.string.shortcut_missing)
            }
            finish()
        }
    }

    private companion object {
        const val ICON_DP = 56
    }
}
