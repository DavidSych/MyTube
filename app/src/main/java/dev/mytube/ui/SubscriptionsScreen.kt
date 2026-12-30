package dev.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mytube.data.Library
import dev.mytube.data.VideoItem
import dev.mytube.data.YouTubeAccount
import dev.mytube.data.filterItems
import androidx.compose.foundation.lazy.rememberLazyListState

/** Signed in: YouTube's own subscriptions feed (Shorts left out). */
class YouTubeSubscriptionsViewModel : ViewModel() {
    val feed = FeedState(viewModelScope)
    private var started = false

    fun start() {
        if (started) return
        started = true
        feed.load { YouTubeAccount.subscriptionsFeed().filterItems { !it.isShort } }
    }

    fun refresh() = feed.refresh { YouTubeAccount.subscriptionsFeed().filterItems { !it.isShort } }
}

@Composable
fun SubscriptionsScreen(onOpen: (VideoItem) -> Unit, onSearch: () -> Unit, onSignIn: () -> Unit) {
    if (YouTubeAccount.signedIn) {
        YouTubeSubscriptions(onOpen, onSearch)
        return
    }
    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        MyTubeTopBar(onSearch)
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Your subscriptions", color = MT.Text, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Sign in to YouTube to see the newest videos from the channels you subscribe to.",
                color = MT.TextSecondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Pill("Sign in", onClick = onSignIn, background = MT.Text, textColor = MT.Background)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun YouTubeSubscriptions(onOpen: (VideoItem) -> Unit, onSearch: () -> Unit) {
    val vm: YouTubeSubscriptionsViewModel = viewModel()
    LaunchedEffect(Unit) { vm.start() }
    val listState = rememberLazyListState()
    LoadMoreWhenNearEnd(listState, vm.feed)

    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        MyTubeTopBar(onSearch)
        PullToRefreshBox(
            isRefreshing = vm.feed.refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                if (Library.subscriptions.isNotEmpty()) item("channels") { ChannelStrip() }
                feedItems(vm.feed, onOpen)
            }
        }
    }
}

/** Row of round channel pictures across the top, like YouTube's Subscriptions tab. */
@Composable
private fun ChannelStrip() {
    val channels = Library.subscriptions
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(channels, key = { it.channelUrl }) { ch ->
            Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(Library.avatar(ch.channelUrl), 56, name = ch.name)
                Spacer(Modifier.height(4.dp))
                Text(
                    ch.name,
                    color = MT.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
