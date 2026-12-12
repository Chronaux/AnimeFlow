package dev.animeflow.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.animeflow.data.Anime
import dev.animeflow.data.EpisodeArt
import dev.animeflow.data.Episode
import dev.animeflow.data.consecutive
import dev.animeflow.ui.*

internal fun filterPlayerEpisodes(episodes: List<Episode>, query: String): List<Episode> {
    val term = query.trim()
    term.toIntOrNull()?.let { number -> return episodes.filter { it.number == number } }
    return if (term.isEmpty()) episodes else episodes.filter {
        it.number.toString().contains(term) || it.title.contains(term, ignoreCase = true)
    }
}

@Composable
internal fun PlayerEpisodes(
    title: String, current: Episode, episodes: List<Episode>, loading: Boolean, error: String?,
    progress: Map<Pair<Int, Int>, dev.animeflow.data.local.ProgressEntity>, onSelect: (Episode) -> Unit, onRetry: () -> Unit,
    modifier: Modifier = Modifier, synopsis: String = "", favorite: Boolean = false,
    onFavorite: (() -> Unit)? = null,
    autoNext: Boolean = true,
    onAutoNextChange: ((Boolean) -> Unit)? = null,
    anime: Anime? = null, blur: Boolean = false
) {
    val images = rememberEpisodeImages(anime?.id, episodes.isNotEmpty())
    var query by rememberSaveable(title) { mutableStateOf("") }
    var descriptionExpanded by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val select: (Episode) -> Unit = { focus.clearFocus(); onSelect(it) }
    val filtered = remember(episodes, query) { filterPlayerEpisodes(episodes, query) }
    val showEpisodeSearch = episodes.size > 8
    val currentIndex = remember(episodes, current.number) { episodes.indexOfFirst { it.number == current.number } }
    var positioned by rememberSaveable(title, current.number) { mutableStateOf(false) }
    LaunchedEffect(currentIndex, loading) {
        if (!positioned && currentIndex >= 0 && query.isEmpty() && !loading) {
            positioned = true
            if (currentIndex > 8 && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)
                listState.scrollToItem(currentIndex + if (showEpisodeSearch) 2 else 1)
        }
    }
    LazyColumn(modifier.imePadding(), state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "title") {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (current.title.isNotBlank() && current.title != title) Text(current.title,
                    color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onFavorite?.let { action ->
                        FlowChip(if (favorite) "Сохранено" else "В избранное", favorite, action,
                            if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder)
                    }
                    onAutoNextChange?.let { change ->
                        FlowChip("Автопереход", autoNext, { change(!autoNext) }, Icons.Default.SkipNext)
                    }
                }
                if (synopsis.isNotBlank()) {
                    TextButton(onClick = { descriptionExpanded = !descriptionExpanded }) {
                        Text(if (descriptionExpanded) "Скрыть описание" else "Описание", fontSize = 12.sp)
                        Icon(if (descriptionExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            null, Modifier.size(18.dp))
                    }
                }
                if (descriptionExpanded) Text(synopsis, color = Muted, fontSize = 13.sp, lineHeight = 20.sp,
                    modifier = Modifier.fillMaxWidth().background(SurfaceOne, RadiusMedium).padding(12.dp))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FlowTitle("Серии", Modifier.weight(1f), episodes.size.takeIf { it > 0 })
                    if (episodes.any { it.number == current.number }) TextButton(onClick = {
                        focus.clearFocus(); query = ""
                        scope.launch {
                            withFrameNanos { }
                            listState.animateScrollToItem((if (showEpisodeSearch) 2 else 1) + episodes.indexOfFirst { it.number == current.number })
                        }
                    }) { Text("К текущей", color = Accent, fontSize = 12.sp) }
                    val previous = episodes.lastOrNull { it.number == current.number - 1 }
                    val next = episodes.consecutive(current.number)
                    IconButton(onClick = { previous?.let(select) }, enabled = previous != null) {
                        Icon(Icons.Default.SkipPrevious, "Предыдущая серия")
                    }
                    IconButton(onClick = { next?.let(select) }, enabled = next != null) {
                        Icon(Icons.Default.SkipNext, "Следующая серия")
                    }
                }
            }
        }
        if (showEpisodeSearch) item(key = "search") {
            OutlinedTextField(query, onValueChange = { query = it; listState.requestScrollToItem(1) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().testTag("player-episode-search"), shape = RadiusMedium,
                placeholder = { Text("Номер или название серии", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = ""; listState.requestScrollToItem(0) }) {
                    Icon(Icons.Default.Close, "Очистить поиск серий")
                } }, colors = flowFieldColors())
        }
        if (loading && episodes.isEmpty()) item(key = "loading") { PlayerLoadingIndicator("Получаем список серий…") }
        if (error != null) item(key = "error") {
            Column { Text(error, color = Muted, fontSize = 13.sp)
                TextButton(onClick = onRetry) { Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp)); Text("Повторить") } }
        }
        if (!loading && error == null && filtered.isEmpty()) item(key = "empty") {
            Text(if (query.isBlank()) "Источник пока не предоставил список серий." else "По этому запросу серий нет.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        }
        itemsIndexed(filtered, key = { _, episode -> "episode:${episode.slug}" }) { _, episode ->
            val saved = anime?.let { progress[it.id to episode.number] }
            EpisodeRow(episode, episode.number == current.number, saved?.positionMs ?: 0L,
                select, saved?.completed == true, images[episode.number], anime, blur = blur)
        }
    }
}

@Composable
internal fun EpisodeRow(episode: Episode, active: Boolean, position: Long, onSelect: (Episode) -> Unit,
    completed: Boolean = false, preview: String? = null, anime: Anime? = null,
    blur: Boolean = false, onToggle: (() -> Unit)? = null) {
            Row(Modifier.fillMaxWidth().clip(RadiusMedium)
                .background(if (active) Selection else Color.Transparent)
                .clickable(enabled = !active, onClickLabel = "Смотреть серию ${episode.number}") { onSelect(episode) }
                .padding(vertical = 9.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RadiusSmall).background(SurfaceTwo)) {
                    if (blur && !completed && !active) {
                        if (android.os.Build.VERSION.SDK_INT >= 31) Box(Modifier.fillMaxSize().blur(14.dp)) {
                            EpisodeImage(episode, preview, anime, active)
                        }
                        Icon(Icons.Default.VisibilityOff, "Превью скрыто", Modifier.align(Alignment.Center))
                    } else EpisodeImage(episode, preview, anime, active)
                    val durationMs = episode.durationSeconds?.takeIf { it > 0 }?.times(1000L)
                        ?: episode.durationMinutes?.takeIf { it > 0 }?.times(60_000L)
                    if (!completed && position > 0 && durationMs != null) {
                        FlowProgress(position.toFloat() / durationMs,
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
                    }
                    Text(episode.durationSeconds?.takeIf { it > 0 }?.let { playbackTime(it * 1000L) }
                        ?: episode.durationMinutes?.takeIf { it > 0 }?.let { "$it:00" }
                        ?: "#${episode.number}",
                        color = Color.White, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(OnVideo, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Серия ${episode.number}", color = Ink, style = MaterialTheme.typography.titleSmall)
                    if (episode.title.isNotBlank()) Text(episode.title, color = Muted, fontSize = 12.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
                    if (active) Text("Сейчас", color = Accent, fontSize = 11.sp)
                    else if (completed) Text("Просмотрено", color = Accent, fontSize = 11.sp)
                    else position.takeIf { it > 0 }?.let {
                        Text("Продолжить с ${playbackTime(it)}", color = Muted, fontSize = 11.sp)
                    }
                }
                if (active) Icon(Icons.Default.Equalizer, null, tint = Accent, modifier = Modifier.size(18.dp))
                else if (onToggle != null) IconButton(onClick = onToggle) {
                    Icon(if (completed) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        if (completed) "Снять отметку" else "Отметить просмотренной", tint = if (completed) Accent else Muted)
                }
                else if (completed) Icon(Icons.Default.CheckCircle, "Просмотрено", tint = Accent, modifier = Modifier.size(18.dp))
            }
}

@Composable
internal fun rememberEpisodeImages(id: Int?, enabled: Boolean): Map<Int, String> = key(id) {
    produceState<Map<Int, String>>(emptyMap(), enabled) {
        if (enabled && id != null && id > 0) value = EpisodeArt.load(id) { value = it }
    }.value
}

@Composable
private fun BoxScope.EpisodeImage(episode: Episode, preview: String?, anime: Anime?, active: Boolean) {
    val urls = remember(episode.thumbnail, preview, anime?.banner, anime?.cover) {
        listOfNotNull(episode.thumbnail, preview, anime?.banner, anime?.cover).filter { it.isNotBlank() }.distinct()
    }
    var failed by remember(episode.slug, episode.thumbnail, anime?.id) { mutableStateOf(emptySet<String>()) }
    val url = urls.firstOrNull { it !in failed }
    if (url != null) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(), onError = { failed = failed + url })
    } else {
        FlowWaves(Modifier.fillMaxWidth().fillMaxHeight(.55f).align(Alignment.BottomCenter))
        Text("${episode.number}", color = if (active) Accent else Ink,
            fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.Center))
    }
}
