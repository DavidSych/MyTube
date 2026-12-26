package dev.mytube.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayInputStream

/**
 * Turns the streams YouTube offers into something the player can play.
 * YouTube serves picture and sound separately above 360p, so the best video-only stream and
 * the best audio stream are merged. Ads never appear because they aren't part of these streams.
 */
@OptIn(UnstableApi::class)
object MediaSourceBuilder {
    private const val TAG = "MediaSourceBuilder"
    private val dataSource by lazy { YouTubeDataSource.factory() }

    /** [metadata]: title, channel and picture shown in the media notification. */
    fun build(info: StreamInfo, metadata: MediaMetadata = MediaMetadata.EMPTY, maxHeight: Int = 1080): MediaSource {
        val item = { uri: String -> MediaItem.Builder().setUri(uri).setMediaMetadata(metadata).build() }
        val live = info.streamType == StreamType.LIVE_STREAM ||
            info.streamType == StreamType.AUDIO_LIVE_STREAM
        if (live && !info.hlsUrl.isNullOrEmpty()) {
            return HlsMediaSource.Factory(dataSource)
                .createMediaSource(item(info.hlsUrl))
        }

        val video = pickVideo(info.videoOnlyStreams, maxHeight)
        val audio = pickAudio(info.audioStreams)
        if (video != null && audio != null) {
            val v = sourceFor(video, info, item)
            val a = sourceFor(audio, info, item)
            if (v != null && a != null) return MergingMediaSource(true, v, a)
        }

        // Fallback: an old-style stream with sound and picture together (usually 360p)
        val muxed = info.videoStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            .maxByOrNull { it.height }
            ?: throw IllegalStateException("No playable stream found for this video")
        return progressive(muxed, item)
    }

    private fun pickVideo(streams: List<VideoStream>, maxHeight: Int): VideoStream? {
        val usable = streams.filter {
            it.itagItem != null && it.deliveryMethod in PLAYABLE && it.height > 0
        }
        val capped = usable.filter { it.height <= maxHeight }.ifEmpty { usable }
        return capped.sortedWith(
            compareByDescending<VideoStream> { it.height }
                .thenByDescending { it.fps }
                .thenByDescending { it.format == MediaFormat.MPEG_4 }, // widest hardware support
        ).firstOrNull()
    }

    private fun pickAudio(streams: List<AudioStream>): AudioStream? {
        val usable = streams.filter { it.itagItem != null && it.deliveryMethod in PLAYABLE }
        // Prefer the original language track over auto-dubbed ones
        val original = usable.filter {
            it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
        }.ifEmpty { usable }
        return original.sortedWith(
            compareByDescending<AudioStream> { it.format == MediaFormat.M4A }
                .thenByDescending { it.averageBitrate },
        ).firstOrNull()
    }

    /** Wraps a single YouTube stream in a generated DASH manifest, as NewPipe does. */
    private fun sourceFor(stream: Stream, info: StreamInfo, item: (String) -> MediaItem): MediaSource? = try {
        val manifest = when (stream.deliveryMethod) {
            DeliveryMethod.DASH -> YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(
                stream.content, stream.itagItem!!, info.duration,
            )
            else -> YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(
                stream.content, stream.itagItem!!, info.duration,
            )
        }
        val uri = stream.content.toUri()
        val parsed = DashManifestParser().parse(uri, ByteArrayInputStream(manifest.toByteArray()))
        DashMediaSource.Factory(dataSource)
            .createMediaSource(parsed, item(stream.content))
    } catch (e: Exception) {
        Log.w(TAG, "DASH manifest failed for itag ${stream.formatId}, using progressive", e)
        if (stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP) progressive(stream, item) else null
    }

    private fun progressive(stream: Stream, item: (String) -> MediaItem): MediaSource =
        ProgressiveMediaSource.Factory(dataSource)
            .createMediaSource(item(stream.content))

    private val PLAYABLE = setOf(DeliveryMethod.PROGRESSIVE_HTTP, DeliveryMethod.DASH)
}
