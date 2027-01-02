package io.github.veelvraat.silentlauncher

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.view.View
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.any
import org.mockito.Mockito.atLeastOnce
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow

/** Keeps what was asked of the player. */
@Implements(MediaController.TransportControls::class)
class PlayerShadow {
    val asked = mutableListOf<String>()
    @Implementation fun play() { asked += "play" }
    @Implementation fun pause() { asked += "pause" }
    @Implementation fun skipToNext() { asked += "next" }
    @Implementation fun skipToPrevious() { asked += "previous" }
}

@Config(shadows = [PlayerShadow::class])
class MediaControlsTest : LauncherTest() {
    private val skips = PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
    private val buttons = listOf(R.id.media_app, R.id.media_previous, R.id.media_play, R.id.media_next)

    private fun button(id: Int) = activity.findViewById<View>(id)
    private fun shown() = buttons.filter { button(R.id.status_media).visibility == View.VISIBLE && button(it).visibility == View.VISIBLE }

    private fun turnOn(access: Boolean = true) {
        ConfigStore(context).let { it.save(it.load().copy(hideStatusBar = true, mediaControls = true)) }
        if (access) Settings.Secure.putString(
            context.contentResolver, "enabled_notification_listeners",
            ComponentName(context, NotificationListener::class.java).flattenToString(),
        )
    }

    private fun MediaController.set(state: Int, actions: Long = skips) {
        val playback = PlaybackState.Builder().setState(state, 0, 1f).setActions(actions).build()
        `when`(playbackState).thenReturn(playback)
    }

    private val MediaController.asked get() = Shadow.extract<PlayerShadow>(transportControls).asked

    private fun player(state: Int, actions: Long = skips, app: String = context.packageName): MediaController {
        val controller = mock(MediaController::class.java)
        val token = MediaSession(context, "player").sessionToken
        val controls = Shadow.newInstanceOf(MediaController.TransportControls::class.java)
        `when`(controller.sessionToken).thenReturn(token)
        `when`(controller.transportControls).thenReturn(controls)
        `when`(controller.packageName).thenReturn(app)
        controller.set(state, actions)
        shadowOf(context.getSystemService(MediaSessionManager::class.java)).addController(controller)
        return controller
    }

    /** As the system does after the playback changes. */
    private fun MediaController.announce() {
        val callback = ArgumentCaptor.forClass(MediaController.Callback::class.java)
        verify(this, atLeastOnce()).registerCallback(callback.capture(), any())
        callback.value.onPlaybackStateChanged(playbackState)
        idle()
    }

    @Test fun controlsTheAppThatPlays() {
        turnOn()
        player(PlaybackState.STATE_PAUSED)
        val player = player(PlaybackState.STATE_PLAYING)
        start()
        assertEquals("two on a narrow screen", listOf(R.id.media_play, R.id.media_next), shown())
        assertEquals("Wstrzymaj", button(R.id.media_play).contentDescription)
        assertTrue(button(R.id.status_media).right <= button(R.id.status_battery).left)
        screenshot("media-narrow")
        button(R.id.media_next).performClick()
        assertEquals(listOf("next"), player.asked)
        button(R.id.media_play).performClick()
        assertEquals(listOf("next", "pause"), player.asked)

        player.set(PlaybackState.STATE_PAUSED, 0)
        player.announce()
        assertEquals("only what the app can do", listOf(R.id.media_play), shown())
        assertEquals("Odtwarzaj", button(R.id.media_play).contentDescription)
        button(R.id.media_play).performClick()
        assertEquals("play", player.asked.last()) // And not the other app, which is paused too.
    }

    @Test @Config(qualifiers = "pl-w900dp-h700dp-xhdpi") fun aWideScreenAlsoGoesBackAndOpensTheApp() {
        turnOn()
        val player = player(PlaybackState.STATE_PLAYING)
        start()
        assertEquals(buttons, shown())
        screenshot("media-wide")
        button(R.id.media_previous).performClick()
        assertEquals(listOf("previous"), player.asked)
        val screen = Intent("player").setPackage(context.packageName)
        val pending = PendingIntent.getActivity(context, 0, screen, PendingIntent.FLAG_IMMUTABLE)
        `when`(player.sessionActivity).thenReturn(pending)
        button(R.id.media_app).performClick()
        assertEquals("player", shadowOf(activity).nextStartedActivity.action)
    }

    @Test fun showsNothingWhenNothingPlays() {
        turnOn()
        player(PlaybackState.STATE_STOPPED)
        start()
        assertEquals(emptyList<Int>(), shown())
        player(PlaybackState.STATE_PLAYING) // An app that starts later.
        idle()
        assertEquals(listOf(R.id.media_play, R.id.media_next), shown())
    }

    @Test fun needsTheOptionAndNotificationAccess() {
        turnOn(access = false)
        player(PlaybackState.STATE_PLAYING)
        start()
        assertEquals(emptyList<Int>(), shown())

        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val option = settings.findViewById<Switch>(R.id.media_controls)
        option.performClick()
        assertEquals("nothing to allow when turned off", null, shadowOf(settings).nextStartedActivity)
        option.performClick()
        assertTrue(shadowOf(settings).nextStartedActivity.action!!.contains("NOTIFICATION_LISTENER"))
        option.performClick()
        turnOn()
        ConfigStore(context).let { it.save(it.load().copy(mediaControls = false)) }
        controller.pause().stop().restart().start().resume()
        assertEquals("off at first", emptyList<Int>(), shown())
    }

    @Test fun buttonsStayOffTheCamera() {
        fun place(count: Int, cameraLeft: Int, cameraRight: Int) = placeButtons(count, 270, cameraLeft, cameraRight, 6, 28, 40)
        assertEquals("no camera", 40 to 0, place(2, 0, 0))
        assertEquals("enough room", 40 to 0, place(2, 160, 180))
        assertEquals("smaller", 32 to 0, place(2, 170, 200))
        assertEquals("before the camera", 40 to 76, place(4, 200, 220))
    }
}
