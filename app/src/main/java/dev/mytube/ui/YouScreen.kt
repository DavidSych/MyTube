package dev.mytube.ui

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mytube.data.Ids
import dev.mytube.data.Library
import dev.mytube.data.Recommender
import dev.mytube.data.TakeoutImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.NumberFormat

class YouViewModel(app: Application) : AndroidViewModel(app) {
    var importing by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importing = true
        message = null
        viewModelScope.launch {
            try {
                val result = TakeoutImporter.import(getApplication(), uris)
                if (result.isEmpty) {
                    message = "Didn't find subscriptions or watch history in that file. " +
                        "Pick the Takeout .zip, subscriptions.csv or watch-history.json/.html."
                } else {
                    val before = Library.subscriptions.size to Library.history.size
                    Library.importData(result.subscriptions, result.history)
                    Recommender.invalidate()
                    val newSubs = Library.subscriptions.size - before.first
                    val newVideos = Library.history.size - before.second
                    message = "Imported ${count(newSubs)} new subscriptions and ${count(newVideos)} watched videos."
                }
            } catch (e: Throwable) { // Throwable: also catches running out of memory
                if (e is CancellationException) throw e
                android.util.Log.e("YouViewModel", "Import failed", e)
                message = "Import failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                importing = false
            }
        }
    }
}

private fun count(n: Int) = NumberFormat.getIntegerInstance().format(n.coerceAtLeast(0))

@Composable
fun YouScreen(onOpenUrl: (String) -> Unit) {
    val vm: YouViewModel = viewModel()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.import(uris)
    }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var showSteps by rememberSaveable { mutableStateOf(Library.isEmpty) }
    val history = Library.history

    LazyColumn(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding()) {
        item("header") {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
                Text("You", color = MT.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${count(Library.subscriptions.size)} subscriptions · ${count(history.size)} watched videos · stored only on this phone",
                    color = MT.TextSecondary,
                    fontSize = 13.sp,
                )
            }
        }

        item("import") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MT.Surface)
                    .padding(16.dp),
            ) {
                Text("Import from YouTube", color = MT.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Brings in your subscriptions and watch history so your feed is about you. " +
                        "Importing again adds anything new.",
                    color = MT.TextSecondary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (vm.importing) {
                        CircularProgressIndicator(color = MT.Text, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("Importing…", color = MT.Text, fontSize = 14.sp)
                    } else {
                        Pill(
                            "Choose Takeout file",
                            onClick = { picker.launch(arrayOf("*/*")) },
                            background = MT.Text,
                            textColor = MT.Background,
                        )
                        Spacer(Modifier.width(8.dp))
                        Pill(if (showSteps) "Hide steps" else "How?", onClick = { showSteps = !showSteps })
                    }
                }
                vm.message?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = MT.Text, fontSize = 13.sp)
                }
                if (showSteps) {
                    Spacer(Modifier.height(12.dp))
                    TakeoutSteps()
                }
            }
        }

        item("history-title") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("History", color = MT.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (history.isNotEmpty() || Library.subscriptions.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text("Clear data", color = MT.TextSecondary)
                    }
                }
            }
        }

        if (history.isEmpty()) {
            item("history-empty") {
                Text(
                    "Videos you watch will show up here.",
                    color = MT.TextSecondary,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        items(history.take(200), key = { "h-" + it.videoUrl }) { e ->
            VideoRow(
                title = e.title,
                subtitle = dotJoin(e.channelName, e.watchedAt.takeIf { it > 0 }?.let { relativeTime(it) }),
                thumbnail = Ids.thumbnail(e.videoUrl),
                onClick = { onOpenUrl(e.videoUrl) },
            )
        }

        item("bottom-space") { Spacer(Modifier.height(16.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = MT.Surface,
            title = { Text("Clear your MyTube data?", color = MT.Text) },
            text = {
                Text(
                    "Choose what to remove from this phone. Your YouTube account isn't affected.",
                    color = MT.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { Library.clearAll(); confirmClear = false }) {
                    Text("Everything", color = MT.Red)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { Library.clearHistory(); confirmClear = false }) {
                        Text("History only", color = MT.Text)
                    }
                    TextButton(onClick = { confirmClear = false }) {
                        Text("Cancel", color = MT.Text)
                    }
                }
            },
        )
    }
}

@Composable
private fun TakeoutSteps() {
    val steps = listOf(
        "On any device, open takeout.google.com and sign in.",
        "Tap “Deselect all”, then tick “YouTube and YouTube Music”.",
        "Tap “All YouTube data included” and keep only “history” and “subscriptions”.",
        "Optional: under “Multiple formats”, set history to JSON (HTML works too).",
        "Create the export. Google emails you a link, usually within minutes.",
        "Download the .zip to this phone, then tap “Choose Takeout file” above and pick it.",
    )
    Column {
        steps.forEachIndexed { i, s ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text("${i + 1}.", color = MT.TextSecondary, fontSize = 13.sp, modifier = Modifier.width(20.dp))
                Text(s, color = MT.Text, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Takeout only downloads your data; MyTube never signs in to your account.",
            color = MT.TextSecondary,
            fontSize = 12.sp,
        )
    }
}
