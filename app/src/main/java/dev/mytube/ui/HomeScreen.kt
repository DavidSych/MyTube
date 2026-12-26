package dev.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mytube.data.FeedSource
import dev.mytube.data.Library
import dev.mytube.data.Recommender
import dev.mytube.data.Repository
import dev.mytube.data.VideoItem

/** Home-feed topic chips. The first one is your personal feed once you've imported data. */
private val TopicChips: List<Pair<String, FeedSource>> = listOf(
    "Music" to FeedSource.Kiosk("trending_music"),
    "Gaming" to FeedSource.Kiosk("trending_gaming"),
    "Live" to FeedSource.Kiosk("live"),
    "Podcasts" to FeedSource.Kiosk("trending_podcasts_episodes"),
    "Trailers" to FeedSource.Kiosk("trending_movies_and_shows"),
    "News" to FeedSource.Search("news today"),
    "Tech" to FeedSource.Search("tech review"),
    "Science" to FeedSource.Search("science explained"),
    "Cooking" to FeedSource.Search("cooking recipes"),
    "Comedy" to FeedSource.Search("stand up comedy"),
)

private val TrendingMix = FeedSource.Mix(
    listOf("trending_music", "trending_gaming", "trending_movies_and_shows", "trending_podcasts_episodes"),
)

private fun chips(): List<Pair<String, FeedSource>> =
    listOf((if (Library.isEmpty) "All" else "For you") to (if (Library.isEmpty) TrendingMix else FeedSource.ForYou)) +
        TopicChips

class HomeViewModel : ViewModel() {
    val feed = FeedState(viewModelScope)
    var selected by mutableIntStateOf(-1); private set
    private var seenVersion = -1

    /** Called on screen start and whenever your library changes (e.g. after an import). */
    fun sync(libraryVersion: Int) {
        val changed = libraryVersion != seenVersion
        seenVersion = libraryVersion
        when {
            selected < 0 -> select(0)
            changed && selected == 0 -> { Recommender.invalidate(); load() }
        }
    }

    fun select(index: Int) {
        if (index == selected) return
        selected = index
        load()
    }

    fun refresh() {
        Recommender.invalidate()
        val source = chips()[selected].second
        feed.refresh { Repository.feed(source) }
    }

    private fun load() {
        val source = chips()[selected].second
        feed.load { Repository.feed(source) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (VideoItem) -> Unit, onSearch: () -> Unit, onImport: () -> Unit) {
    val vm: HomeViewModel = viewModel()
    val version = Library.version
    LaunchedEffect(version) { vm.sync(version) }
    val listState = rememberLazyListState()
    LoadMoreWhenNearEnd(listState, vm.feed)
    LaunchedEffect(vm.selected) { listState.scrollToItem(0) }

    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        MyTubeTopBar(onSearch)
        PullToRefreshBox(
            isRefreshing = vm.feed.refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item(key = "chips") {
                    Chips(chips().map { it.first }, vm.selected, vm::select)
                }
                if (Library.isEmpty && vm.selected == 0) {
                    item(key = "import") { ImportBanner(onImport) }
                }
                feedItems(vm.feed, onOpen)
            }
        }
    }
}

@Composable
private fun ImportBanner(onImport: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MT.Surface)
            .padding(16.dp),
    ) {
        Text("Make this feed yours", color = MT.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Import your YouTube subscriptions and watch history from Google Takeout. " +
                "It stays on this phone; your Google account is never used.",
            color = MT.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(12.dp))
        Pill("Import", onClick = onImport, background = MT.Text, textColor = MT.Background)
    }
}

/** Logo, cast, notifications and search, as on YouTube's main tabs. */
@Composable
fun MyTubeTopBar(onSearch: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MyTubeLogo()
        Spacer(Modifier.weight(1f))
        TopIcon(Icons.Outlined.Cast, "Cast") {}
        TopIcon(Icons.Outlined.NotificationsNone, "Notifications") {}
        TopIcon(Icons.Outlined.Search, "Search", onSearch)
    }
}

@Composable
fun TopIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, description, tint = MT.Text, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Chips(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(labels) { i, label ->
            val on = i == selected
            Text(
                label,
                color = if (on) MT.Background else MT.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) MT.Text else MT.Surface)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
