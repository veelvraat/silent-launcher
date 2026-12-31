package io.github.veelvraat.silentlauncher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.PixelFormat
import android.os.Handler
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.HorizontalScrollView
import android.widget.Toast
import kotlin.concurrent.thread

/** True when the user has allowed the keyboard service. */
fun Context.keyboardAccessAllowed(): Boolean =
    Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it)?.packageName == packageName }

/** Google Play requires the app itself to explain this access and get a consent before the system screen. */
fun Activity.askForKeyboardAccess() {
    if (keyboardAccessAllowed()) return openKeyboardAccess()
    AlertDialog.Builder(this)
        .setTitle(R.string.keyboard_access)
        .setMessage(R.string.keyboard_access_needed)
        .setPositiveButton(R.string.keyboard_access_agree) { _, _ -> openKeyboardAccess() }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

/** Opens the system screen where the user allows the keyboard service. */
private fun Activity.openKeyboardAccess() {
    try {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    } catch (_: android.content.ActivityNotFoundException) {
        toast(R.string.launch_failed)
    }
}

/**
 * Sees Start and Alt+Tab even when Android or another app would keep them.
 * Android passes it all keys, but it uses only those of these shortcuts, and it does not read the screen.
 * It also learns which app is in front, to list the last ones.
 */
class KeyboardService : AccessibilityService() {
    private val keys = KeyboardTracker()
    private val recentApps by lazy { RecentApps(this) }
    private var launcherInFront = false

    /** Packages that came to the front before the list of apps was loaded. */
    private var early: List<String> = emptyList()
    private var switcher: AppSwitcher? = null
    private var panel: HorizontalScrollView? = null

    override fun onServiceConnected() {
        if (OpenApps.installed != null) return
        val main = Handler(mainLooper)
        thread {
            val apps = AppRepository(this).load(ConfigStore(this).load().themedIcons)
            main.post {
                if (OpenApps.installed == null) OpenApps.installed = apps
                rememberEarly()
            }
        }
    }

    override fun onDestroy() {
        hidePanel()
        OpenApps.forget()
        super.onDestroy()
    }

    /** Only tells which app is in front. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val name = event.packageName?.toString() ?: return
        if (name == packageName) {
            // Not the row of apps, which has the same package.
            if (event.className?.endsWith("Activity") == true) launcherInFront = true
            return
        }
        early = early + name
        if (OpenApps.installed != null) rememberEarly()
    }

    private fun rememberEarly() {
        early.forEach(::remember)
        early = emptyList()
    }

    private fun remember(name: String) {
        // Android does not tell the profile, so of a personal and a work app it is the one opened last.
        val order = OpenApps.list(recentApps).map { it.key }
        val app = OpenApps.installed?.apps.orEmpty().filter { it.component.packageName == name && it.profile != PRIVATE }
            .minByOrNull { app -> order.indexOf(app.key).let { if (it < 0) order.size else it } } ?: return
        launcherInFront = false
        OpenApps.inFront(app.key)
    }

    override fun onInterrupt() = Unit

    public override fun onKeyEvent(event: KeyEvent): Boolean {
        // The Start button of a game controller belongs to the game.
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        val press = keys.press(event)
        // Start+Tab: the system's own screen of open apps. Android lets a service open it, but not move in it.
        if (event.keyCode == KeyEvent.KEYCODE_TAB && event.isMetaPressed && !event.isAltPressed) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) performGlobalAction(GLOBAL_ACTION_RECENTS)
            return true
        }
        when (press.action) {
            KeyAction.START -> {
                hidePanel()
                startSafely { startActivity(launcherKeyIntent(this, ACTION_START_MENU)) }
            }
            KeyAction.SWITCH_FORWARD -> step(back = false)
            KeyAction.SWITCH_BACK -> step(back = true)
            KeyAction.SWITCH_COMMIT -> {
                switcher?.commit()
                hidePanel()
            }
            KeyAction.SWITCH_CANCEL -> hidePanel()
            // Outside the launcher, Escape is for the app in front.
            KeyAction.ESCAPE -> return false
            KeyAction.NONE -> Unit
        }
        return press.used
    }

    private fun step(back: Boolean) {
        val current = switcher ?: showPanel() ?: return
        current.step(back, fromApp = !launcherInFront) { OpenApps.list(recentApps) }
        if (!current.isOpen) {
            hidePanel()
            Toast.makeText(this, R.string.no_recent_apps, Toast.LENGTH_SHORT).show()
        }
    }

    /** Above the app in front, so that the launcher does not have to open first. */
    @SuppressLint("ClickableViewAccessibility", "InflateParams") // Only watches touches outside.
    private fun showPanel(): AppSwitcher? {
        val themed = ContextThemeWrapper(this, R.style.Theme_Launcher)
        val view = LayoutInflater.from(themed).inflate(R.layout.switcher, null) as HorizontalScrollView
        view.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) hidePanel()
            false
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            title = getString(R.string.switch_apps)
        }
        try {
            getSystemService(WindowManager::class.java).addView(view, params)
        } catch (e: RuntimeException) {
            Log.w("SilentLauncher", "Cannot show the app switcher", e)
            return null
        }
        panel = view
        return AppSwitcher(view, ::open).also { switcher = it }
    }

    private fun hidePanel() {
        panel?.let { getSystemService(WindowManager::class.java).removeViewImmediate(it) }
        panel = null
        switcher = null
        keys.reset()
    }

    private fun open(app: AppEntry) {
        hidePanel()
        startSafely {
            getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, null, null)
            if (app.profile != PRIVATE) {
                recentApps.add(app.key)
                OpenApps.inFront(app.key)
            }
        }
    }

    private fun startSafely(start: () -> Unit) {
        try {
            start()
        } catch (e: RuntimeException) {
            Log.w("SilentLauncher", "Cannot open from the keyboard", e)
            Toast.makeText(this, R.string.launch_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
