package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import coil3.compose.AsyncImage
import dev.animeflow.data.*
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.animeflow.ui.state.*

@Composable
internal fun Brand(onCheckUpdates: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 32.dp, height = 24.dp).clip(RoundedCornerShape(8.dp)).background(Accent),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text("AnimeFlow", fontWeight = FontWeight.Bold, fontSize = 22.sp, letterSpacing = (-.7).sp)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onCheckUpdates) { Icon(Icons.Default.SystemUpdate, "Проверить обновления", tint = Muted) }
    }
}

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class)
@Composable
internal fun HomePage(modifier: Modifier, model: CatalogViewModel, store: WatchStore,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit,
    onCheckUpdates: () -> Unit, searchMode: Boolean = false, onBack: () -> Unit = {}) {
    val state by model.state.collectAsStateWithLifecycle()
    val filters = state.filters
    val query = filters.query
    val sort = filters.sort
    val genreFilter = filters.genreLabel
    val yearFilter = filters.yearLabel
    val statusFilter = filters.statusLabel
    val genre = filters.genre
    val year = filters.year
    val status = filters.status
    val anime = state.anime
    val pending = state.pending
    val error = state.error
    val loadingMore = state.loadingMore
    val moreError = state.moreError
    val gridState = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var filterSheet by remember { mutableStateOf(false) }
    val open: (Anime) -> Unit = { focus.clearFocus(); onOpen(it) }
    // Saveable scroll remains stable when returning from a detail/player screen.
    var lastFilters by rememberSaveable { mutableStateOf(listOf(query, sort, genreFilter, yearFilter, statusFilter)) }
    LaunchedEffect(filters) {
        val next = listOf(query, sort, genreFilter, yearFilter, statusFilter)
        if (lastFilters != next) { gridState.scrollToItem(0); lastFilters = next }
    }
    // Prefetch only visible cards, the start of the list, and recent viewing history.
    // SnapshotFlow reacts to scroll changes without starting a request for every item.
    LaunchedEffect(anime, searchMode, gridState) {
        if (anime.isNotEmpty()) {
            snapshotFlow {
                gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Int }
            }.debounce(450).distinctUntilChanged().collect { visibleIds ->
                val fromVisible = anime.filter { it.id in visibleIds }.take(3)
                val recent = if (searchMode) emptyList() else store.recentIds().take(2)
                    .mapNotNull(store::cachedAnime)
                manager.prefetch((recent + fromVisible + anime.take(2)).distinctBy { it.id })
            }
        }
    }
    Column(modifier.fillMaxSize()) {
        if (!searchMode) Brand(onCheckUpdates)
        else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            OutlinedTextField(query, onValueChange = { value -> model.filters { it.copy(query = value) } }, singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(requester),
                placeholder = { Text("Поиск аниме", fontSize = 14.sp) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { model.filters { it.copy(query = "") } }) { Icon(Icons.Default.Close, "Очистить поиск") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                shape = RoundedCornerShape(28.dp), colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = SurfaceOne, focusedContainerColor = SurfaceOne,
                    unfocusedBorderColor = Color.Transparent, focusedBorderColor = SurfaceTwo))
        }
        if (!searchMode) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Тренды", "Популярное").forEach { option ->
                    FilterChip(selected = sort == option, onClick = { model.filters { it.copy(sort = option) } },
                        label = { Text(option, fontSize = 13.sp) }, shape = RoundedCornerShape(10.dp), border = null,
                        colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceOne, labelColor = Color.White,
                            selectedContainerColor = Color.White, selectedLabelColor = PageBg))
                }
                Spacer(Modifier.weight(1f))
                val count = listOfNotNull(genre, year, status).size
                FilterChip(selected = count > 0, onClick = { filterSheet = true },
                    label = { Text(if (count > 0) "Фильтры (\$count)" else "Фильтры", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(10.dp))
            }
            if (genre != null || year != null || status != null)
                Text(listOfNotNull(genre?.let(::localizedGenre), year?.toString(), status?.let(::statusLabel))
                    .joinToString(" · "), color = Muted, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (pending && anime.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = SurfaceTwo)
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).imePadding(),
            state = gridState, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(error!!) { model.reload(force = true) } }
            if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { CatalogSkeleton() }
            if (searchMode && query.isBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Что хотите посмотреть?", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("Введите название или попробуйте один из вариантов.",
                        color = Muted, fontSize = 13.sp)
                    Text("Быстрый поиск", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    listOf("Frieren", "Jujutsu Kaisen", "Naruto", "Hunter x Hunter").chunked(2).forEach { examples ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            examples.forEach { suggestion ->
                                AssistChip(onClick = { model.filters { it.copy(query = suggestion) } },
                                    label = { Text(suggestion, maxLines = 1) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = SurfaceOne))
                            }
                        }
                    }
                }
            }
            if (!pending && error == null && anime.isEmpty() && query.isNotBlank())
                item(span = { GridItemSpan(maxLineSpan) }) { ErrorSection("Ничего не найдено") }
            if (!searchMode) item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                ContinueWatchingStrip(store, open)
            }
            if (!searchMode && anime.isNotEmpty()) item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                val featured = anime.firstOrNull { it.banner.isNotBlank() } ?: anime.first()
                AnimeFeedCard(featured, onClick = { open(featured) })
            }
            val featuredId = if (searchMode) null else (anime.firstOrNull { it.banner.isNotBlank() } ?: anime.firstOrNull())?.id
            gridItems(if (searchMode) anime else anime.filterNot { it.id == featuredId }, key = { it.id }) { entry ->
                AnimeCompactCard(entry, onClick = { open(entry) })
            }
            if (loadingMore) item(span = { GridItemSpan(maxLineSpan) }) { LoadingSection("Загружаем ещё…") }
            if (moreError) item(span = { GridItemSpan(maxLineSpan) }) {
                RetrySection("Не удалось загрузить следующую страницу") { model.loadMore() }
            }
            if (!pending && !loadingMore && !moreError && state.canLoadMore && anime.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(filters, state.page) { model.loadMore() }
                LoadingSection("Следующая страница…")
            }
        }

    }
    if (filterSheet && !searchMode) ModalBottomSheet(onDismissRequest = { filterSheet = false },
        containerColor = SurfaceOne, contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Фильтры", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { model.filters { it.copy(genreLabel = "Все жанры",
                    yearLabel = "Все годы", statusLabel = "Любой статус") } }) { Text("Сбросить") }
            }
            Text("Жанр", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Все жанры", "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Romance", "Sci-Fi").forEach { option ->
                    FilterChip(selected = genreFilter == option, onClick = { model.filters { it.copy(genreLabel = option) } },
                        label = { Text(if (option == "Все жанры") option else localizedGenre(option)) })
                }
            }
            Text("Год", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("Все годы") + (2027 downTo 2000).map(Int::toString)).forEach { option ->
                    FilterChip(selected = yearFilter == option, onClick = { model.filters { it.copy(yearLabel = option) } },
                        label = { Text(option) })
                }
            }
            Text("Статус", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Любой статус", "Выходит", "Завершено", "Ожидается").forEach { option ->
                    FilterChip(selected = statusFilter == option, onClick = { model.filters { it.copy(statusLabel = option) } },
                        label = { Text(option) })
                }
            }
            Button(onClick = { filterSheet = false }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent)) { Text("Показать результаты") }
        }
    }
}

@Composable
internal fun AnimeFeedCard(anime: Anime, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clickable(onClickLabel = "Открыть ${anime.title}", onClick = onClick)) {
        AnimeWideArtwork(anime, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimePoster(anime, Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Text(anime.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    maxLines = 2, lineHeight = 21.sp, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(anime.year?.toString(), anime.rating?.let { "★ ${"%.1f".format(it / 10.0)}" },
                    anime.genres.firstOrNull()?.let(::localizedGenre))
                Text(facts.joinToString(" · "), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ContinueWatchingStrip(store: WatchStore, onOpen: (Anime) -> Unit) {
    val snapshot by store.snapshot.collectAsStateWithLifecycle()
    val recent = remember(snapshot) { store.recentIds().mapNotNull(store::cachedAnime)
        .filter { store.episode(it.id) > 0 }.take(6) }
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("Продолжить просмотр", fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        if (recent.size == 1) {
            val anime = recent.first()
            val episode = store.episode(anime.id)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SurfaceOne)
                .clickable(onClickLabel = "Продолжить ${anime.title}") { onOpen(anime) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AnimeWideArtwork(anime, Modifier.width(138.dp).aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(anime.title, fontWeight = FontWeight.Medium, fontSize = 13.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Серия ${episode} · ${playbackPositionLabel(store.position(anime.id, episode))}",
                        color = Muted, fontSize = 11.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayArrow, null, tint = Accent, modifier = Modifier.size(20.dp))
                        Text("Продолжить", color = Accent, fontSize = 12.sp)
                    }
                }
            }
        } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            recent.forEach { anime ->
                Column(Modifier.width(174.dp).clickable(onClickLabel = "Продолжить ${anime.title}") { onOpen(anime) }) {
                    AnimeWideArtwork(anime, Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp)))
                    Text(anime.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                    Text("Серия ${store.episode(anime.id)}", color = Muted, fontSize = 11.sp)
                }
            }
        }
    }
}

internal fun playbackPositionLabel(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1000
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun AnimeCompactCard(anime: Anime, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Открыть ${anime.title}", onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))
            .background(SurfaceOne)) {
            AnimePoster(anime, Modifier.fillMaxSize())
            if (anime.episodes != null) Text("${anime.episodes} сер.", color = Color.White, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp))
        }
        Text(anime.title, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(listOfNotNull(anime.year?.toString(),
            anime.rating?.let { "★ ${"%.1f".format(it / 10.0)}" }).joinToString(" · "),
            color = Muted, fontSize = 11.sp, maxLines = 1)
    }
}

