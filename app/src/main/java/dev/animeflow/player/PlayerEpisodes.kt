package dev.animeflow.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.data.Episode
import dev.animeflow.ui.*

internal fun filterPlayerEpisodes(episodes: List<Episode>, query: String): List<Episode> {
    val term = query.trim()
    return if (term.isEmpty()) episodes else episodes.filter {
        it.number.toString().contains(term) || it.title.contains(term, ignoreCase = true)
    }
}

@Composable
internal fun PlayerEpisodes(
    title: String,
    current: Episode,
    episodes: List<Episode>,
    loading: Boolean,
    error: String?,
    positions: Map<Int, Long>,
    onSelect: (Episode) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val selectEpisode: (Episode) -> Unit = { focusManager.clearFocus(); onSelect(it) }
    val filtered = remember(episodes, query) { filterPlayerEpisodes(episodes, query) }
    // Two header items precede episodes. Do not reset the viewer's scroll position
    // during ordinary playback/progress changes.
    LazyColumn(modifier.imePadding(), state = listState,
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "title") {
            Column {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, lineHeight = 27.sp)
                if (current.title.isNotBlank() && current.title != title) {
                    Spacer(Modifier.height(6.dp))
                    Text(current.title, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Серии" + if (episodes.isNotEmpty()) " · ${episodes.size}" else "",
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (episodes.any { it.number == current.number }) TextButton(onClick = {
                        query = ""
                        listState.requestScrollToItem(2 + episodes.indexOfFirst { it.number == current.number })
                    }) { Text("К текущей") }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Сейчас смотрите серию ${current.number}", color = Accent, fontSize = 12.sp,
                        modifier = Modifier.weight(1f))
                    val previous = episodes.lastOrNull { it.number < current.number }
                    val next = episodes.firstOrNull { it.number > current.number }
                    PlayerIconButton(Icons.Default.SkipPrevious, "Предыдущая серия",
                        onClick = { previous?.let(selectEpisode) }, enabled = previous != null)
                    PlayerIconButton(Icons.Default.SkipNext, "Следующая серия",
                        onClick = { next?.let(selectEpisode) }, enabled = next != null)
                }
            }
        }
        item(key = "search") {
            OutlinedTextField(query, onValueChange = { query = it; listState.requestScrollToItem(1) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().testTag("player-episode-search"), shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Номер или название серии", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = ""; listState.requestScrollToItem(0) }) {
                    Icon(Icons.Default.Close, "Очистить поиск серий")
                } },
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = SurfaceOne,
                    focusedContainerColor = SurfaceOne, unfocusedBorderColor = SurfaceTwo,
                    focusedBorderColor = Accent))
        }
        if (loading) item(key = "loading") { PlayerLoadingIndicator("Получаем список серий…") }
        if (error != null) item(key = "error") {
            Column {
                Text(error, color = Muted, fontSize = 13.sp)
                TextButton(onClick = onRetry) { Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp)); Text("Повторить") }
            }
        }
        if (!loading && error == null && filtered.isEmpty()) item(key = "empty") {
            Text(if (query.isBlank()) "Источник пока не предоставил список серий." else "По этому запросу серий нет.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
        items(filtered, key = { "episode:${it.slug}" }) { episode ->
            val active = episode.number == current.number
            Surface(color = if (active) Accent.copy(alpha = .10f) else SurfaceOne,
                border = BorderStroke(1.dp, if (active) Accent.copy(alpha = .6f) else SurfaceTwo),
                shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().clickable(enabled = !active,
                    onClickLabel = "Смотреть серию ${episode.number}") { selectEpisode(episode) }
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (active) Accent.copy(alpha = .16f) else SurfaceTwo), contentAlignment = Alignment.Center) {
                        if (active) Icon(Icons.Default.PlayArrow, null, tint = Accent)
                        else Text(episode.number.toString(), color = Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Серия ${episode.number}", color = if (active) Accent else MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        if (episode.title.isNotBlank()) Text(episode.title, color = Muted, fontSize = 12.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val details = listOfNotNull(episode.durationMinutes?.takeIf { it > 0 }?.let { "$it мин" },
                            positions[episode.number]?.takeIf { it > 0 && !active }?.let { "Продолжить с ${playbackTime(it)}" })
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), color = Muted, fontSize = 11.sp)
                    }
                    if (active) Text("Сейчас", color = Accent, fontSize = 11.sp)
                    else Icon(Icons.Default.PlayArrow, "Смотреть серию ${episode.number}", tint = Muted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
