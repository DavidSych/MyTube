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
 * Builds a personal "For you" feed on the phone, from your subscriptions and history:
 * 1. Each channel gets a score: subscribed = +1, plus every video you watched from it
 *    (recent watches count more).
 * 2. New uploads from the top channels are ranked by channel score × freshness.
 * 3. Videos related to what you watched recently are mixed in, so new channels show up too.
 * Anything you've already watched is left out.
 */
object Recommender {
    private const val CHANNELS_PER_PAGE = 24
    private const val SEEDS_PER_PAGE = 3
    private const val CACHE_MS = 20 * 60 * 1000L
    private const val DAY_MS = 86_400_000.0

    private val yt = ServiceList.YouTube
    private val network = Semaphore(6) // be gentle: at most 6 requests at once
    private val uploadsCache = ConcurrentHashMap<String, Pair<Long, List<VideoItem>>>()
    private val relatedCache = ConcurrentHashMap<String, List<VideoItem>>()
    private val avatarLookups = ConcurrentHashMap.newKeySet<String>()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun invalidate() = uploadsCache.clear()

    // ---- For you ----

    suspend fun forYou(): FeedPage {
        val ranked = channelScores()
        val seeds = Library.history.distinctBy { it.videoUrl }.take(30)
        return page(ranked, seeds, 0)
    }

    private suspend fun page(
        ranked: List<Pair<String, Double>>,
        seeds: List<WatchEntry>,
        index: Int,
    ): FeedPage = coroutineScope {
        val channels = ranked.drop(index * CHANNELS_PER_PAGE).take(CHANNELS_PER_PAGE)
        val seedBatch = seeds.drop(index * SEEDS_PER_PAGE).take(SEEDS_PER_PAGE)
        if (channels.isEmpty() && seedBatch.isEmpty()) return@coroutineScope FeedPage(emptyList(), null)

        val top = ranked.firstOrNull()?.second ?: 1.0
        val uploadJobs = channels.map { (url, score) ->
            async { channelUploads(url).map { it to score / top } }
        }
        val relatedJobs = seedBatch.map { s -> async { relatedTo(s.videoUrl) } }

        val watched = Library.watchedIds()
        val now = System.currentTimeMillis()
        val perChannel = HashMap<String, Int>()
        val uploads = uploadJobs.awaitAll().flatten()
            .filter { (v, _) -> Ids.videoId(v.url) !in watched }
            .map { (v, affinity) ->
                val ageDays = v.uploadedAt?.let { (now - it) / DAY_MS } ?: 30.0
                v to (0.35 + affinity) * exp(-ageDays / 4.0)
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .filter { v -> // at most 2 per channel per page, for variety
                val key = v.channelUrl ?: v.channelName
                val n = perChannel.getOrDefault(key, 0)
                if (n < 2) { perChannel[key] = n + 1; true } else false
            }
            .take(30)

        val related = relatedJobs.awaitAll().flatten()
            .filter { Ids.videoId(it.url) !in watched }
            .distinctBy { it.url }

        fetchMissingAvatars(uploads)

        val more = ranked.size > (index + 1) * CHANNELS_PER_PAGE ||
            seeds.size > (index + 1) * SEEDS_PER_PAGE
        val next: (suspend () -> FeedPage)? =
            if (more) { { page(ranked, seeds, index + 1) } } else null
        FeedPage(interleave(uploads, related).distinctBy { it.url }, next)
    }

    /** Two uploads, then one related video, and so on. */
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

    // ---- Subscriptions tab ----

    /** Latest uploads of every subscription, newest first. Reports progress as it goes. */
    suspend fun subscriptionUploads(onProgress: (done: Int, total: Int, soFar: List<VideoItem>) -> Unit) {
        val scores = channelScores().toMap()
        val channels = Library.subscriptions.map { it.channelUrl }
            .sortedByDescending { scores[it] ?: 0.0 } // favourites first
        val collected = mutableListOf<VideoItem>()
        var done = 0
        coroutineScope {
            channels.map { url ->
                async {
                    val items = channelUploads(url)
                    synchronized(collected) {
                        collected += items
                        done++
                        onProgress(done, channels.size, collected.sortedByDescending { it.uploadedAt ?: 0L }.take(400))
                    }
                }
            }.awaitAll()
        }
        fetchMissingAvatars(collected.sortedByDescending { it.uploadedAt ?: 0L }.take(60))
    }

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

    private suspend fun relatedTo(videoUrl: String): List<VideoItem> {
        relatedCache[videoUrl]?.let { return it }
        val items = network.withPermit {
            runCatching { Repository.streamInfo(videoUrl).relatedItems.toVideos().take(8) }
                .getOrDefault(emptyList())
        }
        if (items.isNotEmpty()) relatedCache[videoUrl] = items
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
