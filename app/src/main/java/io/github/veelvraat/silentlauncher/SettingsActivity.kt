package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    private lateinit var store: ConfigStore
    private lateinit var config: LauncherConfig
    private val main = Handler(Looper.getMainLooper())
    private val files = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.root).padForSystemBars()
        store = ConfigStore(this)
        findViewById<View>(R.id.notification_access).setOnClickListener { openNotificationAccess() }
        findViewById<View>(R.id.notification_apps).setOnClickListener {
            start(Intent(this, NotificationAppsActivity::class.java), null)
        }
        showVersion()
        findViewById<View>(R.id.whats_new).apply {
            // Cleared notes hide the row until the next unreleased changes.
            visibility = if (resources.getStringArray(R.array.whats_new).isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { start(Intent(this@SettingsActivity, WhatsNewActivity::class.java), null) }
        }
        findViewById<View>(R.id.guide).setOnClickListener { openGuide() }
        findViewById<View>(R.id.set_default).setOnClickListener { openHomeSettings() }
        findViewById<View>(R.id.change_launcher).setOnClickListener { openHomeSettings() }
        findViewById<TextView>(R.id.layout_scope).text =
            getString(R.string.layout_scope, store.screen.width, store.screen.height)
        findViewById<View>(R.id.reset_layout).setOnClickListener { confirmReset() }
        findViewById<View>(R.id.export_settings).setOnClickListener {
            start(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "silent-launcher.json"),
                REQUEST_EXPORT,
            )
        }
        findViewById<View>(R.id.import_settings).setOnClickListener {
            // Many file providers do not know the JSON type, so any file can be chosen.
            start(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_IMPORT)
        }
    }

    /** Loaded here, because the list of notification apps changes the same file. */
    override fun onStart() {
        super.onStart()
        config = store.load()
        showValues()
        findViewById<View>(R.id.set_default).visibility = if (isDefaultLauncher()) View.GONE else View.VISIBLE
    }

    /** The system does not always recreate the activity for a new size, but the layout depends on it. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!currentScreen().matches(store.screen)) recreate()
    }

    override fun onDestroy() {
        files.shutdown()
        super.onDestroy()
    }

    /** Always visible, to give it when reporting a problem. */
    private fun showVersion() {
        val name = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.version).text = getString(R.string.version, name)
    }

    private fun start(intent: Intent, request: Int?) = try {
        if (request == null) startActivity(intent) else startActivityForResult(intent, request)
    } catch (_: ActivityNotFoundException) {
        toast(R.string.launch_failed)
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
        findViewById<Switch>(R.id.themed_icons).apply {
            visibility = if (Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
            setOnCheckedChangeListener(null)
            isChecked = config.themedIcons
            setOnCheckedChangeListener { _, checked -> save(config.copy(themedIcons = checked)) }
        }
        findViewById<Switch>(R.id.lock_layout).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.locked
            setOnCheckedChangeListener { _, checked ->
                save(config.copy(locked = checked))
                enableGrid()
            }
        }
        findViewById<Switch>(R.id.new_apps).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.newApps
            setOnCheckedChangeListener { _, checked -> save(config.copy(newApps = checked)) }
        }
        findViewById<Switch>(R.id.swipe_down).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.swipeDown
            setOnCheckedChangeListener { _, checked -> save(config.copy(swipeDown = checked)) }
        }
        findViewById<Switch>(R.id.hide_status_bar).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.hideStatusBar
            setOnCheckedChangeListener { _, checked ->
                save(config.copy(hideStatusBar = checked))
                showRowOptions()
            }
        }
        findViewById<Switch>(R.id.bluetooth_name).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.bluetoothName
            setOnCheckedChangeListener { _, checked -> save(config.copy(bluetoothName = checked)) }
        }
        findViewById<Switch>(R.id.media_controls).apply {
            setOnCheckedChangeListener(null)
            isChecked = config.mediaControls
            setOnCheckedChangeListener { _, checked ->
                save(config.copy(mediaControls = checked))
                // Android tells what is playing only together with the notifications.
                if (checked && !NotificationListener.isAllowed(this@SettingsActivity)) {
                    toast(R.string.media_access_needed)
                    openNotificationAccess()
                }
            }
        }
        showRowOptions()
        enableGrid()
    }

    /** They are about the row that is there only without the status bar. */
    private fun showRowOptions() {
        for (option in listOf(R.id.bluetooth_name, R.id.media_controls)) {
            findViewById<View>(option).visibility = if (config.hideStatusBar) View.VISIBLE else View.GONE
        }
    }

    /** A new grid can move items, so it cannot be changed while the layout is locked. */
    private fun enableGrid() {
        for (bar in listOf(R.id.columns, R.id.rows)) findViewById<SeekBar>(bar).isEnabled = !config.locked
        showReset()
    }

    /** Only when there is a layout of another screen to start from. */
    private fun showReset() {
        val layouts = store.layouts()
        findViewById<View>(R.id.reset_layout).visibility =
            if (!config.locked && layouts.isSaved(store.screen) && layouts.saved.size > 1) View.VISIBLE else View.GONE
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setMessage(R.string.reset_layout_question)
            .setPositiveButton(R.string.import_replace) { _, _ ->
                store.update { it.without(store.screen) }
                config = store.load()
                showValues()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
        showReset()
    }

    @Deprecated("The replacement needs AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQUEST_EXPORT -> export(uri)
            REQUEST_IMPORT -> readImport(uri)
        }
    }

    private fun export(uri: Uri) {
        val json = store.layouts().normalized().toJson(withWidgetIds = false)
        files.execute {
            val done = try {
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) } != null
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            main.post { toast(if (done) R.string.export_done else R.string.export_failed) }
        }
    }

    private fun readImport(uri: Uri) = files.execute {
        val imported = try {
            contentResolver.openInputStream(uri)?.use { input ->
                // Not one of our files if it is bigger; stops before it fills the memory.
                val bytes = input.readAtMost(MAX_IMPORT_BYTES + 1)
                if (bytes.size > MAX_IMPORT_BYTES) null else Layouts.fromJson(bytes.decodeToString()).normalized()
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: JSONException) {
            null
        }
        main.post {
            if (isFinishing || isDestroyed) return@post
            if (imported == null) toast(R.string.import_failed) else confirmImport(imported)
        }
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val count = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun confirmImport(imported: Layouts) {
        AlertDialog.Builder(this)
            .setMessage(R.string.import_question)
            .setPositiveButton(R.string.import_replace) { _, _ ->
                store.update { imported.claimed(store.screen).reusingWidgets(it) }
                config = store.load()
                showValues()
                toast(R.string.import_done)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        const val REQUEST_EXPORT = 1
        const val REQUEST_IMPORT = 2
        const val MAX_IMPORT_BYTES = 2_000_000
    }
}
