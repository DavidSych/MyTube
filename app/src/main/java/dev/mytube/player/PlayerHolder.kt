package dev.mytube.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer

/**
 * The app's single video player, shared by the screens and the background [PlaybackService]
 * (which shows the media notification). Lives as long as the app process.
 */
object PlayerHolder {
    private var player: ExoPlayer? = null

    /** Called when the user removes the media notification: the app should close. */
    var onExitRequested: (() -> Unit)? = null

    fun get(context: Context): ExoPlayer = player ?: ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
        .build()
        .also { player = it }

    fun requestExit() {
        player?.stop()
        player?.clearMediaItems()
        onExitRequested?.invoke()
    }

    fun release() {
        player?.release()
        player = null
    }
}
