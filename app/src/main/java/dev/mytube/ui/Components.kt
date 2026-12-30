package dev.mytube.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.mytube.data.Library
import dev.mytube.data.Repository
import dev.mytube.data.VideoItem

/** App logo: an original red play-circle mark plus the "MyTube" wordmark. */
@Composable
fun MyTubeLogo(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(26.dp)) {
            drawCircle(MT.Red)
            val w = size.width
            val tri = Path().apply {
                moveTo(w * 0.40f, w * 0.30f)
                lineTo(w * 0.72f, w * 0.50f)
                lineTo(w * 0.40f, w * 0.70f)
                close()
            }
            drawPath(tri, Color.White)
        }
        Spacer(Modifier.width(4.dp))
        Text(
            "MyTube",
            color = MT.Text,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.8).sp,
        )
    }
}

/** Round channel picture; shows the channel's first letter until the picture is known. */
@Composable
fun Avatar(url: String?, size: Int, modifier: Modifier = Modifier, name: String = "") {
    Box(
        modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (url == null && name.isNotBlank()) letterColor(name) else MT.Surface),
        contentAlignment = Alignment.Center,
    ) {
        if (url == null) {
            name.firstOrNull { it.isLetterOrDigit() }?.let {
                Text(it.uppercase(), color = Color.White, fontSize = (size * 0.45f).sp, fontWeight = FontWeight.Medium)
            }
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val LetterColors = listOf(
    Color(0xFF5C6BC0), Color(0xFF26A69A), Color(0xFFEF6C00), Color(0xFF8D6E63),
    Color(0xFFAB47BC), Color(0xFF42A5F5), Color(0xFF7CB342), Color(0xFFEC407A),
)

private fun letterColor(name: String) = LetterColors[(name.hashCode() and 0x7fffffff) % LetterColors.size]

/** Channel picture for a video, falling back to pictures cached from earlier screens. */
fun VideoItem.avatarUrl(): String? = channelAvatar ?: Library.avatar(channelUrl)

/** Compact row: small thumbnail on the left (history, lists). */
@Composable
fun VideoRow(
    title: String,
    subtitle: String,
    thumbnail: String?,
    onClick: () -> Unit,
    url: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (url != null) Modifier.prefetchOnPress(url) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(
            Modifier
                .width(160.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(8.dp))
                .background(MT.Skeleton),
        ) {
            AsyncImage(
                model = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title.ifBlank { "Video no longer available" },
                color = MT.Text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = MT.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Starts loading a video as soon as a finger rests on it, before the tap is even finished.
 * Only when the finger stays still for a moment (or lifts quickly), so scrolling past videos
 * doesn't load each one.
 */
fun Modifier.prefetchOnPress(url: String): Modifier = pointerInput(url) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // true = finger moved (scrolling), false = lifted, null = still resting after 60 ms
        val outcome = withTimeoutOrNull(60) {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                if (!change.pressed) return@withTimeoutOrNull false
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    return@withTimeoutOrNull true
                }
            }
            @Suppress("UNREACHABLE_CODE") true
        }
        if (outcome != true) Repository.prefetch(url)
    }
}

/** Big home-feed card: full-width thumbnail, then avatar + title + meta line. */
@Composable
fun VideoCard(video: VideoItem, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .prefetchOnPress(video.url)
            .clickable(onClick = onClick)
            .padding(bottom = 20.dp),
    ) {
        Thumbnail(video, Modifier.fillMaxWidth())
        Row(Modifier.padding(start = 12.dp, top = 12.dp, end = 4.dp)) {
            Avatar(video.avatarUrl(), 36, name = video.channelName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    video.title,
                    color = MT.Text,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                ChannelMeta(video)
            }
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "More",
                tint = MT.Text,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(20.dp),
            )
        }
    }
}

@Composable
private fun ChannelMeta(video: VideoItem) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            dotJoin(
                video.channelName,
                viewsText(video.viewCount, video.isLive),
                if (video.isLive) null else video.uploaded,
            ),
            color = MT.TextSecondary,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (video.isVerified) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "Verified",
                tint = MT.TextSecondary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(12.dp),
            )
        }
    }
}

@Composable
fun Thumbnail(video: VideoItem, modifier: Modifier = Modifier, rounded: Boolean = false) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .then(if (rounded) Modifier.clip(RoundedCornerShape(8.dp)) else Modifier)
            .background(MT.Skeleton),
    ) {
        AsyncImage(
            model = video.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val badge = when {
            video.isLive -> "LIVE"
            else -> durationText(video.durationSeconds)
        }
        if (badge.isNotEmpty()) {
            Text(
                badge,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(
                        if (video.isLive) MT.Red else Color.Black.copy(alpha = 0.8f),
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

/** Grey pulsing placeholders shown while a feed loads. */
@Composable
fun SkeletonCard() {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "alpha",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(pulse)
            .padding(bottom = 20.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MT.Skeleton),
        )
        Row(Modifier.padding(12.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(MT.Skeleton))
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth(0.9f).height(14.dp).background(MT.Skeleton, RoundedCornerShape(4.dp)))
                Box(Modifier.fillMaxWidth(0.6f).height(12.dp).background(MT.Skeleton, RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, color = MT.TextSecondary, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        Pill("Retry", onClick = onRetry, background = MT.Text, textColor = MT.Background)
    }
}

@Composable
fun Pill(
    text: String,
    onClick: () -> Unit,
    background: Color = MT.Surface,
    textColor: Color = MT.Text,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        color = textColor,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Friendly message for the errors people actually hit. */
fun Throwable.friendly(): String = when (this) {
    is org.schabi.newpipe.extractor.exceptions.ReCaptchaException ->
        "YouTube is rate-limiting requests right now. Try again in a few minutes."
    is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException ->
        "YouTube wants to confirm you're not a bot. Try again later or on another network."
    is org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException ->
        "This video is age-restricted and can't be played without signing in."
    is org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException ->
        message ?: "This video isn't available."
    is java.io.IOException -> "No connection. Check your internet and try again."
    else -> message ?: "Something went wrong."
}

