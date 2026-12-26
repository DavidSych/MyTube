package dev.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import dev.mytube.data.Recommender
import dev.mytube.data.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SubscriptionsViewModel : ViewModel() {
    var items by mutableStateOf<List<VideoItem>>(emptyList()); private set
    var done by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    var loading by mutableStateOf(false); private set
    private var loadedFor: List<String>? = null
    private var job: Job? = null

    /** Reloads when your subscription list changes. */
    fun sync() {
        val channels = Library.subscriptions.map { it.channelUrl }
        if (channels == loadedFor) return
        loadedFor = channels
        reload()
    }

    fun refresh() {
        Recommender.invalidate()
        reload()
    }

    private fun reload() {
        job?.cancel()
        loading = true
        done = 0
        total = Library.subscriptions.size
        job = viewModelScope.launch {
            try {
                Recommender.subscriptionUploads { d, t, soFar ->
                    viewModelScope.launch { done = d; total = t; items = soFar }
                }
            } finally {
                loading = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(onOpen: (VideoItem) -> Unit, onSearch: () -> Unit, onImport: () -> Unit) {
    val vm: SubscriptionsViewModel = viewModel()
    val subs = Library.subscriptions
    LaunchedEffect(subs) { vm.sync() }

    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        MyTubeTopBar(onSearch)
        if (subs.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("No subscriptions yet", color = MT.Text, fontSize = 18.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Tap Subscribe under any video, or import your subscriptions from Google Takeout.",
                    color = MT.TextSecondary,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Pill("Import", onClick = onImport, background = MT.Text, textColor = MT.Background)
            }
            return
        }

        PullToRefreshBox(
            isRefreshing = false,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                item("channels") { ChannelStrip() }
                if (vm.loading) {
                    item("progress") {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                            LinearProgressIndicator(
                                progress = { if (vm.total > 0) vm.done.toFloat() / vm.total else 0f },
                                color = MT.Red,
                                trackColor = MT.Surface,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "Checking ${vm.done} of ${vm.total} channels",
                                color = MT.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                            )
                        }
                    }
                }
                if (vm.items.isEmpty() && vm.loading) {
                    items(3) { SkeletonCard() }
                }
                items(vm.items, key = { "sub-" + it.url }) { v -> VideoCard(v) { onOpen(v) } }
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
