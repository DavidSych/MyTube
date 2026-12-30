package dev.mytube.ui

import android.app.Application
import android.content.Intent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import dev.mytube.data.Ids
import dev.mytube.data.Library
import dev.mytube.data.Recommender
import dev.mytube.data.Repository
import dev.mytube.data.VideoDetails
import dev.mytube.data.VideoItem
import dev.mytube.data.YouTubeAccount
import dev.mytube.data.toDetails
import dev.mytube.player.MediaSourceBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * The Shorts tab: its own feed and three small players, separate from the main one.
 *
 * Like YouTube, the Shorts next to the one you're watching (previous and next) are loaded in
 * the background and show their first frame while paused, so a swipe starts playing at once.
 * Page n always uses player n % 3, so the three neighbouring pages never share one.
 */
class ShortsViewModel(app: Application) : AndroidViewModel(app) {
    val feed = FeedState(viewModelScope)

    private inner class Slot(index: Int) {
        val player: ExoPlayer = ExoPlayer.Builder(getApplication<Application>())
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Start after 1 s of video (default 2.5 s); buffer up to 30 s ahead
                    .setBufferDurationsMs(10_000, 30_000, 1_000, 2_000)
                    .build(),
            )
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE // Shorts loop
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        url?.let { this@ShortsViewModel.framed = this@ShortsViewModel.framed + it }
                    }
                    override fun onIsPlayingChanged(playing: Boolean) {
                        // (this@ShortsViewModel: the screen's isPlaying, not the player's own)
                        if (current >= 0 && current % SLOTS == index) this@ShortsViewModel.isPlaying = playing
                    }
                })
            }
        var url: String? = null
        var job: Job? = null
    }

    private val slots = List(SLOTS) { Slot(it) }

    var current by mutableIntStateOf(-1); private set
    var isPlaying by mutableStateOf(false); private set
    /** Which Short each player holds (so a page only shows its player once it holds that Short). */
    var slotUrls by mutableStateOf(List<String?>(SLOTS) { null }); private set
    /** Shorts whose first frame is on screen (so the placeholder picture can go). */
    var framed by mutableStateOf<Set<String>>(emptySet()); private set
    var errors by mutableStateOf<Map<String, String>>(emptyMap()); private set
    var details by mutableStateOf<Map<String, VideoDetails>>(emptyMap()); private set

    private val infos = HashMap<String, Deferred<StreamInfo>>()
    private var started = false

    fun start() {
        if (started) return
        started = true
        feed.load { Recommender.shorts() }
    }

    fun playerFor(page: Int): ExoPlayer = slots[page % SLOTS].player

    val currentPlayer: ExoPlayer? get() = if (current >= 0) playerFor(current) else null

    /** Video info for a Short, fetched once and shared. */
    private fun info(url: String): Deferred<StreamInfo> =
        infos.getOrPut(url) { viewModelScope.async { Repository.streamInfo(url) } }

    /** Called when the pager settles on [index]: play it, prepare its neighbours. */
    fun show(index: Int) {
        val item = feed.items.getOrNull(index) ?: return
        val wasCurrent = current == index
        current = index
        for (i in index - 1..index + 1) prepare(i)

        slots.forEachIndexed { k, slot ->
            if (k == index % SLOTS) {
                // Coming back to a Short: start it from the beginning, like YouTube
                if (!wasCurrent && slot.player.currentPosition > 500) slot.player.seekTo(0)
                slot.player.playWhenReady = true
                isPlaying = slot.player.isPlaying
            } else {
                slot.player.pause()
            }
        }

        // Count it as watched once its info is in
        viewModelScope.launch {
            runCatching { info(item.url).await().toDetails() }.getOrNull()?.let { d ->
                Library.recordWatch(d.url, d.title, d.channelUrl, d.channelName)
                YouTubeAccount.markWatched(d.url)
                Library.rememberAvatar(d.channelUrl, d.channelAvatar)
            }
        }
        // And fetch the details of the one after the next
        feed.items.getOrNull(index + 2)?.let { info(it.url) }
    }

    /** Loads page [i]'s Short into its player, paused unless it's the current page. */
    private fun prepare(i: Int) {
        if (i < 0) return
        val item = feed.items.getOrNull(i) ?: return
        val k = i % SLOTS
        val slot = slots[k]
        if (slot.url == item.url && !errors.containsKey(item.url)) return

        slot.job?.cancel()
        slot.url = item.url
        slotUrls = slotUrls.toMutableList().also { it[k] = item.url }
        framed = framed - item.url
        errors = errors - item.url
        slot.player.stop()
        slot.player.clearMediaItems()

        slot.job = viewModelScope.launch {
            try {
                val info = info(item.url).await()
                val d = info.toDetails()
                details = details + (item.url to d)
                val metadata = MediaMetadata.Builder()
                    .setTitle(d.title)
                    .setArtist(d.channelName)
                    .setArtworkUri(item.thumbnail?.toUri())
                    .build()
                // Shorts are portrait: allow up to 1920 px tall (1080p portrait)
                val source = withContext(Dispatchers.Default) {
                    MediaSourceBuilder.build(info, metadata, maxHeight = 1920)
                }
                slot.player.setMediaSource(source)
                slot.player.playWhenReady = current == i
                slot.player.prepare() // starts buffering, and draws the first frame while paused
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                infos.remove(item.url)
                errors = errors + (item.url to e.friendly())
            }
        }
    }

    fun togglePlay() {
        val p = currentPlayer ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun pauseAll() = slots.forEach { it.player.pause() }

    fun resume() { currentPlayer?.play() }

    fun refresh() {
        Recommender.invalidate()
        current = -1
        slots.forEach { it.job?.cancel(); it.url = null; it.player.stop(); it.player.clearMediaItems() }
        slotUrls = List(SLOTS) { null }
        feed.load { Recommender.shorts() }
    }

    override fun onCleared() {
        slots.forEach { it.player.release() }
    }

    private companion object {
        const val SLOTS = 3
    }
}

@Composable
fun ShortsScreen(onEnter: () -> Unit) {
    val vm: ShortsViewModel = viewModel()
    LaunchedEffect(Unit) {
        onEnter() // pause the main player
        vm.start()
        vm.resume()
    }
    DisposableEffect(Unit) { onDispose { vm.pauseAll() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.pauseAll() }

    val items = vm.feed.items
    val loadError = vm.feed.error
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            items.isEmpty() && vm.feed.loading -> CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
            items.isEmpty() && loadError != null -> ErrorState(
                loadError.friendly(),
                onRetry = vm::refresh,
                modifier = Modifier.align(Alignment.Center),
            )
            items.isEmpty() -> ErrorState(
                "No Shorts right now.",
                onRetry = vm::refresh,
                modifier = Modifier.align(Alignment.Center),
            )
            else -> {
                val pager = rememberPagerState { vm.feed.items.size }
                LaunchedEffect(pager) {
                    snapshotFlow { pager.settledPage }.collect { page ->
                        vm.show(page)
                        if (page >= vm.feed.items.size - 3) vm.feed.loadMore()
                    }
                }
                VerticalPager(
                    state = pager,
                    key = { vm.feed.items.getOrNull(it)?.url ?: it },
                    beyondViewportPageCount = 1, // keep the neighbours (and their players) ready
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val item = vm.feed.items.getOrNull(page)
                    if (item != null) ShortPage(vm, item, page, isCurrent = page == vm.current)
                }
            }
        }
        Text(
            "Shorts",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 16.dp, top = 8.dp),
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ShortPage(vm: ShortsViewModel, item: VideoItem, page: Int, isCurrent: Boolean) {
    val context = LocalContext.current
    val details = vm.details[item.url]
    // This page's player holds this Short (neighbours are loaded too, paused on their first frame)
    val loaded = vm.slotUrls[page % 3] == item.url
    val framed = loaded && item.url in vm.framed
    val error = vm.errors[item.url]

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(isCurrent) { detectTapGestures(onTap = { if (isCurrent) vm.togglePlay() }) },
    ) {
        // Picture shown until the video's first frame is ready
        if (!framed) {
            AsyncImage(
                model = item.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (loaded) {
            val player = vm.playerFor(page)
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        this.player = player
                    }
                },
                update = {
                    it.player = player
                    it.keepScreenOn = isCurrent
                },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isCurrent) {
            when {
                error != null -> Text(
                    error,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                !framed -> CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
                !vm.isPlaying -> Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "Paused",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.Center).size(72.dp),
                )
            }
        }

        // Shade at the bottom so the text stays readable
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(220.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))),
        )

        // Channel, Subscribe and title, bottom left
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.8f)
                .padding(start = 12.dp, bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(item.avatarUrl() ?: details?.channelAvatar, 32, name = item.channelName)
                Spacer(Modifier.width(8.dp))
                Text(
                    item.channelName,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                val subscribed = Library.isSubscribed(item.channelUrl)
                Pill(
                    if (subscribed) "Subscribed" else "Subscribe",
                    onClick = { Library.toggleSubscription(item.channelUrl, item.channelName) },
                    background = if (subscribed) Color.White.copy(alpha = 0.2f) else Color.White,
                    textColor = if (subscribed) Color.White else Color.Black,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                item.title,
                color = Color.White,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Likes and Share, bottom right
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            SideAction(
                Icons.Filled.ThumbUp,
                details?.likeCount?.takeIf { it >= 0 }?.let { compactCount(it) } ?: "Like",
            ) {}
            SideAction(Icons.Outlined.Share, "Share") {
                val link = "https://www.youtube.com/shorts/" + (Ids.videoId(item.url) ?: "")
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                context.startActivity(Intent.createChooser(send, null))
            }
        }

        if (isCurrent) ShortProgress(vm.playerFor(page), Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun SideAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(48.dp)
                .background(Color.Black.copy(alpha = 0.3f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

/** Thin progress line along the bottom edge. */
@Composable
private fun ShortProgress(player: ExoPlayer, modifier: Modifier = Modifier) {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player) {
        while (true) {
            val d = player.duration
            progress = if (d > 0) (player.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(100)
        }
    }
    Box(modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White))
    }
}
