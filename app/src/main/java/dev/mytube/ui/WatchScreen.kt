package dev.mytube.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.exoplayer.ExoPlayer
import dev.mytube.data.Library
import dev.mytube.data.VideoDetails
import dev.mytube.data.VideoItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The watch page, drawn above every screen. Swipe the video down and it shrinks into a small
 * floating video that keeps playing while you browse: drag it anywhere (it snaps to the nearest
 * side), tap it to open the full page again, or drag it onto the ✕ at the bottom to close it.
 *
 * [bottomBarHeight] is the height of the tab bar under it (0 on screens without one).
 * [inPip]: the app is shrunk into Android's picture-in-picture window, so show only the video.
 */
@Composable
fun WatchPanel(
    controller: PlayerController,
    bottomBarHeight: Dp,
    inPip: Boolean,
    onOpen: (VideoItem) -> Unit,
) {
    if (controller.panel == PanelState.Hidden) return

    val details = (controller.state as? WatchState.Ready)?.details
    val isLive = details?.isLive == true

    if (inPip) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VideoPlayer(
                controller.player, isLive, fullscreen = true, onToggleFullscreen = {},
                controlsEnabled = false, keepScreenOn = controller.isPlaying,
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    val activity = LocalActivity.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val scope = rememberCoroutineScope()
    val expanded = controller.panel == PanelState.Expanded
    val fullscreen = landscape && expanded

    // 0 = full watch page, 1 = floating mini video
    val fraction = remember { Animatable(1f) }
    LaunchedEffect(controller.panel) {
        val target = if (controller.panel == PanelState.Expanded) 0f else 1f
        fraction.animateTo(target, tween(durationMillis = 260, easing = FastOutSlowInEasing))
    }

    // Fullscreen = landscape with the status and navigation bars hidden
    LaunchedEffect(fullscreen) {
        val window = activity?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    LaunchedEffect(expanded) {
        if (!expanded) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.let {
                WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun toggleFullscreen() {
        val a = activity ?: return
        if (landscape) {
            a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            // Hand rotation back to the phone shortly after, so turning it sideways works again
            scope.launch { delay(2500); a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        } else {
            a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    // Back on the watch page shrinks it to the mini video, like YouTube
    BackHandler(enabled = expanded) { if (landscape) toggleFullscreen() else controller.minimize() }

    if (fullscreen) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VideoPlayer(
                controller.player, isLive, fullscreen = true, onToggleFullscreen = ::toggleFullscreen,
                keepScreenOn = controller.isPlaying, modifier = Modifier.fillMaxSize(),
            )
            PlaybackError(controller.playbackError, controller::retry)
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

        // Floating video: a bit under half the screen wide, kept inside the screen
        val screenWidth = maxWidth // read here: touch handlers below can't use maxWidth directly
        val floatW = maxWidth * 0.46f
        val floatH = floatW * 9f / 16f
        val margin = 12.dp
        val minX = margin
        val maxX = maxWidth - floatW - margin
        val minY = statusTop + margin
        val maxY = (maxHeight - bottomBarHeight - navBottom - floatH - margin).coerceAtLeast(minY)

        // Where it floats (in dp); starts bottom-right, above the tabs
        val pos = remember { Animatable(Offset(maxX.value, maxY.value), Offset.VectorConverter) }
        var dragging by remember { mutableStateOf(false) }
        var overClose by remember { mutableStateOf(false) }
        val fx = pos.value.x.dp.coerceIn(minX, maxX)
        // While dragging it may go lower, down to the ✕ target
        val fy = pos.value.y.dp.coerceIn(minY, if (dragging) maxY + floatH else maxY)

        // ✕ target shown while dragging
        val closeSize = 56.dp
        val closeCenter = Offset(
            maxWidth.value / 2f,
            (maxHeight - bottomBarHeight - navBottom - 48.dp).value,
        )

        val f = fraction.value
        val left = lerp(0.dp, fx, f)
        val top = lerp(0.dp, fy, f)
        val width = lerp(maxWidth, floatW, f)
        val height = lerp(maxHeight, floatH, f)
        val topPad = lerp(statusTop, 0.dp, f)
        val playerHeight = lerp(maxWidth * 9f / 16f, floatH, f)
        val corner = lerp(0.dp, 12.dp, f)
        val showControls = f < 0.02f

        // Full page: one swipe down shrinks it straight away
        var handled by remember { mutableStateOf(false) }
        val swipe = rememberDraggableState { delta ->
            if (!handled && delta > 0f && controller.panel == PanelState.Expanded) {
                handled = true
                controller.minimize()
            }
        }

        if (dragging) {
            Box(
                Modifier
                    .offset(closeCenter.x.dp - closeSize / 2, closeCenter.y.dp - closeSize / 2)
                    .size(closeSize)
                    .graphicsLayer { scaleX = if (overClose) 1.25f else 1f; scaleY = scaleX }
                    .background(if (overClose) MT.Red else Color.Black.copy(alpha = 0.7f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        Column(
            Modifier
                .offset(left, top)
                .size(width, height)
                .shadow(if (f > 0.5f) 8.dp else 0.dp, RoundedCornerShape(corner))
                .clip(RoundedCornerShape(corner))
                .background(lerp(MT.Background, Color.Black, f))
                // Swallow touches so they don't reach the screen underneath
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
        ) {
            Box(Modifier.fillMaxWidth().height(topPad).background(Color.Black))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(playerHeight)
                    .draggable(swipe, Orientation.Vertical, enabled = expanded, onDragStarted = { handled = false }),
            ) {
                VideoPlayer(
                    controller.player, isLive, fullscreen = false,
                    onToggleFullscreen = ::toggleFullscreen,
                    controlsEnabled = showControls,
                    keepScreenOn = controller.isPlaying,
                    modifier = Modifier.fillMaxSize(),
                )
                if (showControls) PlaybackError(controller.playbackError, controller::retry)

                if (!expanded) {
                    // Layer over the small video (the video view would otherwise eat touches):
                    // tap to open, drag to move, drop on ✕ to close
                    Box(
                        Modifier
                            .matchParentSize()
                            .pointerInput(Unit) { detectTapGestures(onTap = { controller.expand() }) }
                            .pointerInput(maxX, maxY) {
                                detectDragGestures(
                                    onDragStart = { dragging = true },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val d = with(density) { Offset(amount.x.toDp().value, amount.y.toDp().value) }
                                        val next = Offset(
                                            (pos.value.x + d.x).coerceIn(minX.value, maxX.value),
                                            (pos.value.y + d.y).coerceIn(minY.value, maxY.value + floatH.value),
                                        )
                                        scope.launch { pos.snapTo(next) }
                                        val center = next + Offset(floatW.value / 2, floatH.value / 2)
                                        overClose = (center - closeCenter).getDistance() < 72f
                                    },
                                    onDragEnd = {
                                        dragging = false
                                        if (overClose) {
                                            overClose = false
                                            controller.close()
                                        } else {
                                            // Snap to the nearer side, like YouTube
                                            val midX = pos.value.x + floatW.value / 2
                                            val x = if (midX < screenWidth.value / 2) minX.value else maxX.value
                                            val y = pos.value.y.coerceIn(minY.value, maxY.value)
                                            scope.launch { pos.animateTo(Offset(x, y), tween(220)) }
                                        }
                                    },
                                    onDragCancel = { dragging = false; overClose = false },
                                )
                            },
                    )
                    MiniProgress(controller.player, Modifier.align(Alignment.BottomStart))
                }
            }

            if (f < 0.98f) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .graphicsLayer { alpha = (1f - f * 2.5f).coerceIn(0f, 1f) },
                ) {
                    when (val s = controller.state) {
                        WatchState.Loading -> LazyColumn { items(3) { SkeletonCard() } }
                        is WatchState.Failed -> ErrorState(s.error.friendly(), onRetry = controller::retry)
                        is WatchState.Ready -> WatchDetails(s.details, onOpen)
                    }
                }
            }
        }
    }
}

/** Thin red progress line along the bottom of the floating video. */
@Composable
private fun MiniProgress(player: ExoPlayer, modifier: Modifier = Modifier) {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player) {
        while (true) {
            val d = player.duration
            progress = if (d > 0) (player.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(500)
        }
    }
    Box(modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(MT.Red))
    }
}

@Composable
private fun PlaybackError(message: String?, onRetry: () -> Unit) {
    if (message == null) return
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(Color.Black.copy(alpha = 0.85f))
            .clickable(onClick = onRetry)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(message, color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun WatchDetails(d: VideoDetails, onOpen: (VideoItem) -> Unit) {
    var expanded by rememberSaveable(d.url) { mutableStateOf(false) }
    val context = LocalContext.current

    LazyColumn(Modifier.fillMaxSize()) {
        item("title") {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                Text(
                    d.title,
                    color = MT.Text,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    dotJoin(viewsText(d.viewCount, d.isLive), if (d.isLive) null else d.uploaded) + "  ...more",
                    color = MT.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { expanded = true },
                )
            }
        }

        item("channel") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(d.channelAvatar ?: Library.avatar(d.channelUrl), 36, name = d.channelName)
                Spacer(Modifier.width(12.dp))
                Text(d.channelName, color = MT.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (d.subscriberCount >= 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(compactCount(d.subscriberCount), color = MT.TextSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                if (Library.isSubscribed(d.channelUrl)) {
                    Pill("Subscribed", onClick = { Library.toggleSubscription(d.channelUrl, d.channelName) })
                } else {
                    Pill(
                        "Subscribe",
                        onClick = { Library.toggleSubscription(d.channelUrl, d.channelName) },
                        background = MT.Text,
                        textColor = MT.Background,
                    )
                }
            }
        }

        item("actions") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { LikePill(d.likeCount) }
                item {
                    ActionPill(Icons.Outlined.Share, "Share") {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d.url)
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }
                item { ActionPill(Icons.AutoMirrored.Outlined.PlaylistAdd, "Save") {} }
            }
        }

        item("description") {
            Description(d, expanded) { expanded = !expanded }
        }

        items(d.related, key = { "rel-" + it.url }) { v -> VideoCard(v) { onOpen(v) } }
    }
}

@Composable
private fun LikePill(likes: Long) {
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(MT.Surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.clickable {}.padding(start = 12.dp, end = 12.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ThumbUp, "Like", tint = MT.Text, modifier = Modifier.size(20.dp))
            if (likes >= 0) {
                Spacer(Modifier.width(6.dp))
                Text(compactCount(likes), color = MT.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        Box(Modifier.width(1.dp).height(24.dp).background(MT.SurfaceHigh))
        Box(Modifier.clickable {}.padding(horizontal = 14.dp).height(36.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.ThumbDown, "Dislike", tint = MT.Text, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ActionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(MT.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = MT.Text, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = MT.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Description(d: VideoDetails, expanded: Boolean, onToggle: () -> Unit) {
    val text = if (d.descriptionIsHtml) {
        AnnotatedString.fromHtml(
            d.descriptionHtml,
            linkStyles = TextLinkStyles(style = SpanStyle(color = Color(0xFF3EA6FF))),
        )
    } else {
        AnnotatedString(d.descriptionHtml)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MT.Surface)
            .clickable(onClick = onToggle)
            .padding(12.dp)
            .animateContentSize(),
    ) {
        Text(
            dotJoin(viewsText(d.viewCount, d.isLive), d.uploaded),
            color = MT.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (text.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text,
                color = MT.Text,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            if (expanded) "Show less" else "...more",
            color = MT.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
