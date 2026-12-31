package io.github.veelvraat.silentlauncher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/** What a hardware key asks the launcher to do. */
enum class KeyAction {
    NONE, START, SWITCH_FORWARD, SWITCH_BACK, SWITCH_COMMIT, SWITCH_CANCEL, ESCAPE,
}

/**
 * Turns presses of a hardware keyboard into [KeyAction]s.
 * Start is a tap of Meta, or the Search, All apps or Start key. Alt+Tab switches apps.
 */
class KeyboardTracker {
    private var metaDown = false
    private var metaAlone = false
    var switching = false
        private set

    fun reset() {
        metaDown = false
        metaAlone = false
        switching = false
    }

    /** [used] is true when the launcher, and not the focused app, should see this key. */
    fun press(
        keyCode: Int, down: Boolean, alt: Boolean, shift: Boolean, ctrl: Boolean, meta: Boolean, repeat: Int,
    ): KeyPress {
        if (keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT) {
            if (down) {
                if (repeat == 0) {
                    metaDown = true
                    metaAlone = !alt && !ctrl && !shift
                }
                return KeyPress(KeyAction.NONE, used = true)
            }
            val start = metaAlone
            metaDown = false
            metaAlone = false
            return KeyPress(if (start) KeyAction.START else KeyAction.NONE, used = true)
        }
        if (down && metaDown) metaAlone = false

        if (keyCode == KeyEvent.KEYCODE_TAB && down && alt && !ctrl && !meta) {
            switching = true
            return KeyPress(if (shift) KeyAction.SWITCH_BACK else KeyAction.SWITCH_FORWARD, used = true)
        }
        if ((keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) && !down && switching) {
            switching = false
            return KeyPress(KeyAction.SWITCH_COMMIT, used = true)
        }
        if (switching && down) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN ->
                    return KeyPress(KeyAction.SWITCH_FORWARD, used = true)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP ->
                    return KeyPress(KeyAction.SWITCH_BACK, used = true)
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (repeat == 0) {
                        switching = false
                        return KeyPress(KeyAction.SWITCH_COMMIT, used = true)
                    }
                    return KeyPress(KeyAction.NONE, used = true)
                }
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> {
                    if (repeat == 0) {
                        switching = false
                        return KeyPress(KeyAction.SWITCH_CANCEL, used = true)
                    }
                    return KeyPress(KeyAction.NONE, used = true)
                }
            }
        }
        if (down && repeat == 0 && !alt && !ctrl && !meta && keyCode in START_KEYS) {
            return KeyPress(KeyAction.START, used = true)
        }
        if (down && repeat == 0 && keyCode == KeyEvent.KEYCODE_ESCAPE) {
            return KeyPress(KeyAction.ESCAPE, used = true)
        }
        return KeyPress(KeyAction.NONE, used = false)
    }

    fun press(event: KeyEvent) = press(
        event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.isAltPressed, event.isShiftPressed,
        event.isCtrlPressed, event.isMetaPressed, event.repeatCount,
    )

    companion object {
        // KEYCODE_ALL_APPS is 284 and exists from Android 9; older phones simply never send it.
        val START_KEYS = setOf(KeyEvent.KEYCODE_SEARCH, 284, KeyEvent.KEYCODE_BUTTON_START)
    }
}

data class KeyPress(val action: KeyAction, val used: Boolean)

/** Opens the app list, also from the system's all-apps action and from the keyboard service. */
const val ACTION_START_MENU = "io.github.veelvraat.silentlauncher.START_MENU"
const val ACTION_SWITCH = "io.github.veelvraat.silentlauncher.SWITCH"
const val ACTION_SWITCH_COMMIT = "io.github.veelvraat.silentlauncher.SWITCH_COMMIT"
const val ACTION_SWITCH_CANCEL = "io.github.veelvraat.silentlauncher.SWITCH_CANCEL"
const val EXTRA_SWITCH_BACK = "back"
const val EXTRA_FROM_APP = "from_app"

fun launcherKeyIntent(context: Context, action: String) =
    Intent(context, MainActivity::class.java).setAction(action)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

/**
 * Android 12 and newer ask the default launcher to show all apps through a system action.
 * The method is hidden, and only the current recents app may call it, so a failure is ignored.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
fun registerAllAppsAction(context: Context) {
    if (Build.VERSION.SDK_INT < 31 || !context.isDefaultLauncher()) return
    try {
        val pending = PendingIntent.getActivity(
            context, ALL_APPS_ACTION, launcherKeyIntent(context, Intent.ACTION_ALL_APPS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val label = context.getString(R.string.open_apps)
        val action = RemoteAction(Icon.createWithResource(context, R.mipmap.ic_launcher), label, label, pending)
        AccessibilityManager::class.java
            .getMethod("registerSystemAction", RemoteAction::class.java, Int::class.javaPrimitiveType)
            .invoke(context.getSystemService(AccessibilityManager::class.java), action, ALL_APPS_ACTION)
    } catch (e: ReflectiveOperationException) {
        Log.w("SilentLauncher", "Cannot register the all apps action", e)
    } catch (e: RuntimeException) {
        Log.w("SilentLauncher", "Cannot register the all apps action", e)
    }
}

private const val ALL_APPS_ACTION = 14 // AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS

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
 */
open class KeyboardService : AccessibilityService() {
    private val keys = KeyboardTracker()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // The Start button of a game controller belongs to the game.
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        val press = keys.press(event)
        // Outside the launcher, Escape is for the app in front.
        if (press.action == KeyAction.ESCAPE) return false
        if (press.action != KeyAction.NONE) deliver(press.action)
        return press.used
    }

    private fun deliver(action: KeyAction) {
        val intent = when (action) {
            KeyAction.START -> launcherKeyIntent(this, ACTION_START_MENU)
            KeyAction.SWITCH_FORWARD -> launcherKeyIntent(this, ACTION_SWITCH)
                .putExtra(EXTRA_SWITCH_BACK, false).putExtra(EXTRA_FROM_APP, !MainActivity.visible)
            KeyAction.SWITCH_BACK -> launcherKeyIntent(this, ACTION_SWITCH)
                .putExtra(EXTRA_SWITCH_BACK, true).putExtra(EXTRA_FROM_APP, !MainActivity.visible)
            KeyAction.SWITCH_COMMIT -> launcherKeyIntent(this, ACTION_SWITCH_COMMIT)
            KeyAction.SWITCH_CANCEL -> launcherKeyIntent(this, ACTION_SWITCH_CANCEL)
            else -> return
        }
        try {
            startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w("SilentLauncher", "Cannot open the launcher from the keyboard", e)
        }
    }
}
