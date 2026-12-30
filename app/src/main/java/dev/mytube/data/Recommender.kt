package dev.mytube.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.feed.FeedInfo
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp

/**
 * Picks for the Shorts tab, made on the phone: the newest Shorts from your channels, mixed with
 * popular Shorts. A channel's score: subscribed = +1, plus each video you watched from it in
 * MyTube (recent ones count more). Home and Subscriptions come from YouTube when you sign in.
 */
object Recommender {
    private const val CHANNELS_PER_PAGE = 24
    private const val CACHE_MS = 20 * 60 * 1000L
    private const val DAY_MS = 86_400_000.0

    private val yt = ServiceList.YouTube
    private val network = Semaphore(6) // be gentle: at most 6 requests at once
    private val uploadsCache = ConcurrentHashMap<String, Pair<Long, List<VideoItem>>>()
    private val avatarLookups = ConcurrentHashMap.newKeySet<String>()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun invalidate() = uploadsCache.clear()

    /** Two from the first list, then one from the second, and so on. */
    private fun interleave(a: List<VideoItem>, b: List<VideoItem>): List<VideoItem> = buildList {
        val ia = a.iterator()
        val ib = b.iterator()
        while (ia.hasNext() || ib.hasNext()) {
            repeat(2) { if (ia.hasNext()) add(ia.next()) }
            if (ib.hasNext()) add(ib.next())
        }
    }

    /** Channel URL → score, best first. */
    fun channelScores(): List<Pair<String, Double>> {
        val now = System.currentTimeMillis()
        val scores = HashMap<String, Double>()
        for (e in Library.history) {
            val ch = e.channelUrl ?: continue
            val ageDays = (now - e.watchedAt) / DAY_MS
            scores.merge(ch, exp(-ageDays / 90.0).coerceAtLeast(0.02), Double::plus)
        }
        for (s in Library.subscriptions) scores.merge(s.channelUrl, 1.0, Double::plus)
        return scores.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    // ---- Shorts tab ----

    /**
     * Shorts for the Shorts tab: the newest Shorts from your channels (same scores as above),
     * mixed with popular Shorts from search so there's always something to swipe.
     */
    suspend fun shorts(): FeedPage = shortsPage(channelScores(), 0, discovery = null)

    private suspend fun shortsPage(
        ranked: List<Pair<String, Double>>,
        index: Int,
        discovery: (suspend () -> FeedPage)?,
    ): FeedPage = coroutineScope {
        val channels = ranked.drop(index * CHANNELS_PER_PAGE).take(CHANNELS_PER_PAGE)
        val top = ranked.firstOrNull()?.second ?: 1.0
        val personalJobs = channels.map { (url, score) ->
            async { channelUploads(url).filter { it.isShort }.map { it to score / top } }
        }
        val discoveryJob = async {
            runCatching {
                if (index == 0) Repository.search(SHORTS_QUERY, shorts = true) else discovery?.invoke()
            }.getOrNull()
        }

        val watched = Library.watchedIds()
        val now = System.currentTimeMillis()
        val personal = personalJobs.awaitAll().flatten()
            .filter { (v, _) -> Ids.videoId(v.url) !in watched }
            .map { (v, affinity) ->
                val ageDays = v.uploadedAt?.let { (now - it) / DAY_MS } ?: 30.0
                v to (0.35 + affinity) * exp(-ageDays / 7.0)
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(30)
        val found = discoveryJob.await()
        val popular = found?.items.orEmpty().filter { Ids.videoId(it.url) !in watched }

        fetchMissingAvatars(personal)

        val moreChannels = ranked.size > (index + 1) * CHANNELS_PER_PAGE
        val nextDiscovery = found?.next
        val next: (suspend () -> FeedPage)? =
            if (moreChannels || nextDiscovery != null) {
                { shortsPage(ranked, index + 1, nextDiscovery) }
            } else {
                null
            }
        FeedPage(interleave(personal, popular).distinctBy { Ids.videoId(it.url) ?: it.url }, next)
    }

    private const val SHORTS_QUERY = "#shorts"

    // ---- network helpers ----

    /** A channel's ~15 newest uploads from its lightweight RSS feed (cached 20 min). */
    suspend fun channelUploads(channelUrl: String): List<VideoItem> {
        uploadsCache[channelUrl]?.let { (at, items) ->
            if (System.currentTimeMillis() - at < CACHE_MS) return items
        }
        val items = network.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    FeedInfo.getInfo(yt, channelUrl).relatedItems.map { it.toVideoItem() }
                }.getOrDefault(emptyList())
            }
        }
        uploadsCache[channelUrl] = System.currentTimeMillis() to items
        return items
    }

    /** RSS feeds don't include channel pictures, so look a few up in the background. */
    private fun fetchMissingAvatars(items: List<VideoItem>) {
        val missing = items.mapNotNull { it.channelUrl }
            .distinct()
            .filter { Library.avatar(it) == null && avatarLookups.add(it) }
            .take(12)
        for (url in missing) {
            background.launch {
                network.withPermit {
                    runCatching { ChannelInfo.getInfo(yt, url).avatars.best(maxHeight = 176) }
                        .getOrNull()
                        ?.let { Library.rememberAvatar(url, it) }
                }
            }
        }
    }
}
