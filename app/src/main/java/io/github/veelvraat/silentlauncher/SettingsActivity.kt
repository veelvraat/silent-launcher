package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var store: ConfigStore
    private lateinit var config: LauncherConfig

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.root).padForSystemBars()
        store = ConfigStore(this)
        config = store.load()
        showValues()
        findViewById<View>(R.id.change_launcher).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                toast(R.string.launch_failed)
            }
        }
    }

    private fun showValues() {
        slider(R.id.columns, R.id.columns_value, LauncherConfig.COLUMNS, config.columns) { copy(columns = it) }
        slider(R.id.rows, R.id.rows_value, LauncherConfig.ROWS, config.rows) { copy(rows = it) }
        slider(R.id.icon_size, R.id.icon_size_value, LauncherConfig.ICON_SIZES, config.iconSize) { copy(iconSize = it) }
        findViewById<Switch>(R.id.show_labels).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.showLabels
            setOnCheckedChangeListener { _, checked -> save(config.copy(showLabels = checked)) }
        }
    }

    private fun slider(bar: Int, value: Int, range: IntRange, current: Int, change: LauncherConfig.(Int) -> LauncherConfig) {
        val text = findViewById<TextView>(value)
        text.text = current.toString()
        findViewById<SeekBar>(bar).apply {
            setOnSeekBarChangeListener(null)
            max = range.last - range.first
            progress = current - range.first
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    text.text = (range.first + progress).toString()
                    save(config.change(range.first + progress))
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
    }

    /** Items are fitted to a new grid only when the home screen shows, so trying out sizes here loses nothing. */
    private fun save(changed: LauncherConfig) {
        config = changed
        store.save(changed)
    }
}
