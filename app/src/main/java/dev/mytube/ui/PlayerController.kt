package dev.mytube.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.net.toUri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.mytube.data.Ids
import dev.mytube.data.Library
import dev.mytube.data.Repository
import dev.mytube.data.VideoDetails
import dev.mytube.data.VideoItem
import dev.mytube.data.YouTubeAccount
import dev.mytube.data.toDetails
import dev.mytube.player.MediaSourceBuilder
import dev.mytube.player.PlayerHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface WatchState {
    data object Loading : WatchState
    data class Ready(val details: VideoDetails) : WatchState
    data class Failed(val error: Throwable) : WatchState
}

/** Where the watch page is: closed, filling the screen, or shrunk to the mini-player bar. */
enum class PanelState { Hidden, Expanded, Minimized }

/**
 * What the screens know about the app's one video player (current video, watch page state).
 * The player itself is shared with the background service, so it keeps playing outside the app.
 */
class PlayerController(app: Application) : AndroidViewModel(app) {
    val player: ExoPlayer = PlayerHolder.get(app)

    var panel by mutableStateOf(PanelState.Hidden); private set
    var state by mutableStateOf<WatchState>(WatchState.Loading); private set
    var playbackError by mutableStateOf<String?>(null); private set
    var isPlaying by mutableStateOf(false); private set

    /** What was tapped, shown in the mini-player while the full details load. */
    var preview by mutableStateOf<VideoItem?>(null); private set
    var currentUrl by mutableStateOf<String?>(null); private set
    private var loadJob: Job? = null

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            playbackError = "Playback stopped (${error.errorCodeName}). Tap to retry."
        }
        override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
    }

    init {
        player.addListener(listener)
        isPlaying = player.isPlaying
    }

    val title: String
        get() = (state as? WatchState.Ready)?.details?.title ?: preview?.title.orEmpty()
    val channelName: String
        get() = (state as? WatchState.Ready)?.details?.channelName ?: preview?.channelName.orEmpty()

    fun open(url: String, preview: VideoItem? = null) {
        panel = PanelState.Expanded
        if (url == currentUrl && state !is WatchState.Failed) return
        currentUrl = url
        this.preview = preview
        state = WatchState.Loading
        player.stop()
        player.clearMediaItems()
        load(resume = false)
    }

    /** Retry after an error, continuing from the same spot. */
    fun retry() = load(resume = true)

    private fun load(resume: Boolean) {
        val url = currentUrl ?: return
        playbackError = null
        if (state !is WatchState.Ready) state = WatchState.Loading
        if (resume) Repository.forget(url) // retrying: fetch fresh info instead of the kept copy
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val info = Repository.streamInfo(url)
                val details = info.toDetails()
                state = WatchState.Ready(details)
                Library.recordWatch(details.url, details.title, details.channelUrl, details.channelName)
                YouTubeAccount.markWatched(details.url) // into your YouTube history, when signed in
                Library.rememberAvatar(details.channelUrl, details.channelAvatar)
                val metadata = MediaMetadata.Builder()
                    .setTitle(details.title)
                    .setArtist(details.channelName)
                    .setArtworkUri(Ids.videoId(details.url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg".toUri() })
                    .build()
                val source = withContext(Dispatchers.Default) { MediaSourceBuilder.build(info, metadata) }
                val startAt = if (resume && player.mediaItemCount > 0) player.currentPosition else 0L
                player.setMediaSource(source, startAt)
                player.prepare()
                player.play()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (state is WatchState.Ready) playbackError = e.friendly()
                else state = WatchState.Failed(e)
            }
        }
    }

    fun expand() { if (panel != PanelState.Hidden) panel = PanelState.Expanded }

    fun minimize() { if (panel == PanelState.Expanded) panel = PanelState.Minimized }

    fun togglePlay() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun close() {
        panel = PanelState.Hidden
        loadJob?.cancel()
        player.stop()
        player.clearMediaItems()
        currentUrl = null
        preview = null
        state = WatchState.Loading
        playbackError = null
    }

    override fun onCleared() {
        // The player itself stays: the background service may still be using it
        player.removeListener(listener)
    }
}
