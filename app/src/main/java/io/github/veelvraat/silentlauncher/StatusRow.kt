package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi

/**
 * Stands in for the hidden status bar: the connections that are on, the battery and the time.
 * It uses the space next to the camera, and the pages start below it.
 */
class StatusRow(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val wifi: StatusIcon
    private val mobile: StatusIcon
    private val bluetooth: StatusIcon
    private val battery: StatusIcon
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val density = resources.displayMetrics.density
    private val networkType: TextView
    private val bluetoothName: TextView
    private val media: MediaControls
    private val audio = context.getSystemService(AudioManager::class.java)
    private var phone: PhoneWatcher? = null
    private var showsBluetoothName = false

    /** The one away from the corners, in this view; empty without one. */
    private var camera = Rect()
    private var started = false
    private var cutoutTop = 0

    /** Of the connected Wi-Fi; null without one. */
    private var wifiNetwork: NetworkCapabilities? = null

    init {
        gravity = Gravity.CENTER_VERTICAL
        LayoutInflater.from(context).inflate(R.layout.status_row, this)
        wifi = findViewById(R.id.status_wifi)
        mobile = findViewById(R.id.status_mobile)
        bluetooth = findViewById(R.id.status_bluetooth)
        battery = findViewById(R.id.status_battery)
        networkType = findViewById(R.id.status_network_type)
        bluetoothName = findViewById(R.id.status_bluetooth_name)
        media = findViewById(R.id.status_media)
        bluetoothName.isSelected = true // Only then a name that is too long moves.
        wifi.kind = StatusIcon.Kind.WIFI
        mobile.kind = StatusIcon.Kind.MOBILE
        bluetooth.kind = StatusIcon.Kind.BLUETOOTH
        battery.kind = StatusIcon.Kind.BATTERY
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) showBattery(intent) else refresh()
        }
    }

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            wifiNetwork = capabilities
            refresh()
        }

        override fun onLost(network: Network) {
            wifiNetwork = null
            refresh()
        }
    }

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = refresh()
    }

    /** Android does not announce a change of mobile data in any other way without a permission. */
    private val mobileDataObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    /** Watches the state only while the launcher is on the screen. */
    fun start(show: Boolean, bluetoothName: Boolean, mediaControls: Boolean) {
        showsBluetoothName = bluetoothName
        visibility = if (show) VISIBLE else GONE
        place()
        if (!show || started) return
        started = true
        if (mediaControls) media.start()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_TIME_TICK) // For the signal, where nothing else announces it.
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        // Only the system can send these, but Bluetooth is a part of it that counts as another app.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(receiver, filter)
        // With two SIM cards, the name of the setting ends with the number of the card.
        for (name in listOf("mobile_data", "mobile_data" + SubscriptionManager.getDefaultDataSubscriptionId())) {
            context.contentResolver.registerContentObserver(Settings.Global.getUriFor(name), false, mobileDataObserver)
        }
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(request, wifiCallback, Handler(Looper.getMainLooper()))
        audio.registerAudioDeviceCallback(audioCallback, Handler(Looper.getMainLooper()))
        // Before Android 12, the type of the network would need a permission that the user has to allow.
        if (Build.VERSION.SDK_INT >= 31) phone = telephony()?.let { PhoneWatcher(it, ::refresh) }
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        media.stop()
        context.unregisterReceiver(receiver)
        audio.unregisterAudioDeviceCallback(audioCallback)
        context.contentResolver.unregisterContentObserver(mobileDataObserver)
        connectivity.unregisterNetworkCallback(wifiCallback)
        wifiNetwork = null
        if (Build.VERSION.SDK_INT >= 31) phone?.stop()
        phone = null
    }

    /** Also after the quick settings close, because Android does not announce every change. */
    fun refresh() {
        if (!started) return
        wifi.show(wifiOn(), wifiLevel(), R.string.status_wifi)
        mobile.show(mobileDataOn(), mobileLevel(), R.string.status_mobile)
        val type = if (Build.VERSION.SDK_INT >= 31) phone?.networkName.orEmpty() else ""
        networkType.text = type
        networkType.visibility = if (mobile.visibility == VISIBLE && type.isNotEmpty()) VISIBLE else GONE
        val headphones = bluetoothAudio()
        bluetooth.show(bluetoothOn(), if (headphones.isEmpty()) 0 else LEVELS, R.string.status_bluetooth)
        // A device without a name has the name of the phone here.
        val names = if (!showsBluetoothName) "" else headphones.map { it.productName.toString().trim() }.filter { it.isNotEmpty() && it != Build.MODEL }
            .distinct().joinToString()
        // Setting the same text again would start the movement again.
        if (bluetoothName.text.toString() != names) bluetoothName.text = names
        bluetoothName.visibility = if (bluetooth.visibility == VISIBLE && names.isNotEmpty()) VISIBLE else INVISIBLE
    }

    /** Headphones, speakers and cars. Other devices would need a permission that the user has to allow. */
    private fun bluetoothAudio() =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in BLUETOOTH_AUDIO }

    private fun StatusIcon.show(on: Boolean, level: Int, name: Int) {
        visibility = if (on) VISIBLE else GONE
        this.level = level
        contentDescription = context.getString(name)
    }

    private fun showBattery(intent: Intent) {
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = (intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale).coerceIn(0, 100)
        battery.level = percent
        battery.charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        battery.contentDescription =
            context.getString(if (battery.charging) R.string.status_charging else R.string.status_battery, percent)
    }

    private fun wifiOn() = ask { context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled }

    /** All parts are dim when Wi-Fi is on but not connected. */
    private fun wifiLevel(): Int {
        val network = wifiNetwork ?: return 0
        val strength = if (Build.VERSION.SDK_INT >= 29) network.signalStrength else return LEVELS
        if (strength == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) return LEVELS
        @Suppress("DEPRECATION")
        return WifiManager.calculateSignalLevel(strength, LEVELS) + 1
    }

    /** Of two SIM cards, the one used for data. */
    private fun telephony(): TelephonyManager? {
        val telephony = context.getSystemService(TelephonyManager::class.java) ?: return null
        val id = SubscriptionManager.getDefaultDataSubscriptionId()
        return if (id == SubscriptionManager.INVALID_SUBSCRIPTION_ID) telephony else telephony.createForSubscriptionId(id)
    }

    @SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is enough, and ask() expects a refusal.
    private fun mobileDataOn() = ask {
        telephony()?.let { it.simState == TelephonyManager.SIM_STATE_READY && it.isDataEnabled } == true &&
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 0
    }

    private fun mobileLevel() =
        if (Build.VERSION.SDK_INT >= 28) telephony()?.signalStrength?.level ?: 0 else LEVELS

    @SuppressLint("MissingPermission") // Needed only up to Android 11, and declared for it.
    private fun bluetoothOn() = ask { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled }

    /** Devices without that hardware may refuse the question. */
    private fun ask(question: () -> Boolean?) = try {
        question() == true
    } catch (_: RuntimeException) {
        false
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val side = (SIDE_DP * density).toInt()
        var left = side
        var right = side
        cutoutTop = 0
        camera = Rect()
        if (Build.VERSION.SDK_INT >= 28) insets.displayCutout?.let { cutout ->
            cutoutTop = cutout.safeInsetTop
            // A camera in the corner takes the place of the icons; in the middle it does not touch them.
            val width = resources.displayMetrics.widthPixels
            val room = ICONS_DP * density
            for (hole in cutout.boundingRects.filter { it.top < cutoutTop }) {
                if (hole.left < room) left = maxOf(left, hole.right)
                else if (hole.right > width - room) right = maxOf(right, width - hole.left)
                else camera = hole
            }
        }
        setPadding(left, 0, right, 0)
        place()
        return super.onApplyWindowInsets(insets)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        media.placeBy(battery.left, camera.left, camera.right, (GAP_DP * density).toInt())
        keepNameOffCamera()
    }

    private fun keepNameOffCamera() {
        val name = bluetoothName
        val (left, right) =
            if (camera.isEmpty) 0 to 0
            else besideCamera(
                name.left, name.right, camera.left, camera.right, (GAP_DP * density).toInt(), (NAME_DP * density).toInt(),
            )
        if (name.paddingLeft == left && name.paddingRight == right) return
        // During a layout, a change of the padding would be lost.
        post { name.setPadding(left, 0, right, 0) }
    }

    /** The screen is already padded below the camera, so only what is missing there is taken from the pages. */
    private fun place() {
        val size = maxOf((HEIGHT_DP * density).toInt(), cutoutTop)
        val params = layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.height != size || params.topMargin != -cutoutTop) {
            params.height = size
            params.topMargin = -cutoutTop
            layoutParams = params
        }
        val below = if (visibility == VISIBLE) size - cutoutTop else 0
        val home = parent as? View ?: return
        home.findViewById<View>(R.id.workspace).putBelow(below)
        home.findViewById<View>(R.id.welcome).putBelow(below + (WELCOME_DP * density).toInt())
    }

    private fun View.putBelow(top: Int) {
        val params = layoutParams as FrameLayout.LayoutParams
        if (params.topMargin == top) return
        params.topMargin = top
        layoutParams = params
    }

    private companion object {
        const val LEVELS = 4
        const val HEIGHT_DP = 28
        const val SIDE_DP = 20
        const val ICONS_DP = 130
        const val WELCOME_DP = 16
        const val GAP_DP = 6
        const val NAME_DP = 56

        // The last three are from newer versions of Android, and older ones never return them.
        val BLUETOOTH_AUDIO = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }
}

/**
 * What to leave empty on the left and right of a text, so that it is not under the camera. It stays before the camera when
 * there is [enough] room, and otherwise takes the wider place.
 */
fun besideCamera(left: Int, right: Int, cameraLeft: Int, cameraRight: Int, gap: Int, enough: Int): Pair<Int, Int> {
    if (cameraRight + gap <= left || cameraLeft - gap >= right) return 0 to 0
    val before = cameraLeft - gap - left
    val after = right - cameraRight - gap
    return if (before >= enough || before >= after) 0 to right - cameraLeft + gap else cameraRight + gap - left to 0
}

/** The signal and the type of the mobile network, as Android announces them. */
@RequiresApi(31)
private class PhoneWatcher(private val telephony: TelephonyManager, private val changed: () -> Unit) {
    var networkName = ""
        private set

    private val callback =
        object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener, TelephonyCallback.SignalStrengthsListener {
            override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                networkName = networkName(info.networkType, info.overrideNetworkType)
                changed()
            }

            override fun onSignalStrengthsChanged(signal: SignalStrength) = changed()
        }

    init {
        val main = Handler(Looper.getMainLooper())
        try {
            telephony.registerTelephonyCallback(main::post, callback)
        } catch (e: RuntimeException) { // A device without a phone.
            Log.w("SilentLauncher", "Cannot watch the mobile network", e)
        }
    }

    fun stop() = try {
        telephony.unregisterTelephonyCallback(callback)
    } catch (e: RuntimeException) {
        Log.w("SilentLauncher", "Cannot stop watching the mobile network", e)
    }
}

/** Most 5G phones are on LTE with 5G added; Android then tells the 5G only in [override]. */
@Suppress("DEPRECATION")
fun networkName(type: Int, override: Int): String = when {
    override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
        override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE ||
        override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G"
    else -> when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_TD_SCDMA,
        TelephonyManager.NETWORK_TYPE_EVDO_0, TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
        TelephonyManager.NETWORK_TYPE_EHRPD -> "3G"
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GSM,
        TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT, TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
        else -> ""
    }
}

/** One icon, also of a button, drawn for its state: signal from 0 to 4 (for Bluetooth, 0 is not connected), or the battery in percent. */
class StatusIcon(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    enum class Kind { WIFI, MOBILE, BLUETOOTH, BATTERY, PREVIOUS, PLAY, PAUSE, NEXT }

    var kind = Kind.WIFI
        set(value) {
            field = value
            invalidate()
        }

    /** A button can be bigger than its icon. */
    var maxSize = Int.MAX_VALUE
    var level = 0
        set(value) {
            field = value
            invalidate()
        }
    var charging = false
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        addShadow()
    }

    /** To be seen on a light wallpaper. */
    private fun addShadow() = paint.setShadowLayer(2f, 0f, 0.5f, 0xB0000000.toInt())

    /** All icons are drawn on a field of 24 by 24. */
    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width, height, maxSize) / 24f
        canvas.translate((width - 24 * scale) / 2, (height - 24 * scale) / 2)
        canvas.scale(scale, scale)
        fun button(shape: Path) {
            part(0, filled = true)
            canvas.drawPath(shape, paint)
        }
        when (kind) {
            Kind.WIFI -> {
                part(1, filled = true)
                canvas.drawCircle(12f, 19.5f, 1.9f, paint)
                for (arc in 1..3) {
                    part(arc + 1, filled = false)
                    val radius = 1f + arc * 4.8f
                    canvas.drawArc(12 - radius, 19.5f - radius, 12 + radius, 19.5f + radius, 225f, 90f, false, paint)
                }
            }
            Kind.MOBILE -> for (bar in 1..4) {
                part(bar, filled = true)
                val left = bar * 5.5f - 3.5f
                canvas.drawRoundRect(left, 21 - bar * 4.5f, left + 3.6f, 21f, 1f, 1f, paint)
            }
            Kind.BLUETOOTH -> {
                part(1, filled = false)
                canvas.drawPath(BLUETOOTH, paint)
            }
            Kind.BATTERY -> {
                part(0, filled = false)
                canvas.drawRoundRect(1.5f, 6.5f, 20f, 17.5f, 3f, 3f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(21.6f, 10f, 23.4f, 14f, 0.8f, 0.8f, paint)
                if (level <= LOW && !charging) paint.color = RED
                canvas.drawRoundRect(3.6f, 8.6f, 3.6f + 14.3f * level / 100, 15.4f, 1.2f, 1.2f, paint)
                if (charging) {
                    paint.clearShadowLayer() // It would darken the inside.
                    paint.color = Color.BLACK
                    paint.style = Paint.Style.STROKE
                    canvas.drawPath(BOLT, paint)
                    paint.color = Color.WHITE
                    paint.style = Paint.Style.FILL
                    canvas.drawPath(BOLT, paint)
                    addShadow()
                }
            }
            Kind.PLAY -> button(PLAY)
            Kind.PAUSE -> button(PAUSE)
            Kind.NEXT -> button(NEXT)
            Kind.PREVIOUS -> {
                canvas.translate(24f, 0f)
                canvas.scale(-1f, 1f)
                button(NEXT)
            }
        }
    }

    /** A part of the signal that is missing stays visible, but dim. */
    private fun part(from: Int, filled: Boolean) {
        paint.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.WHITE
        paint.alpha = if (kind == Kind.BATTERY || level >= from) 255 else 90
    }

    private companion object {
        const val LOW = 15
        const val RED = 0xFFFF6B5E.toInt()
        val BLUETOOTH = Path().apply {
            moveTo(6.5f, 7f); lineTo(17f, 17f); lineTo(12f, 21.5f); lineTo(12f, 2.5f); lineTo(17f, 7f); lineTo(6.5f, 17f)
        }
        val PLAY = Path().apply { moveTo(6f, 3f); lineTo(20.5f, 12f); lineTo(6f, 21f); close() }
        val PAUSE = Path().apply {
            addRoundRect(5f, 3.5f, 10f, 20.5f, 1f, 1f, Path.Direction.CW)
            addRoundRect(14f, 3.5f, 19f, 20.5f, 1f, 1f, Path.Direction.CW)
        }
        val NEXT = Path().apply {
            moveTo(4f, 4.5f); lineTo(16f, 12f); lineTo(4f, 19.5f); close()
            addRoundRect(17f, 4.5f, 20f, 19.5f, 1f, 1f, Path.Direction.CW)
        }
        val BOLT = Path().apply {
            moveTo(12f, 5f); lineTo(7f, 13f); lineTo(10.4f, 13f); lineTo(9.6f, 19f); lineTo(14.6f, 11f); lineTo(11.2f, 11f); close()
        }
    }
}
