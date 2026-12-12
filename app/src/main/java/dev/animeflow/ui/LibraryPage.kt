package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.data.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.animeflow.ui.state.*

@Composable
internal fun FavoritesPage(modifier: Modifier, model: LibraryViewModel,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit, onBrowse: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val tab = state.tab
    val snapshot by model.store.snapshot.collectAsStateWithLifecycle()
    var sort by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val anime = remember(state.anime, sort, snapshot.profile.ratings) {
        when (sort) {
            1 -> state.anime.sortedBy { it.title.lowercase() }
            2 -> state.anime.sortedByDescending { snapshot.profile.ratings[it.id] ?: 0 }
            else -> state.anime
        }
    }
    val pending = state.pending
    val error = state.error
    var removeHistoryId by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(model) { model.activate(); onDispose { model.deactivate() } }
    LaunchedEffect(anime, tab) { if (anime.isNotEmpty()) manager.prefetch(anime.take(3)) }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Библиотека", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            LibraryTools(model, snapshot, sort) { sort = it }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            (listOf("Избранное", "История") + Shelf.entries.map { it.label }).forEach { option ->
                FlowTab(option, tab == option) { model.select(option) }
            }
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(144.dp), modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                LoadingSection("Загружаем библиотеку…")
            }
            error?.let { message -> item(span = { GridItemSpan(maxLineSpan) }) {
                RetrySection(message) { model.retry() }
            } }
            if (!pending && error == null && anime.isEmpty())
                item(span = { GridItemSpan(maxLineSpan) }) { EmptyLibraryState(tab, onBrowse) }
            if (tab != "История") {
                gridItems(anime, key = { it.id }) { entry ->
                    Box {
                        AnimeCompactCard(entry) { onOpen(entry) }
                        if (tab == "Избранное") IconButton(onClick = { model.removeFavorite(entry.id) },
                            modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                                .background(OnVideo, RadiusMedium)) {
                            Icon(Icons.Default.Bookmark, "Удалить из избранного",
                                tint = Accent, modifier = Modifier.size(21.dp))
                        }
                    }
                }
            } else {
                gridItems(anime, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { entry ->
                    val episode = model.watchedEpisode(entry.id)
                    HistoryAnimeRow(entry, episode, model.position(entry.id, episode),
                        onOpen = { onOpen(entry) }, onRemove = { removeHistoryId = entry.id })
                }
            }
        }
    }
    val target = removeHistoryId
    if (target != null) AlertDialog(onDismissRequest = { removeHistoryId = null },
        icon = { Icon(Icons.Default.History, null) },
        title = { Text("Удалить из истории?") },
        text = { Text("Прогресс просмотра и избранное сохранятся.") },
        confirmButton = { TextButton(onClick = { model.removeHistory(target); removeHistoryId = null }) {
            Text("Удалить", color = Warning)
        } },
        dismissButton = { TextButton(onClick = { removeHistoryId = null }) { Text("Отмена") } })
}

@Composable
private fun EmptyLibraryState(tab: String, onBrowse: () -> Unit) {
    val history = tab == "История"
    Column(Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StateArtwork(if (history) Icons.Default.History else Icons.Default.BookmarkBorder, Modifier.size(238.dp, 136.dp))
        Text(if (history) "История пока пуста" else "Пока ничего не сохранено",
            style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(if (history) "Здесь появятся сериалы и фильмы, которые вы смотрели."
            else "Откройте карточку аниме и добавьте его в нужный раздел библиотеки.",
            color = Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 284.dp))
        Button(onClick = onBrowse, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp),
            shape = RadiusMedium) { Text("Перейти в каталог") }
    }
}

@Composable
private fun HistoryAnimeRow(anime: Anime, episode: Int, position: Long,
    onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RadiusMedium).background(SurfaceOne)
        .clickable(onClickLabel = "Открыть ${anime.title}", onClick = onOpen)
        .padding(10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AnimePoster(anime, Modifier.width(88.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(anime.title, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (episode > 0) "Серия ${episode} · ${playbackPositionLabel(position)}"
                else "Просмотр начат", color = Muted, fontSize = 12.sp)
            val durationMs = anime.durationMinutes?.toLong()?.times(60_000)
            if (durationMs != null && durationMs > 0 && position > 0) {
                FlowProgress(position.toFloat() / durationMs, Modifier.fillMaxWidth().height(4.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp), tint = Accent)
                Text("Открыть", style = MaterialTheme.typography.labelMedium, color = Accent)
            }
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.Close, "Удалить из истории", tint = Muted,
                modifier = Modifier.size(19.dp))
        }
    }
}
