package dev.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mytube.data.FeedPage
import dev.mytube.data.VideoItem
import dev.mytube.data.YouTubeAccount

/** Your YouTube watch history, loaded page by page while you scroll. */
class YouViewModel : ViewModel() {
    val history = FeedState(viewModelScope)
    private var loadedFor: Boolean? = null

    /** (Re)loads when you sign in, clears when you sign out. */
    fun sync(signedIn: Boolean) {
        if (signedIn == loadedFor) return
        loadedFor = signedIn
        history.load { if (signedIn) YouTubeAccount.historyFeed() else FeedPage(emptyList(), null) }
    }
}

@Composable
fun YouScreen(onOpen: (VideoItem) -> Unit, onSignIn: () -> Unit) {
    val vm: YouViewModel = viewModel()
    val signedIn = YouTubeAccount.signedIn
    LaunchedEffect(signedIn) { vm.sync(signedIn) }
    val listState = rememberLazyListState()
    LoadMoreWhenNearEnd(listState, vm.history)

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        item("header") {
            Text(
                "You",
                color = MT.Text,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
        }

        item("account") { AccountCard(onSignIn) }

        if (signedIn) {
            item("history-title") {
                Text(
                    "History",
                    color = MT.Text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
                )
            }
            val error = vm.history.error
            when {
                vm.history.items.isEmpty() && vm.history.loading -> items(4) { SkeletonCard() }
                vm.history.items.isEmpty() && error != null ->
                    item("history-error") { ErrorState(error.friendly(), onRetry = vm.history::retry) }
                vm.history.items.isEmpty() -> item("history-empty") {
                    Text(
                        "Videos you watch will show up here.",
                        color = MT.TextSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                else -> items(vm.history.items, key = { "h-" + it.url }) { v ->
                    VideoRow(
                        title = v.title,
                        subtitle = dotJoin(v.channelName, viewsText(v.viewCount, v.isLive)),
                        thumbnail = v.thumbnail,
                        onClick = { onOpen(v) },
                        url = v.url,
                    )
                }
            }
        }

        item("bottom-space") { Spacer(Modifier.height(16.dp)) }
    }
}

/** Sign in to YouTube (or out), with a plain note on what it means. */
@Composable
private fun AccountCard(onSignIn: () -> Unit) {
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MT.Surface)
            .padding(16.dp),
    ) {
        if (YouTubeAccount.signedIn) {
            val name = YouTubeAccount.accountName ?: "your YouTube account"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(null, 40, name = name)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Signed in", color = MT.TextSecondary, fontSize = 12.sp)
                    Text(name, color = MT.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Pill("Sign out", onClick = { confirmSignOut = true })
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Home and Subscriptions come from YouTube, without ads. Videos you watch here are " +
                    "added to your YouTube history, and Subscribe changes your YouTube subscriptions.",
                color = MT.TextSecondary,
                fontSize = 13.sp,
            )
        } else {
            Text("YouTube account", color = MT.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Sign in to get YouTube's own recommendations and subscriptions here. You sign in on " +
                    "Google's page; MyTube never sees your password. Using your account in an " +
                    "unofficial app is against YouTube's terms, so there's a small risk to the account.",
                color = MT.TextSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            Pill("Sign in to YouTube", onClick = onSignIn, background = MT.Text, textColor = MT.Background)
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = MT.Surface,
            title = { Text("Sign out of YouTube?", color = MT.Text) },
            text = {
                Text(
                    "MyTube goes back to its own recommendations. Your imported data stays.",
                    color = MT.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { YouTubeAccount.signOut(); confirmSignOut = false }) {
                    Text("Sign out", color = MT.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) { Text("Cancel", color = MT.Text) }
            },
        )
    }
}

