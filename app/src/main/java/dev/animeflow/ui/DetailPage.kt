package dev.animeflow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import coil3.compose.AsyncImage
import dev.animeflow.data.*
import dev.animeflow.player.PlayerPage
import dev.animeflow.player.EpisodeRow
import dev.animeflow.update.UpdatePromptHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import android.content.Context
import android.net.ConnectivityManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.animeflow.AnimeFlowApplication
import dev.animeflow.ui.state.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailPage(modifier: Modifier, anime: Anime, model: DetailViewModel, store: WatchStore,
    onBack: () -> Unit, onPlay: (Anime, KaaShow, Episode) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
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
    val detailsError = state.detailsError
    var episodeQuery by rememberSaveable(anime.id) { mutableStateOf("") }
    var sourceSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focus = LocalFocusManager.current
    DisposableEffect(anime.id, model) { model.open(anime); onDispose { model.deactivate() } }
    var descriptionExpanded by rememberSaveable(anime.id) { mutableStateOf(false) }
    val description = remember(details.synopsis) { details.synopsis.trim() }

    val resumeEpisode = episodes.firstOrNull { it.number == store.episode(anime.id) && store.position(anime.id, it.number) > 0 }
        ?: episodes.firstOrNull { it.number > store.episode(anime.id) } ?: episodes.firstOrNull()
    val play: (Episode) -> Unit = { ep -> focus.clearFocus(); selected?.let { onPlay(details, it, ep) } }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne)) {
                AsyncImage(model = anime.banner.ifBlank { anime.cover }, contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .3f), Color.Transparent, PageBg.copy(alpha = .45f)))))
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = .4f), CircleShape)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White)
                }
            }
        }
        item {
            Column(Modifier.padding(16.dp)) {
                Text(details.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
                if (anime.romajiTitle.isNotBlank() && anime.romajiTitle != anime.title)
                    Text(anime.romajiTitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(details.year?.toString(), details.rating?.let { "★ ${"%.1f".format(it / 10.0)}" }, details.episodes?.let { "$it сер." }, details.durationMinutes?.let { "$it мин." })
                Text(facts.joinToString(" · "), color = Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
                val moreFacts = listOfNotNull(statusLabel(details.status), details.studios.firstOrNull(),
                    details.format.takeIf { it.isNotBlank() })
                if (moreFacts.isNotEmpty()) Text(moreFacts.joinToString(" · "), color = Muted,
                    fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { resumeEpisode?.let(play) }, enabled = selected != null && resumeEpisode != null,
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = PageBg)) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                        Text(resumeEpisode?.let { if (store.position(anime.id, it.number) > 0) "Продолжить · ${it.number}" else "Смотреть · серия ${it.number}" }
                            ?: if (loadingShows || loadingEpisodes) "Ищем серии…" else "Нет доступных серий", fontSize = 13.sp)
                    }
                    FilledTonalIconButton(onClick = { store.cacheAnime(details); store.toggleFavorite(anime.id) },
                        modifier = Modifier.size(48.dp), colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = SurfaceOne)) {
                        Icon(if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            if (favorite) "Убрать из избранного" else "В избранное")
                    }
                }
                if (description.isNotBlank()) Column(Modifier.padding(top = 14.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp)).background(SurfaceOne).clickable { descriptionExpanded = !descriptionExpanded }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Об аниме", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(if (descriptionExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Раскрыть описание", Modifier.size(20.dp))
                    }
                    Text(description, color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                    if (descriptionExpanded && anime.genres.isNotEmpty()) Text(anime.genres.joinToString(" · ") { localizedGenre(it) },
                        color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                }
                if (detailsError && description.isBlank()) TextButton(onClick = { model.retry() }) { Text("Загрузить описание") }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp))
                .background(SurfaceOne).clickable(enabled = candidates.isNotEmpty()) { sourceSheet = true }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Dns, null, tint = Muted, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(selected?.let { AnivexaSource.name(it.provider.removePrefix("anivexa:")) }
                        ?: if (loadingShows) "Проверяем видеосерверы…" else "Нет доступных источников", fontSize = 13.sp)
                    Text(selected?.let { "Манифест проверен" + if (it.hasEnglishSubs) " · EN soft-subs" else "" }
                        ?: "Потоки с субтитрами", color = Muted, fontSize = 11.sp)
                }
                if (candidates.isNotEmpty()) Text(candidates.size.toString(), color = Muted, fontSize = 12.sp)
                Icon(Icons.Default.ExpandMore, null, tint = Muted)
            }
        }
        if (loadingShows) item {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(2.dp), color = Accent, trackColor = SurfaceTwo)
        }
        if (!loadingShows && candidates.isEmpty()) item {
            RetrySection(sourceError ?: "Сейчас нет подтверждённых видеопотоков для этого аниме.") { model.retry() }
        }
        if (loadingEpisodes) item { LoadingSection("Получаем серии…") }
        if (!loadingEpisodes && selected != null && episodes.isEmpty()) item {
            RetrySection(episodeError ?: "Серии не найдены") { model.retry() }
        }
        if (episodes.isNotEmpty()) {
            item { Text("Доступные серии · ${episodes.size}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp)) }
            if (episodes.size > 10) item {
                OutlinedTextField(episodeQuery, onValueChange = { episodeQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    placeholder = { Text("Номер или название серии", fontSize = 13.sp) }, singleLine = true,
                    shape = RoundedCornerShape(28.dp), leadingIcon = { Icon(Icons.Default.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
            }
            items(episodes.filter { episodeQuery.isBlank() || it.number.toString().contains(episodeQuery.trim()) ||
                it.title.contains(episodeQuery.trim(), true) }, key = { it.slug }) { ep ->
                Box(Modifier.padding(horizontal = 12.dp)) { EpisodeRow(ep, false, store.position(anime.id, ep.number), play) }
            }
        }
    }
    if (sourceSheet) ModalBottomSheet(onDismissRequest = { sourceSheet = false }, sheetState = sheetState,
        containerColor = SurfaceOne, contentColor = Color.White) {
        Text("Источники просмотра", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Появляются после проверки видеоманифеста", Modifier.padding(horizontal = 20.dp), color = Muted, fontSize = 12.sp)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).navigationBarsPadding()) {
            items(candidates, key = { it.provider + ":" + it.slug }) { show ->
                val chosen = selected?.slug == show.slug && selected?.provider == show.provider
                ListItem(headlineContent = { Text(AnivexaSource.name(show.provider.removePrefix("anivexa:"))) },
                    supportingContent = { Text(listOfNotNull(show.latencyMs?.let { "$it мс" },
                        "EN soft-subs".takeIf { show.hasEnglishSubs }).joinToString(" · ")) },
                    leadingContent = { RadioButton(chosen, onClick = null) },
                    modifier = Modifier.clickable { model.select(show); sourceSheet = false },
                    colors = ListItemDefaults.colors(containerColor = SurfaceOne))
            }
        }
    }
}

