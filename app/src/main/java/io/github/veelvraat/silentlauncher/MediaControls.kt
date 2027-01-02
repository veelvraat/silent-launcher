package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Buttons for the app that plays music or a video, or that was paused last. Android tells about these apps
 * to launchers with notification access. A wide screen also gets a button that goes back and one that opens the app.
 */
class MediaControls(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val wide = resources.configuration.screenWidthDp >= WIDE_DP
    private val app: ImageView
    private val previous: StatusIcon
    private val play: StatusIcon
    private val next: StatusIcon
    private var started = false
    private var controllers = emptyList<MediaController>()
    private var current: MediaController? = null
    private var appShown: String? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.media_controls, this)
        app = findViewById(R.id.media_app)
        previous = findViewById(R.id.media_previous)
        play = findViewById(R.id.media_play)
        next = findViewById(R.id.media_next)
        previous.kind = StatusIcon.Kind.PREVIOUS
        next.kind = StatusIcon.Kind.NEXT
        for (icon in listOf(previous, play, next)) icon.maxSize = (ICON_DP * resources.displayMetrics.density).toInt()
        app.setOnClickListener { current?.let(::open) }
        previous.setOnClickListener { current?.transportControls?.skipToPrevious() }
        next.setOnClickListener { current?.transportControls?.skipToNext() }
        play.setOnClickListener {
            val controller = current ?: return@setOnClickListener
            if (controller.playbackState.isPlaying()) controller.transportControls.pause()
            else controller.transportControls.play()
        }
        visibility = GONE
    }

    /** All of them, because another app can start to play. */
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }

    fun start() {
        if (started || !NotificationListener.isAllowed(context)) return
        val listener = ComponentName(context, NotificationListener::class.java)
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsListener, listener, main)
            started = true
            watch(sessions.getActiveSessions(listener))
        } catch (e: SecurityException) { // The access has just been withdrawn.
            Log.w("SilentLauncher", "Cannot see what is playing", e)
            stop()
        }
    }

    fun stop() {
        if (started) sessions.removeOnActiveSessionsChangedListener(sessionsListener)
        started = false
        watch(emptyList())
    }

    private fun watch(new: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(callback) }
        controllers = new
        controllers.forEach { it.registerCallback(callback, main) }
        refresh()
    }

    private fun refresh() {
        val playing = controllers.firstOrNull { it.playbackState.isPlaying() }
        // After a pause the buttons stay with the same app. Android puts the one used last first.
        val paused = controllers.filter { it.playbackState?.state == PlaybackState.STATE_PAUSED }
        val controller = playing ?: paused.firstOrNull { it.sessionToken == current?.sessionToken } ?: paused.firstOrNull()
        current = controller
        visibility = if (controller != null) VISIBLE else GONE
        if (controller == null) return
        val actions = controller.playbackState?.actions ?: 0
        val isPlaying = playing != null
        play.kind = if (isPlaying) StatusIcon.Kind.PAUSE else StatusIcon.Kind.PLAY
        play.contentDescription = context.getString(if (isPlaying) R.string.media_pause else R.string.media_play)
        next.visibility = if (actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) VISIBLE else GONE
        previous.visibility = if (wide && actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) VISIBLE else GONE
        app.visibility = if (wide && showApp(controller.packageName)) VISIBLE else GONE
    }

    /** False when the app cannot be opened anyway. */
    private fun showApp(name: String): Boolean {
        if (appShown == name) return true
        val packages = context.packageManager
        return try {
            val info = packages.getApplicationInfo(name, 0)
            app.setImageDrawable(info.loadIcon(packages))
            app.contentDescription = context.getString(R.string.media_open, info.loadLabel(packages))
            appShown = name
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Most players tell which of their screens shows what is playing. */
    private fun open(controller: MediaController) {
        try {
            controller.sessionActivity?.let {
                return it.send(context, 0, null, null, null, null, allowActivityStart())
            }
        } catch (_: PendingIntent.CanceledException) {
            // The app itself can still be opened.
        }
        val intent = context.packageManager.getLaunchIntentForPackage(controller.packageName)
        if (intent != null) context.startActivity(intent) else (context as Activity).toast(R.string.launch_failed)
    }

    /** Keeps the buttons off the camera, with the battery to their right. */
    fun placeBy(batteryLeft: Int, cameraLeft: Int, cameraRight: Int, gap: Int) {
        val buttons = (0 until childCount).map(::getChildAt)
        val count = buttons.count { it.visibility == VISIBLE }
        if (visibility != VISIBLE || count == 0) return
        val density = resources.displayMetrics.density
        val (width, end) = placeButtons(
            count, batteryLeft, cameraLeft, cameraRight, gap, (MIN_DP * density).toInt(), (MAX_DP * density).toInt(),
        )
        val params = layoutParams as MarginLayoutParams
        if (params.marginEnd == end && buttons.all { it.layoutParams.width == width }) return
        // During a layout, a change of the size would be lost.
        post {
            params.marginEnd = end
            layoutParams = params
            for (button in buttons) button.layoutParams = button.layoutParams.also { it.width = width }
        }
    }

    private companion object {
        const val WIDE_DP = 600
        const val ICON_DP = 20
        const val MIN_DP = 28
        const val MAX_DP = 40
    }
}

private fun PlaybackState?.isPlaying() = when (this?.state) {
    PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING,
    PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING, PlaybackState.STATE_SKIPPING_TO_NEXT,
    PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> true
    else -> false
}

/**
 * The width of one button, and the space to leave between the last one and the battery. The buttons go between
 * the camera and the battery, smaller when they have to be, and before the camera when even that is too little.
 */
fun placeButtons(count: Int, batteryLeft: Int, cameraLeft: Int, cameraRight: Int, gap: Int, min: Int, max: Int): Pair<Int, Int> {
    if (cameraRight <= cameraLeft || cameraLeft >= batteryLeft) return max to 0
    val room = (batteryLeft - cameraRight - gap) / count
    return if (room >= min) minOf(room, max) to 0 else max to batteryLeft - cameraLeft + gap
}
