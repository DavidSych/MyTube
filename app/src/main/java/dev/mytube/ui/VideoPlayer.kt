package dev.mytube.ui

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/** The video surface plus YouTube-style controls drawn on top. */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    player: ExoPlayer,
    isLive: Boolean,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    controlsEnabled: Boolean = true,
    keepScreenOn: Boolean = true,
) {
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            update = {
                it.player = player
                it.keepScreenOn = keepScreenOn
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (controlsEnabled) PlayerOverlay(player, isLive, fullscreen, onToggleFullscreen)
    }
}

@Composable
private fun BoxScope.PlayerOverlay(
    player: ExoPlayer,
    isLive: Boolean,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var state by remember { mutableIntStateOf(player.playbackState) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(s: Int) { state = s }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0)
            buffered = player.bufferedPosition
            delay(250)
        }
    }

    // Controls fade out after 3 s of playback, like YouTube
    var visible by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    LaunchedEffect(visible, isPlaying, poke) {
        if (visible && isPlaying) { delay(3000); visible = false }
    }

    // Double-tap a side to skip 10 s
    var flashSide by remember { mutableIntStateOf(0) }
    var flashKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(flashKey) { if (flashKey > 0) { delay(650); flashSide = 0 } }

    fun seekBy(ms: Long) {
        val target = (player.currentPosition + ms).coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        player.seekTo(target)
        position = target
        poke++
    }

    fun doubleTap(forward: Boolean) {
        seekBy(if (forward) 10_000L else -10_000L)
        flashSide = if (forward) 1 else -1
        flashKey++
    }

    val buffering = state == Player.STATE_BUFFERING
    val ended = state == Player.STATE_ENDED
    val insets = if (fullscreen) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(player) {
                detectTapGestures(
                    onTap = { visible = !visible },
                    onDoubleTap = { offset -> doubleTap(offset.x > size.width / 2) },
                )
            },
    )

    if (flashSide != 0) SeekFlash(forward = flashSide > 0)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(250)),
        modifier = Modifier.matchParentSize(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { visible = false },
                        onDoubleTap = { offset -> doubleTap(offset.x > size.width / 2) },
                    )
                }
                .then(insets),
        ) {
            Row(
                Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(40.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(Icons.Filled.Replay10, "Back 10 seconds", 44) { seekBy(-10_000L) }
                if (buffering) {
                    Spacer(Modifier.size(60.dp))
                } else {
                    val icon = when {
                        ended -> Icons.Filled.Replay
                        isPlaying -> Icons.Filled.Pause
                        else -> Icons.Filled.PlayArrow
                    }
                    RoundButton(icon, "Play or pause", 60) {
                        when {
                            ended -> { player.seekTo(0); player.play() }
                            isPlaying -> player.pause()
                            else -> player.play()
                        }
                        poke++
                    }
                }
                RoundButton(Icons.Filled.Forward10, "Forward 10 seconds", 44) { seekBy(10_000L) }
            }

            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, bottom = if (fullscreen) 40.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isLive) {
                    Box(Modifier.size(8.dp).background(MT.Red, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                } else {
                    Text(timeText(position), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(" / ${timeText(duration)}", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Icon(
                    if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = "Fullscreen",
                    tint = Color.White,
                    modifier = Modifier
                        .size(40.dp)
                        .clickable(onClick = onToggleFullscreen)
                        .padding(8.dp),
                )
            }

            if (!isLive) {
                SeekBar(
                    position, buffered, duration, expanded = true,
                    onScrub = { poke++ },
                    onSeek = { player.seekTo(it); position = it; poke++ },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = if (fullscreen) 16.dp else 0.dp)
                        .padding(bottom = if (fullscreen) 20.dp else 0.dp),
                )
            }
        }
    }

    if (buffering) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
            modifier = Modifier.align(Alignment.Center).size(48.dp),
        )
    }

    // Thin red progress line when the controls are hidden (portrait only)
    if (!visible && !fullscreen && !isLive) {
        SeekBar(
            position, buffered, duration, expanded = false,
            onScrub = {}, onSeek = {},
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        )
    }
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, size: Int, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .background(Color.Black.copy(alpha = 0.35f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = Color.White, modifier = Modifier.size((size * 0.6f).dp))
    }
}

@Composable
private fun BoxScope.SeekFlash(forward: Boolean) {
    Box(
        Modifier
            .align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
            .fillMaxHeight()
            .fillMaxWidth(0.35f)
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                if (forward) Icons.Filled.Forward10 else Icons.Filled.Replay10,
                null,
                tint = Color.White,
                modifier = Modifier.size(32.dp),
            )
            Text("10 seconds", color = Color.White, fontSize = 12.sp)
        }
    }
}

/** YouTube's red seek bar: thin when idle, with a draggable dot when controls show. */
@Composable
private fun SeekBar(
    position: Long,
    buffered: Long,
    duration: Long,
    expanded: Boolean,
    onScrub: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val scrub by rememberUpdatedState(onScrub)
    val dur by rememberUpdatedState(duration)

    val fraction = dragFraction ?: if (duration > 0) position.toFloat() / duration else 0f
    val bufferedFraction = if (duration > 0) buffered.toFloat() / duration else 0f

    Canvas(
        modifier
            .height(if (expanded) 24.dp else 3.dp)
            .then(
                if (!expanded) Modifier else Modifier
                    .pointerInput(Unit) {
                        detectTapGestures { o -> if (dur > 0) seek((o.x / size.width * dur).toLong()) }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> dragFraction = (o.x / size.width).coerceIn(0f, 1f); scrub() },
                            onDragEnd = {
                                dragFraction?.let { if (dur > 0) seek((it * dur).toLong()) }
                                dragFraction = null
                            },
                            onDragCancel = { dragFraction = null },
                        ) { change, _ ->
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                            scrub()
                        }
                    },
            ),
    ) {
        val barH = if (dragFraction != null) 5.dp.toPx() else 3.dp.toPx()
        val y = if (expanded) size.height / 2 - barH / 2 else size.height - barH
        val r = CornerRadius(barH / 2)
        drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(0f, y), Size(size.width, barH), r)
        drawRoundRect(Color.White.copy(alpha = 0.5f), Offset(0f, y), Size(size.width * bufferedFraction.coerceIn(0f, 1f), barH), r)
        drawRoundRect(MT.Red, Offset(0f, y), Size(size.width * fraction.coerceIn(0f, 1f), barH), r)
        if (expanded) {
            val thumb = if (dragFraction != null) 9.dp.toPx() else 6.dp.toPx()
            drawCircle(MT.Red, thumb, Offset(size.width * fraction.coerceIn(0f, 1f), y + barH / 2))
        }
    }
}
