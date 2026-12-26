package dev.mytube.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.mytube.MainActivity

/**
 * Keeps the video playing when MyTube isn't on screen, with a media notification in the
 * notification shade (title, channel, picture, play/pause, skip).
 *
 * Removing that notification (Android allows it once playback is paused) makes Android send the
 * player a "stop": we catch that and close the whole app.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var exiting = false

    override fun onCreate() {
        super.onCreate()
        // No notification once nothing is loaded (e.g. after closing the video in the app)
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        val player = PlayerHolder.get(this)

        // Only the notification and other outside controllers use this wrapper; the app's own
        // code talks to the player directly, so its own stops (e.g. switching videos) don't count.
        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun stop() {
                super.stop()
                exitApp()
            }
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(openApp) // tapping the notification opens MyTube
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun exitApp() {
        if (exiting) return
        exiting = true
        PlayerHolder.requestExit()
        stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        if (exiting) PlayerHolder.release()
        super.onDestroy()
    }
}
