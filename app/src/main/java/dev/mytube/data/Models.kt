package dev.mytube.data

import dev.mytube.ui.relativeTime
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** One video in a feed, search results or the "up next" list. */
data class VideoItem(
    val url: String,
    val title: String,
    val thumbnail: String?,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatar: String?,
    val viewCount: Long,
    val uploaded: String?,
    /** Upload time in epoch ms, when known (used for ranking and "x days ago"). */
    val uploadedAt: Long?,
    val durationSeconds: Long,
    val isLive: Boolean,
    val isVerified: Boolean,
    val isShort: Boolean,
)

/** Everything the watch page shows under the player. */
data class VideoDetails(
    val url: String,
    val title: String,
    val channelName: String,
    val channelUrl: String?,
    val channelAvatar: String?,
    val subscriberCount: Long,
    val viewCount: Long,
    val likeCount: Long,
    val uploaded: String?,
    val descriptionHtml: String,
    val descriptionIsHtml: Boolean,
    val isLive: Boolean,
    val related: List<VideoItem>,
)

/** Picks the largest image, capped so phones don't download huge files. */
fun List<Image>.best(maxHeight: Int = 720): String? {
    if (isEmpty()) return null
    val known = filter { it.height > 0 }
    if (known.isEmpty()) return last().url
    return (known.filter { it.height <= maxHeight }.maxByOrNull { it.height }
        ?: known.minByOrNull { it.height })?.url
}

fun StreamInfoItem.toVideoItem(): VideoItem {
    val avatar = uploaderAvatars.best(maxHeight = 176)
    Library.rememberAvatar(uploaderUrl, avatar)
    val at = runCatching { uploadDate?.instant?.toEpochMilli() }.getOrNull()
    // Channel RSS feeds give an ISO timestamp instead of "3 days ago"
    val textual = textualUploadDate
    val uploaded = if (at != null && (textual == null || ISO_DATE.containsMatchIn(textual))) {
        relativeTime(at)
    } else {
        textual
    }
    return VideoItem(
        url = url,
        title = name,
        thumbnail = thumbnails.best(),
        channelName = uploaderName.orEmpty(),
        channelUrl = Ids.channelUrl(uploaderUrl),
        channelAvatar = avatar,
        viewCount = viewCount,
        uploaded = uploaded,
        uploadedAt = at,
        durationSeconds = duration,
        isLive = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM,
        isVerified = isUploaderVerified,
        // Search/up-next results flag Shorts; channel feeds link them as youtube.com/shorts/…
        isShort = isShortFormContent || url.contains("/shorts/"),
    )
}

private val ISO_DATE = Regex("""^\d{4}-\d{2}-\d{2}T""")
