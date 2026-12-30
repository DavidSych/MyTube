package dev.mytube.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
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
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, // keep filling up to the usual ~50 s
                    DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
                    1_000, // start once 1 s of video is in (default 2.5 s)
                    2_000, // after a stall, resume once 2 s is in (default 5 s)
                )
                .build(),
        )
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
