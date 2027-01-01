package io.github.veelvraat.silentlauncher

import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class StatusRowTest : LauncherTest() {
    private val row get() = activity.findViewById<View>(R.id.status_row)
    private val pages get() = activity.findViewById<View>(R.id.workspace)
    private fun shown(id: Int) = activity.findViewById<View>(id).visibility == View.VISIBLE
    private val connections get() = listOf(R.id.status_wifi, R.id.status_mobile, R.id.status_bluetooth).map(::shown)

    private fun hideStatusBar() {
        ConfigStore(context).let { store -> store.save(store.load().copy(hideStatusBar = true)) }
    }

    @Suppress("DEPRECATION")
    private fun connect(on: Boolean) {
        context.getSystemService(WifiManager::class.java).isWifiEnabled = on
        val telephony = context.getSystemService(TelephonyManager::class.java)
        shadowOf(telephony).setSimState(TelephonyManager.SIM_STATE_READY)
        telephony.isDataEnabled = on
        shadowOf(context.getSystemService(BluetoothManager::class.java).adapter).setEnabled(on)
    }

    private fun battery(level: Int, plugged: Int) = context.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, level)
            .putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_PLUGGED, plugged)
    )

    @Test fun isHiddenWithTheSystemStatusBar() {
        start()
        assertEquals(View.GONE, row.visibility)
        assertEquals(0, (pages.layoutParams as FrameLayout.LayoutParams).topMargin)
    }

    @Test fun showsWhatIsOnInsteadOfTheStatusBar() {
        hideStatusBar()
        connect(true)
        battery(62, 0)
        start()
        assertEquals(View.VISIBLE, row.visibility)
        assertTrue("the pages start below", pages.top >= row.bottom)
        assertTrue((activity.findViewById<View>(R.id.welcome).layoutParams as FrameLayout.LayoutParams).topMargin >= row.bottom)
        assertEquals(listOf(true, true, true), connections)
        val battery = activity.findViewById<StatusIcon>(R.id.status_battery)
        val time = activity.findViewById<View>(R.id.status_time)
        assertEquals("Bateria 62%", battery.contentDescription)
        assertTrue("the time is the last on the right", time.left >= battery.right)
        assertTrue(activity.findViewById<View>(R.id.status_bluetooth).right < battery.left)
        screenshot("status-row")

        battery(9, BatteryManager.BATTERY_PLUGGED_AC)
        connect(false)
        idle()
        activity.onWindowFocusChanged(true) // The quick settings have closed.
        assertEquals("Bateria 9%, ładuje się", battery.contentDescription)
        assertEquals(listOf(false, false, false), connections)
        screenshot("status-row-off")

        connect(true) // Mobile data is the only one that does not send a broadcast.
        context.contentResolver.notifyChange(Settings.Global.getUriFor("mobile_data"), null)
        idle()
        assertEquals(listOf(true, true, true), connections)
    }

    @Test fun stopsWatchingInTheBackground() {
        hideStatusBar()
        connect(true)
        start()
        controller.pause().stop()
        connect(false)
        activity.onWindowFocusChanged(true)
        assertEquals("not asked in the background", listOf(true, true, true), connections)
        controller.restart().start().resume()
        idle()
        assertEquals(listOf(false, false, false), connections)
    }
}
