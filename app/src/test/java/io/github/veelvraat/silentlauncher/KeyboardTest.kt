package io.github.veelvraat.silentlauncher

import android.content.DialogInterface
import android.os.Looper
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KeyboardTest {
    private val keys = KeyboardTracker()

    private fun press(code: Int, down: Boolean = true, alt: Boolean = false, shift: Boolean = false, repeat: Int = 0) =
        keys.press(code, down, alt, shift, ctrl = false, meta = false, repeat = repeat)

    @Test fun metaTapOpensStartAndAChordDoesNot() {
        assertTrue(press(KeyEvent.KEYCODE_META_LEFT).used)
        assertEquals(KeyAction.START, press(KeyEvent.KEYCODE_META_LEFT, down = false).action)

        press(KeyEvent.KEYCODE_META_LEFT)
        press(KeyEvent.KEYCODE_H)
        assertEquals(KeyAction.NONE, press(KeyEvent.KEYCODE_META_LEFT, down = false).action)
    }

    @Test fun searchAndAppsKeysOpenStart() {
        assertEquals(KeyAction.START, press(KeyEvent.KEYCODE_SEARCH).action)
        assertEquals(KeyAction.START, press(284).action)
        assertEquals(KeyAction.NONE, press(KeyEvent.KEYCODE_SEARCH, repeat = 1).action)
    }

    @Test fun altTabSwitchesAndReleasingAltOpensTheChoice() {
        assertEquals(KeyAction.NONE, press(KeyEvent.KEYCODE_TAB).action)
        assertEquals(KeyAction.SWITCH_FORWARD, press(KeyEvent.KEYCODE_TAB, alt = true).action)
        assertEquals(KeyAction.SWITCH_BACK, press(KeyEvent.KEYCODE_TAB, alt = true, shift = true).action)
        assertEquals(KeyAction.SWITCH_FORWARD, press(KeyEvent.KEYCODE_DPAD_RIGHT).action)
        assertEquals(KeyAction.SWITCH_COMMIT, press(KeyEvent.KEYCODE_ALT_LEFT, down = false).action)
        assertFalse(keys.switching)
    }

    @Test fun escapeCancelsSwitching() {
        press(KeyEvent.KEYCODE_TAB, alt = true)
        assertEquals(KeyAction.SWITCH_CANCEL, press(KeyEvent.KEYCODE_ESCAPE).action)
        assertEquals(KeyAction.ESCAPE, press(KeyEvent.KEYCODE_ESCAPE).action)
    }

    /** Opens the protected method. */
    private class Service : KeyboardService() {
        fun key(code: Int, source: Int = InputDevice.SOURCE_KEYBOARD) =
            onKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, 0, 0, 0, 0, source))
    }

    @Test fun serviceLeavesOtherKeysToTheAppInFront() {
        val service = Robolectric.buildService(Service::class.java).create().get()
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
