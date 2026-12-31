package io.github.veelvraat.silentlauncher

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
}
