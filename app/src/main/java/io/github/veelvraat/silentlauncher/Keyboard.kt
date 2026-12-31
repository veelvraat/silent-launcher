package io.github.veelvraat.silentlauncher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import android.view.KeyEvent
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
