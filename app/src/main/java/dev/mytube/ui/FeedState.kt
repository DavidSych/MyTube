package dev.mytube.ui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.mytube.data.FeedPage
import dev.mytube.data.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** A scrolling list of videos that loads more pages as you reach the bottom. */
class FeedState(private val scope: CoroutineScope) {
    var items by mutableStateOf<List<VideoItem>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<Throwable?>(null); private set
    private var next: (suspend () -> FeedPage)? = null
    private var loader: (suspend () -> FeedPage)? = null
    private var job: Job? = null

    fun load(first: suspend () -> FeedPage) {
        loader = first
        job?.cancel()
        items = emptyList()
        next = null
        error = null
        loading = true
        job = scope.launch {
            try {
                val page = first()
                items = page.items
                next = page.next
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = e
            } finally {
                loading = false
            }
        }
    }

    fun retry() { loader?.let { load(it) } }

    /** Pull-to-refresh: keeps the current videos on screen until the new ones arrive. */
    var refreshing by mutableStateOf(false); private set

    fun refresh(first: suspend () -> FeedPage) {
        if (items.isEmpty()) { load(first); return }
        loader = first
        job?.cancel()
        refreshing = true
        job = scope.launch {
            try {
                val page = first()
                items = page.items
                next = page.next
                error = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                refreshing = false
            }
        }
    }

    fun loadMore() {
        if (next == null || loading) return
        loading = true
        job = scope.launch {
            try {
                // A page can come back empty (e.g. nothing new from those channels): keep going
                var tries = 0
                var added = 0
                while (added == 0 && tries < 5) {
                    val more = next ?: break
                    val page = more()
                    val before = items.size
                    items = (items + page.items).distinctBy { it.url }
                    added = items.size - before
                    next = page.next
                    tries++
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                next = null // stop retrying a broken page; pull-to-refresh comes later
            } finally {
                loading = false
            }
        }
    }
}

/** Renders a feed: skeletons first, then cards, then more as you scroll. */
fun LazyListScope.feedItems(feed: FeedState, onOpen: (VideoItem) -> Unit) {
    val error = feed.error
    when {
        feed.items.isEmpty() && feed.loading -> items(4) { SkeletonCard() }
        feed.items.isEmpty() && error != null ->
            item { ErrorState(error.friendly(), onRetry = feed::retry) }
        else -> {
            items(feed.items, key = { it.url }) { video -> VideoCard(video) { onOpen(video) } }
            if (feed.loading) item { SkeletonCard() }
        }
    }
}

@Composable
fun LoadMoreWhenNearEnd(state: LazyListState, feed: FeedState) {
    LaunchedEffect(state, feed) {
        snapshotFlow {
            val last = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= state.layoutInfo.totalItemsCount - 4
        }.distinctUntilChanged().collect { nearEnd -> if (nearEnd) feed.loadMore() }
    }
}
