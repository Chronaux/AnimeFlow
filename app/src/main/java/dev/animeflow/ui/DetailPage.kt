package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.data.*
import dev.animeflow.player.EpisodeRow
import dev.animeflow.player.rememberEpisodeMetadata
import kotlinx.coroutines.flow.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.animeflow.ui.state.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailPage(modifier: Modifier, anime: Anime, model: DetailViewModel, store: WatchStore,
    onBack: () -> Unit, onPlay: (Anime, ProviderTitle, Episode) -> Unit, onRelated: (Anime) -> Unit) {
    val observed by model.state.collectAsStateWithLifecycle()
    val state = observed.takeIf { it.anime?.id == anime.id } ?: DetailState(anime = anime)
    val watch by store.snapshot.collectAsStateWithLifecycle()
    val candidates = state.shows
    val loadingShows = state.loadingShows
    val sourceError = state.sourceError
    val selected = state.selected
    val episodes = state.episodes
    val loadingEpisodes = state.loadingEpisodes
    val episodeError = state.episodeError
    val favorite = watch.library[anime.id]?.favorite == true
    val details = state.anime?.takeIf { it.id == anime.id } ?: anime
    val metadata = rememberEpisodeMetadata(details, episodes.isNotEmpty())
    val detailsError = state.detailsError
    var group by rememberSaveable(anime.id) { mutableIntStateOf(-2) }
    var hideWatched by rememberSaveable(anime.id) { mutableStateOf(false) }
    var episodeQuery by rememberSaveable(anime.id) { mutableStateOf("") }
    var sourceSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focus = LocalFocusManager.current
    DisposableEffect(anime.id, model) { model.open(anime); onDispose { model.deactivate() } }
    var descriptionExpanded by rememberSaveable(anime.id) { mutableStateOf(false) }
    val description = remember(details.synopsis) {
        details.synopsis.replace(
            Regex("\\s*\\(Source:\\s*[^)]*\\)\\s*$", RegexOption.IGNORE_CASE), ""
        ).trim()
    }

    val last = store.episode(anime.id)
    val resumeEpisode = remember(episodes, last, watch.progress) {
        episodes.resumeTarget(last, store.isCompleted(anime.id, last), store.position(anime.id, last))
    }
    val play: (Episode) -> Unit = { ep -> focus.clearFocus(); selected?.let { onPlay(details, it, ep) } }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(1.9f).background(SurfaceOne)) {
                AnimeWideArtwork(details, Modifier.fillMaxSize())
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(OnVideo, CircleShape)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White)
                }
            }
        }
        item {
            Column(Modifier.padding(16.dp)) {
                Text(details.title, style = MaterialTheme.typography.headlineSmall)
                if (details.romajiTitle.isNotBlank() && details.romajiTitle != details.title)
                    Text(details.romajiTitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(details.year?.toString(), details.episodes?.let { "$it сер." },
                    details.durationMinutes?.let { "$it мин." })
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    details.rating?.let { RatingLabel(it) }
                    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                val moreFacts = listOfNotNull(statusLabel(details.status), details.studios.firstOrNull(),
                    details.format.takeIf { it.isNotBlank() })
                if (moreFacts.isNotEmpty()) Text(moreFacts.joinToString(" · "), color = Muted,
                    fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { resumeEpisode?.let(play) }, enabled = selected != null && resumeEpisode != null,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp), shape = RadiusMedium,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = PageBg)) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text(resumeEpisode?.let { if (store.position(anime.id, it.number) > 0) "Продолжить · ${it.number}" else "Смотреть · серия ${it.number}" }
                            ?: if (loadingShows || loadingEpisodes) "Ищем серии…" else if (last > 0 && episodes.isNotEmpty()) "Выберите серию ниже" else "Нет доступных серий", fontSize = 13.sp)
                    }
                    FilledTonalIconButton(onClick = { store.cacheAnime(details); store.toggleFavorite(anime.id) },
                        modifier = Modifier.size(50.dp), shape = RadiusMedium,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = if (favorite) Selection else SurfaceTwo,
                            contentColor = if (favorite) Accent else Ink)) {
                        Icon(if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            if (favorite) "Убрать из избранного" else "В избранное")
                    }
                }
                details.ratingsCount?.let { Text("Оценок на AniList · $it", color = Muted, fontSize = 12.sp) }
                AiringCountdown(details)
                ShelfControl(details, store, watch)
                if (description.isNotBlank()) Column(Modifier.padding(top = 14.dp).fillMaxWidth()
                    .clip(RadiusMedium).background(SurfaceOne).clickable { descriptionExpanded = !descriptionExpanded }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Об аниме", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(if (descriptionExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Раскрыть описание", Modifier.size(20.dp))
                    }
                    Text(description, color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                    if (descriptionExpanded && anime.genres.isNotEmpty()) Text(anime.genres.joinToString(" · ") { localizedGenre(it) },
                        color = Iris, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                if (detailsError && description.isBlank()) TextButton(onClick = { model.retry() }) { Text("Загрузить описание") }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RadiusMedium)
                .background(SurfaceOne).clickable(enabled = candidates.isNotEmpty()) { sourceSheet = true }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Dns, null, tint = Accent, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(selected?.let { it.sourceName() }
                        ?: if (loadingShows) "Проверяем видеосерверы…" else "Нет доступных источников", fontSize = 13.sp)
                    Text(selected?.let { listOfNotNull("Поток проверен", it.latencyMs?.let { ms -> "$ms мс" }, "EN soft-subs".takeIf { _ -> it.hasEnglishSubs }).joinToString(" · ") }
                        ?: "Потоки с субтитрами", color = Muted, fontSize = 11.sp)
                }
                if (candidates.isNotEmpty()) Text(candidates.size.toString(), color = Muted, fontSize = 12.sp)
                Icon(Icons.Default.ExpandMore, null, tint = Muted)
            }
        }
        if (state.related.isNotEmpty()) item {
            PosterStrip("Сезоны и похожие аниме", state.related, onRelated)
        }
        if (loadingShows) item {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(2.dp), color = Accent, trackColor = SurfaceTwo)
        }
        if (!loadingShows && candidates.isEmpty()) item {
            RetrySection(sourceError ?: "Сейчас нет подтверждённых видеопотоков для этого аниме.") { model.retry() }
        }
        if (episodeError != null && episodes.isNotEmpty()) item {
            RetrySection(episodeError) { model.retryEpisodes() }
        }
        if (loadingEpisodes && episodes.isEmpty()) item { LoadingSection("Получаем серии…") }
        if (!loadingEpisodes && selected != null && episodes.isEmpty()) item {
            RetrySection(episodeError ?: "Серии не найдены") { model.retry() }
        }
        if (episodes.isNotEmpty()) {
            item { FlowTitle("Серии", Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp), count = episodes.size) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowChip("Скрыть просмотренные", hideWatched, { hideWatched = !hideWatched }, Icons.Default.DoneAll)
                    FlowChip("Без спойлеров", watch.profile.blur, { store.profile { it.copy(blur = !it.blur) } }, Icons.Default.VisibilityOff)
                }
            }
            if (episodes.size > 10) item {
                OutlinedTextField(episodeQuery, onValueChange = { episodeQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = { Text("Номер или название серии", fontSize = 13.sp) }, singleLine = true,
                    shape = RadiusMedium, colors = flowFieldColors(), leadingIcon = { Icon(Icons.Default.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            }
            val term = episodeQuery.trim()
            val automatic = ((last.coerceAtLeast(1) - 1) / 50)
            val requestedGroup = if (group == -2) automatic else group
            val chosen = requestedGroup.takeIf { it < 0 || episodes.any { ep -> (ep.number - 1) / 50 == it } }
                ?: ((episodes.first().number - 1) / 50)
            val grouped = episodes.size > 80 && term.isEmpty()
            if (grouped) item {
                EpisodeGroups(episodes, chosen) { group = it }
            }
            items(episodes.filter { ep -> (!hideWatched || watch.progress[anime.id to ep.number]?.completed != true) && when {
                grouped && chosen >= 0 -> (ep.number - 1) / 50 == chosen
                term.isEmpty() -> true
                term.toIntOrNull() != null -> ep.number == term.toIntOrNull()
                else -> ep.displayTitle(metadata[ep.number]).contains(term, true)
            } }, key = { it.number }) { ep ->
                val done = watch.progress[anime.id to ep.number]?.completed == true
                Box(Modifier.padding(horizontal = 12.dp)) {
                    EpisodeRow(ep, false, store.position(anime.id, ep.number), play, completed = done,
                        metadata = metadata[ep.number], anime = details, blur = watch.profile.blur,
                        onToggle = { store.setCompleted(anime.id, ep.number, !done) })
                }
            }
        }
    }
    if (sourceSheet) ModalBottomSheet(onDismissRequest = { sourceSheet = false }, sheetState = sheetState,
        shape = SheetShape, containerColor = SurfaceOne, contentColor = Ink) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FlowTitle("Источники", Modifier.weight(1f), candidates.size)
            if (loadingShows) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else IconButton(onClick = { sourceSheet = false; model.retry() }) {
                Icon(Icons.Default.Refresh, "Проверить источники заново")
            }
        }
        Text("Задержка при проверке потока · меньше лучше", Modifier.padding(horizontal = 20.dp), color = Muted, fontSize = 12.sp)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).navigationBarsPadding()) {
            items(candidates, key = { it.provider + ":" + it.slug }) { show ->
                val chosen = selected?.slug == show.slug && selected?.provider == show.provider
                ListItem(headlineContent = { Text(show.sourceName()) },
                    supportingContent = { Text(listOfNotNull(show.latencyMs?.let { "$it мс" },
                        "EN soft-subs".takeIf { show.hasEnglishSubs }).joinToString(" · ")) },
                    leadingContent = { RadioButton(chosen, onClick = null) },
                    modifier = Modifier.clickable { model.select(show); sourceSheet = false },
                    colors = ListItemDefaults.colors(containerColor = if (chosen) Selection else SurfaceOne))
            }
        }
    }
}


private fun ProviderTitle.sourceName(): String =
    AnivexaSource.name(provider.removePrefix("anivexa:")) +
        if (provider.startsWith("anivexa:")) " · Anivexa" else ""
