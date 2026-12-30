package dev.mytube.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.ConcurrentHashMap

/** A page of videos plus a way to load the next one (null when there is no more). */
class FeedPage(
    val items: List<VideoItem>,
    val next: (suspend () -> FeedPage)?,
)

/** Keeps only the videos [keep] accepts, on this page and every page after it. */
fun FeedPage.filterItems(keep: (VideoItem) -> Boolean): FeedPage {
    val more = next ?: return FeedPage(items.filter(keep), null)
    return FeedPage(items.filter(keep)) { more().filterItems(keep) }
}

/** Where a home-feed chip gets its videos from. */
sealed interface FeedSource {
    data class Kiosk(val id: String) : FeedSource
    data class Search(val query: String) : FeedSource
    data class Mix(val kioskIds: List<String>) : FeedSource
    /** Your YouTube home feed (signed in). */
    data object ForYou : FeedSource
}

object Repository {
    private val yt = ServiceList.YouTube

    /** Normal videos only: Shorts live in the Shorts tab. */
    suspend fun feed(source: FeedSource): FeedPage = when (source) {
        is FeedSource.Kiosk -> kiosk(source.id)
        is FeedSource.Search -> searchAll(source.query)
        is FeedSource.Mix -> mix(source.kioskIds)
        // Your YouTube home page (only offered when signed in)
        FeedSource.ForYou -> YouTubeAccount.homeFeed()
    }.filterItems { !it.isShort }

    /** Search results without Shorts ([shorts] = true: only Shorts). */
    suspend fun search(query: String, shorts: Boolean = false): FeedPage =
        searchAll(query).filterItems { it.isShort == shorts }

    private suspend fun searchAll(query: String): FeedPage = withContext(Dispatchers.IO) {
        val handler = yt.searchQHFactory.fromQuery(
            query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "",
        )
        val info = SearchInfo.getInfo(yt, handler)
        FeedPage(info.relatedItems.toVideos(), nextSearch(handler, info.nextPage))
    }

    private fun nextSearch(
        handler: org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler,
        page: Page?,
    ): (suspend () -> FeedPage)? {
        if (!Page.isValid(page)) return null
        return {
            withContext(Dispatchers.IO) {
                val more = SearchInfo.getMoreItems(yt, handler, page)
                FeedPage(more.items.toVideos(), nextSearch(handler, more.nextPage))
            }
        }
    }

    private suspend fun kiosk(id: String): FeedPage = withContext(Dispatchers.IO) {
        val extractor = yt.kioskList.getExtractorById(id, null)
        extractor.fetchPage()
        val info = KioskInfo.getInfo(extractor)
        FeedPage(info.relatedItems.map { it.toVideoItem() }, nextKiosk(info.url, info.nextPage))
    }

    private fun nextKiosk(url: String, page: Page?): (suspend () -> FeedPage)? {
        if (!Page.isValid(page)) return null
        return {
            withContext(Dispatchers.IO) {
                val more = KioskInfo.getMoreItems(yt, url, page)
                FeedPage(more.items.map { it.toVideoItem() }, nextKiosk(url, more.nextPage))
            }
        }
    }

    /** "All" chip: several trending lists woven together, like a home feed. */
    private suspend fun mix(ids: List<String>): FeedPage = coroutineScope {
        val pages = ids.map { id -> async { runCatching { kiosk(id) }.getOrNull() } }
            .awaitAll().filterNotNull()
        if (pages.isEmpty()) throw IllegalStateException("Couldn't load the home feed")
        val woven = buildList {
            val lists = pages.map { it.items }
            val longest = lists.maxOf { it.size }
            for (i in 0 until longest) lists.forEach { list -> list.getOrNull(i)?.let(::add) }
        }.distinctBy { it.url }
        FeedPage(woven, null)
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { yt.suggestionExtractor.suggestionList(query) }.getOrDefault(emptyList())
    }

    // ---- video info, shared and kept for a few minutes ----
    // A fetch started early (finger touching a video) is reused when the video opens.

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val KEEP_MS = 5 * 60 * 1000L // stream links stay valid for hours; this is plenty
    private val infos = ConcurrentHashMap<String, Pair<Long, Deferred<StreamInfo>>>()

    private fun key(url: String) = Ids.videoId(url) ?: url

    private fun <T> cached(
        map: ConcurrentHashMap<String, Pair<Long, Deferred<T>>>,
        url: String,
        fetch: () -> T,
    ): Deferred<T> {
        val k = key(url)
        val now = System.currentTimeMillis()
        map[k]?.let { (at, job) ->
            // isCancelled is also true for a fetch that failed: try again in that case
            if (now - at < KEEP_MS && !job.isCancelled) return job
        }
        return scope.async { fetch() }.also { map[k] = now to it }
    }

    /** Video info: details, up next and streams. */
    suspend fun streamInfo(url: String): StreamInfo = cached(infos, url) { StreamInfo.getInfo(yt, url) }.await()

    /** Start loading a video before it's opened (as soon as a finger rests on it). */
    fun prefetch(url: String) {
        cached(infos, url) { StreamInfo.getInfo(yt, url) }
    }

    /** Drop what's kept for a video, e.g. to retry with fresh links after a playback error. */
    fun forget(url: String) {
        infos.remove(key(url))
    }
}

fun StreamInfo.toDetails() = VideoDetails(
    url = url,
    title = name,
    channelName = uploaderName.orEmpty(),
    channelUrl = Ids.channelUrl(uploaderUrl),
    channelAvatar = uploaderAvatars.best(maxHeight = 176),
    subscriberCount = uploaderSubscriberCount,
    viewCount = viewCount,
    likeCount = likeCount,
    uploaded = textualUploadDate,
    descriptionHtml = description?.content.orEmpty(),
    descriptionIsHtml = description?.type == Description.HTML,
    isLive = streamType == StreamType.LIVE_STREAM || streamType == StreamType.AUDIO_LIVE_STREAM,
    related = relatedItems.toVideos().filterNot { it.isShort }, // Shorts live in the Shorts tab
)

internal fun List<InfoItem>.toVideos() =
    filterIsInstance<StreamInfoItem>().map { it.toVideoItem() }
