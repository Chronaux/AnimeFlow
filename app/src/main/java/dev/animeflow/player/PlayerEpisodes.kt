package dev.animeflow.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.animeflow.data.Anime
import dev.animeflow.data.Episode
import dev.animeflow.data.EpisodeArt
import dev.animeflow.data.EpisodeMetadata
import dev.animeflow.data.consecutive
import dev.animeflow.data.displayTitle
import dev.animeflow.ui.*
import kotlinx.coroutines.launch

internal fun filterPlayerEpisodes(episodes: List<Episode>, query: String,
    metadata: Map<Int, EpisodeMetadata> = emptyMap()): List<Episode> {
    val term = query.trim()
    term.toIntOrNull()?.let { number -> return episodes.filter { it.number == number } }
    return if (term.isEmpty()) episodes else episodes.filter {
        it.displayTitle(metadata[it.number]).contains(term, ignoreCase = true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerEpisodes(
    title: String, current: Episode, episodes: List<Episode>, loading: Boolean, error: String?,
    progress: Map<Pair<Int, Int>, dev.animeflow.data.local.ProgressEntity>, onSelect: (Episode) -> Unit, onRetry: () -> Unit,
    modifier: Modifier = Modifier, synopsis: String = "", favorite: Boolean = false,
    onFavorite: (() -> Unit)? = null, anime: Anime? = null, blur: Boolean = false,
    inSheet: Boolean = false
) {
    val metadata = rememberEpisodeMetadata(anime, episodes.isNotEmpty())
    var query by rememberSaveable(title) { mutableStateOf("") }
    var searching by rememberSaveable(title) { mutableStateOf(false) }
    var description by rememberSaveable(title) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val filtered = remember(episodes, query, metadata) { filterPlayerEpisodes(episodes, query, metadata) }
    val currentIndex = remember(episodes, current.number) { episodes.indexOfFirst { it.number == current.number } }
    val offset = if (error == null) 0 else 1
    val closeSearch = {
        focus.clearFocus()
        query = ""
        searching = false
        listState.requestScrollToItem((currentIndex + offset).coerceAtLeast(0))
    }
    val select: (Episode) -> Unit = {
        if (searching) closeSearch()
        onSelect(it)
    }
    BackHandler(enabled = searching, onBack = closeSearch)
    LaunchedEffect(current.number, currentIndex >= 0, searching) {
        if (!searching && currentIndex >= 0) {
            val index = currentIndex + offset
            val layout = listState.layoutInfo
            if (layout.visibleItemsInfo.none { it.index == index && it.offset >= 0 &&
                    it.offset + it.size <= layout.viewportEndOffset }) {
                listState.scrollToItem(index)
            }
        }
    }

    Column(modifier.imePadding().padding(horizontal = 10.dp)) {
        if (searching) {
            OutlinedTextField(query, onValueChange = { query = it; listState.requestScrollToItem(0) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).focusRequester(requester)
                    .testTag("player-episode-search"), shape = RadiusMedium,
                placeholder = { Text("Номер или название серии", fontSize = 13.sp, maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { IconButton(onClick = closeSearch) {
                    Icon(Icons.Default.Close, "Закрыть поиск серий")
                } }, colors = flowFieldColors())
            LaunchedEffect(Unit) { requester.requestFocus() }
        } else {
            if (!inSheet) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clip(RadiusSmall)
                        .clickable(enabled = synopsis.isNotBlank(), onClickLabel = "Описание") { description = true }
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(title, style = MaterialTheme.typography.titleMedium, color = Ink,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val name = current.displayTitle(metadata[current.number])
                            Text(if (name.isBlank()) "Серия ${current.number}" else "${current.number} · $name",
                                color = Muted, fontSize = 12.sp, lineHeight = 17.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (synopsis.isNotBlank()) Icon(Icons.Default.ExpandMore, "Описание", tint = Muted,
                            modifier = Modifier.padding(start = 4.dp).size(20.dp))
                    }
                    if (onFavorite != null) IconButton(onClick = onFavorite) {
                        Icon(if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            if (favorite) "Убрать из избранного" else "В избранное", tint = if (favorite) Accent else Ink)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                FlowTitle("Серии", Modifier.weight(1f), episodes.size.takeIf { it > 0 })
                if (episodes.isNotEmpty()) IconButton(onClick = { searching = true }) {
                    Icon(Icons.Default.Search, "Поиск серий")
                }
                if (currentIndex >= 0) IconButton(onClick = {
                    scope.launch { listState.animateScrollToItem(currentIndex + offset) }
                }) { Icon(Icons.Default.MyLocation, "К текущей", tint = Accent, modifier = Modifier.size(20.dp)) }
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
        LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("episode-list"), state = listState,
            contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            items(filtered, key = { "episode:${it.slug}" }) { episode ->
                val saved = anime?.let { progress[it.id to episode.number] }
                EpisodeRow(episode, episode.number == current.number, saved?.positionMs ?: 0L,
                    select, saved?.completed == true, metadata[episode.number], anime, blur = blur)
            }
        }
    }
    if (description) ModalBottomSheet(onDismissRequest = { description = false },
        shape = SheetShape, containerColor = SurfaceOne) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(synopsis, color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                modifier = Modifier.padding(top = 10.dp, bottom = 24.dp))
        }
    }
}

@Composable
internal fun EpisodeRow(episode: Episode, active: Boolean, position: Long, onSelect: (Episode) -> Unit,
    completed: Boolean = false, metadata: EpisodeMetadata? = null, anime: Anime? = null,
    blur: Boolean = false, onToggle: (() -> Unit)? = null) {
    val name = episode.displayTitle(metadata)
    val preview = metadata?.thumbnail
    val label = "Серия ${episode.number}"
    val status = when {
        active -> "Сейчас"
        completed -> "Просмотрено"
        position > 0L -> "С ${playbackTime(position)}"
        else -> ""
    }
    Row(Modifier.fillMaxWidth().testTag("episode-${episode.number}").clip(RadiusMedium)
        .background(if (active) Selection else Color.Transparent)
        .clickable(enabled = !active, onClickLabel = "Смотреть серию ${episode.number}") { onSelect(episode) }
        .padding(vertical = 5.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(92.dp).aspectRatio(16f / 9f).clip(RadiusSmall).background(SurfaceTwo)) {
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
            if (durationMs != null) Text(playbackTime(durationMs), color = Color.White, fontSize = 10.sp,
                lineHeight = 12.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(OnVideo, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
        }
        Column(Modifier.weight(1f)) {
            val meta = if (name.isBlank()) status else if (status.isEmpty()) label else "$label · $status"
            if (meta.isNotEmpty()) Text(meta, color = if (active || completed) Accent else Muted,
                fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(name.ifBlank { label }, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (active) Icon(Icons.Default.Equalizer, null, tint = Accent, modifier = Modifier.size(18.dp))
        else if (onToggle != null) IconButton(onClick = onToggle) {
            Icon(if (completed) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                if (completed) "Снять отметку" else "Отметить просмотренной", tint = if (completed) Accent else Muted)
        }
        else if (completed) Icon(Icons.Default.CheckCircle, null, tint = Accent, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun rememberEpisodeMetadata(anime: Anime?, enabled: Boolean): Map<Int, EpisodeMetadata> = key(anime?.id) {
    produceState<Map<Int, EpisodeMetadata>>(emptyMap(), enabled, anime?.malId, anime?.episodes) {
        if (enabled && anime != null && anime.id > 0)
            value = EpisodeArt.load(anime.id, anime.malId, anime.episodes) { value = it }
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
