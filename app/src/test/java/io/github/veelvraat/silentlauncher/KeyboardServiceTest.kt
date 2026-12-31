package io.github.veelvraat.silentlauncher

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.DialogInterface
import android.os.Looper
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

class KeyboardServiceTest : LauncherTest() {
    @Test fun serviceSwitchesAppsAboveOthers() {
        addWorkProfile()
        OpenApps.forget()
        start()
        swipe(1200f, 700f)
        search.setText("Mapy")
        tap(rows().indexOf("Mapy, Praca"))
        controller.pause().stop()
        launcherApps.started.clear()
        val service = Robolectric.buildService(KeyboardService::class.java).create().get()
        fun front(app: String) = service.onAccessibilityEvent(
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                .apply { packageName = app }
        )
        fun key(code: Int, down: Boolean = true, meta: Int = 0) = service.onKeyEvent(
            KeyEvent(0, 0, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, 0, meta)
        )
        fun switchBy(tabs: Int) {
            key(KeyEvent.KEYCODE_ALT_LEFT, meta = KeyEvent.META_ALT_ON)
            repeat(tabs) { assertTrue(key(KeyEvent.KEYCODE_TAB, meta = KeyEvent.META_ALT_ON)) }
            key(KeyEvent.KEYCODE_ALT_LEFT, down = false)
            idle()
        }
        front("app.mapy")
        front("app.radio") // From a link, not from the launcher.
        front("com.android.systemui")
        assertEquals(listOf("Radio", "Mapy"), OpenApps.list(RecentApps(context)).map { it.label })
        switchBy(1)
        assertEquals(listOf(ComponentName("app.mapy", "Main") to work), launcherApps.started)
        front("app.mapy")
        front("app.sklep")
        switchBy(2)
        assertEquals("app.radio", launcherApps.started.last().first.packageName)
        switchBy(3) // Around, back to the first one.
        assertEquals("app.radio", launcherApps.started.last().first.packageName)

        key(KeyEvent.KEYCODE_TAB, meta = KeyEvent.META_ALT_ON)
        assertTrue(key(KeyEvent.KEYCODE_ESCAPE))
        key(KeyEvent.KEYCODE_ALT_LEFT, down = false)
        assertEquals(3, launcherApps.started.size)
        OpenApps.forget()
    }

    @Test fun remembersAppsSeenBeforeTheListIsLoaded() {
        OpenApps.forget()
        start()
        val apps = OpenApps.installed
        OpenApps.installed = null
        val service = Robolectric.buildService(KeyboardService::class.java).create().get()
        fun front(app: String) = service.onAccessibilityEvent(
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply { packageName = app }
        )
        front("app.mapy")
        OpenApps.installed = apps
        front("app.radio")
        assertEquals(listOf("Radio", "Mapy"), OpenApps.list(RecentApps(context)).map { it.label })
        OpenApps.forget()
    }

    @Test fun startAndTabOpenTheSystemScreenOfApps() {
        val service = Robolectric.buildService(KeyboardService::class.java).create().get()
        fun key(code: Int, down: Boolean = true) = service.onKeyEvent(
            KeyEvent(0, 0, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, 0, if (down) KeyEvent.META_META_ON else 0)
        )
        key(KeyEvent.KEYCODE_META_LEFT)
        assertTrue(key(KeyEvent.KEYCODE_TAB))
        key(KeyEvent.KEYCODE_META_LEFT, down = false)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_RECENTS), shadowOf(service).globalActionsPerformed)
        assertNull("the app list stays closed", shadowOf(service).nextStartedActivity)
    }

    @Test fun serviceLeavesOtherKeysToTheAppInFront() {
        val service = Robolectric.buildService(KeyboardService::class.java).create().get()
        fun KeyboardService.key(code: Int, source: Int = InputDevice.SOURCE_KEYBOARD) =
            onKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, 0, 0, 0, 0, source))
        assertFalse(service.key(KeyEvent.KEYCODE_ESCAPE))
        assertFalse(service.key(KeyEvent.KEYCODE_A))
        assertFalse(service.key(KeyEvent.KEYCODE_BUTTON_START, InputDevice.SOURCE_GAMEPAD))
        assertNull(shadowOf(service).nextStartedActivity)
        assertTrue(service.key(KeyEvent.KEYCODE_SEARCH))
        assertEquals(ACTION_START_MENU, shadowOf(service).nextStartedActivity.action)
    }

    @Test fun keyboardAccessNeedsAConsentFirst() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.findViewById<View>(R.id.keyboard_access).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(settings).nextStartedActivity)
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals(settings.getString(R.string.keyboard_access_needed), shadowOf(dialog).message)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(settings).nextStartedActivity.action)
    }
}
