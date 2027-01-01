package io.github.veelvraat.silentlauncher

import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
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

    @Test fun tellsTheTypeOfTheMobileNetwork() {
        fun name(type: Int, override: Int = 0) = networkName(type, override)
        assertEquals("5G", name(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("5G", name(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("LTE", name(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA))
        assertEquals("3G", name(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals("2G", name(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals("", name(TelephonyManager.NETWORK_TYPE_UNKNOWN))

        hideStatusBar()
        connect(true)
        start()
        val label = activity.findViewById<TextView>(R.id.status_network_type)
        assertEquals("not known yet", View.GONE, label.visibility)
        if (Build.VERSION.SDK_INT < 31) return
        fun network(type: Int, override: Int) {
            val info = mock(TelephonyDisplayInfo::class.java)
            `when`(info.networkType).thenReturn(type)
            `when`(info.overrideNetworkType).thenReturn(override)
            shadowOf(context.getSystemService(TelephonyManager::class.java)).setTelephonyDisplayInfo(info)
            idle()
        }
        network(TelephonyManager.NETWORK_TYPE_LTE, 0)
        assertEquals("LTE", label.text.toString())
        assertEquals(View.VISIBLE, label.visibility)
        network(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA)
        assertEquals("5G", label.text.toString())
        screenshot("status-row-5g")
        connect(false)
        activity.onWindowFocusChanged(true)
        assertEquals("only with mobile data on", View.GONE, label.visibility)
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
