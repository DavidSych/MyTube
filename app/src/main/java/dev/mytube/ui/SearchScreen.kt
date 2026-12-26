package dev.mytube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.mytube.data.Repository
import dev.mytube.data.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SearchViewModel : ViewModel() {
    val results = FeedState(viewModelScope)
    var suggestions by mutableStateOf<List<String>>(emptyList()); private set
    var submitted by mutableStateOf<String?>(null); private set
    private var suggestJob: Job? = null

    fun typed(text: String) {
        suggestJob?.cancel()
        if (text.isBlank()) { suggestions = emptyList(); return }
        suggestJob = viewModelScope.launch {
            delay(200) // wait for a pause in typing
            suggestions = Repository.suggestions(text)
        }
    }

    fun submit(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        submitted = q
        results.load { Repository.search(q) }
    }

    fun editAgain() { submitted = null }
}

@Composable
fun SearchScreen(onOpen: (VideoItem) -> Unit, onBack: () -> Unit) {
    val vm: SearchViewModel = viewModel()
    var field by remember { mutableStateOf(TextFieldValue(vm.submitted.orEmpty())) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val showingResults = vm.submitted != null

    LaunchedEffect(showingResults) { if (!showingResults) focus.requestFocus() }

    fun submit(q: String) {
        field = TextFieldValue(q, TextRange(q.length))
        focusManager.clearFocus()
        vm.submit(q)
    }

    Column(Modifier.fillMaxSize().background(MT.Background).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MT.Surface)
                    .clickable(enabled = showingResults) { vm.editAgain() }
                    .padding(start = 16.dp, end = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (field.text.isEmpty()) {
                    Text("Search MyTube", color = MT.TextSecondary, fontSize = 16.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = field,
                        onValueChange = {
                            field = it
                            vm.typed(it.text)
                            if (showingResults) vm.editAgain()
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = MT.Text, fontSize = 16.sp),
                        cursorBrush = SolidColor(MT.Text),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(field.text) }),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    if (field.text.isNotEmpty()) {
                        Icon(
                            Icons.Filled.Close,
                            "Clear",
                            tint = MT.Text,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    field = TextFieldValue("")
                                    vm.typed("")
                                    vm.editAgain()
                                }
                                .padding(6.dp),
                        )
                    }
                }
            }
        }

        if (showingResults) {
            val listState = rememberLazyListState()
            LoadMoreWhenNearEnd(listState, vm.results)
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                feedItems(vm.results, onOpen)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(vm.suggestions) { s ->
                    SuggestionRow(
                        text = s,
                        onPick = { submit(s) },
                        onFill = {
                            field = TextFieldValue("$s ", TextRange(s.length + 1))
                            vm.typed(s)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionRow(text: String, onPick: () -> Unit, onFill: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(start = 16.dp, end = 4.dp)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = MT.Text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(20.dp))
        Text(text, color = MT.Text, fontSize = 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(
            Icons.Outlined.NorthWest,
            "Fill in",
            tint = MT.Text,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onFill)
                .padding(11.dp),
        )
    }
}
