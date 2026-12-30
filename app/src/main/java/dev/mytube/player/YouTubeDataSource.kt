package dev.mytube.player

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import dev.mytube.data.DownloaderImpl
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicLong

/**
 * Makes video requests look the way YouTube's servers expect, so playback isn't cut off
 * with HTTP 403 errors. Ported from NewPipe's YoutubeHttpDataSource:
 * - videoplayback requests are POSTs with a tiny body and a request counter (&rn=)
 * - streams from YouTube's visionOS client get that client's user agent
 * - web-client streams get the Origin/Referer headers a browser would send
 */
@OptIn(UnstableApi::class)
object YouTubeDataSource {
    private val POST_BODY = byteArrayOf(0x78, 0)
    private const val YOUTUBE = "https://www.youtube.com"
    private val requestNumber = AtomicLong(0)

    fun factory(): DataSource.Factory {
        // OkHttp (shared with MyTube's other requests) keeps connections open and lets the video
        // and audio streams share one HTTP/2 connection, instead of a new handshake for each
        val http = OkHttpDataSource.Factory(DownloaderImpl.instance.client)
            .setDefaultRequestProperties(mapOf("User-Agent" to DownloaderImpl.USER_AGENT))
        return ResolvingDataSource.Factory(http) { spec -> adapt(spec) }
    }

    private fun adapt(spec: DataSpec): DataSpec {
        if (spec.uri.path?.startsWith("/videoplayback") != true) return spec

        var url = spec.uri.toString()
        if (!url.contains("&rn=")) url += "&rn=" + requestNumber.getAndIncrement()

        val headers = HashMap(spec.httpRequestHeaders)
        headers["User-Agent"] = if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) {
            YoutubeParsingHelper.getVisionOsUserAgent(null)
        } else {
            DownloaderImpl.USER_AGENT
        }
        if (YoutubeParsingHelper.isWebStreamingUrl(url)) {
            headers["Origin"] = YOUTUBE
            headers["Referer"] = YOUTUBE
            headers["Sec-Fetch-Dest"] = "empty"
            headers["Sec-Fetch-Mode"] = "cors"
            headers["Sec-Fetch-Site"] = "cross-site"
        }
        headers["TE"] = "trailers"

        return spec.buildUpon()
            .setUri(url.toUri())
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_BODY)
            .setHttpRequestHeaders(headers)
            .build()
    }
}
