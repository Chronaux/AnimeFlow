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

@OptIn(FlowPreview::class)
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
    val open: (Anime) -> Unit = { focus.clearFocus(); onOpen(it) }
    LaunchedEffect(searchMode) { if (searchMode) requester.requestFocus() }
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
        if (!searchMode) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Тренды", "Популярное").forEach { option ->
                FilterChip(selected = sort == option, onClick = { model.filters { it.copy(sort = option) } }, label = { Text(option) },
                    shape = RoundedCornerShape(8.dp), border = null,
                    colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceOne, labelColor = Color.White,
                        selectedContainerColor = Color.White, selectedLabelColor = PageBg))
            }
        }
        if (!searchMode) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val genres = listOf("Все жанры", "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Romance", "Sci-Fi")
            val genreLabels = mapOf("Action" to "Экшен", "Adventure" to "Приключения",
                "Comedy" to "Комедия", "Drama" to "Драма", "Fantasy" to "Фэнтези",
                "Romance" to "Романтика", "Sci-Fi" to "Фантастика")
            var genreMenu by remember { mutableStateOf(false) }
            var yearMenu by remember { mutableStateOf(false) }
            var statusMenu by remember { mutableStateOf(false) }
            Box {
                FilterChip(selected = genre != null, onClick = { genreMenu = true },
                    label = { Text(genreLabels[genreFilter] ?: genreFilter) }, shape = RoundedCornerShape(8.dp))
                DropdownMenu(expanded = genreMenu, onDismissRequest = { genreMenu = false }) {
                    genres.forEach { value -> DropdownMenuItem(
                        text = { Text(genreLabels[value] ?: value) },
                        onClick = { model.filters { it.copy(genreLabel = value) }; genreMenu = false }) }
                }
            }
            Box {
                FilterChip(selected = year != null, onClick = { yearMenu = true },
                    label = { Text(yearFilter) }, shape = RoundedCornerShape(8.dp))
                DropdownMenu(expanded = yearMenu, onDismissRequest = { yearMenu = false }) {
                    (listOf("Все годы") + (2027 downTo 2022).map { it.toString() }).forEach { value ->
                        DropdownMenuItem(text = { Text(value) },
                            onClick = { model.filters { it.copy(yearLabel = value) }; yearMenu = false })
                    }
                }
            }
            Box {
                FilterChip(selected = status != null, onClick = { statusMenu = true },
                    label = { Text(statusFilter) }, shape = RoundedCornerShape(8.dp))
                DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                    listOf("Любой статус", "Выходит", "Завершено", "Ожидается").forEach { value ->
                        DropdownMenuItem(text = { Text(value) },
                            onClick = { model.filters { it.copy(statusLabel = value) }; statusMenu = false })
                    }
                }
            }
        }
        if (pending && anime.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = SurfaceTwo)
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).imePadding(),
            state = gridState, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(error!!) { model.reload(force = true) } }
            if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { CatalogSkeleton() }
            if (searchMode && query.isBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Search, null, tint = Muted, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(16.dp)); Text("Что хотите посмотреть?", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Введите название на английском или ромадзи", color = Muted, fontSize = 13.sp)
                }
            }
            if (!pending && error == null && anime.isEmpty() && query.isNotBlank())
                item(span = { GridItemSpan(maxLineSpan) }) { ErrorSection("Ничего не найдено") }
            if (!searchMode) item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                ContinueWatchingStrip(store, open)
            }
            if (!searchMode && anime.isNotEmpty()) item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
                AnimeFeedCard(anime.first(), onClick = { open(anime.first()) })
            }
            gridItems(if (searchMode) anime else anime.drop(1), key = { it.id }) { entry ->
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
}

@Composable
internal fun AnimeFeedCard(anime: Anime, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clickable(onClickLabel = "Открыть ${anime.title}", onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne)) {
            AsyncImage(model = anime.banner.ifBlank { anime.cover }, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (anime.banner.isBlank()) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                listOf(PageBg.copy(alpha = .75f), Color.Transparent))))
            val badge = anime.episodes?.let { "$it сер." } ?: "Аниме"
            Text(badge, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = .8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AsyncImage(model = anime.cover, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(38.dp).clip(CircleShape).background(SurfaceTwo))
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
        .filter { store.episode(it.id) > 0 && !store.isCompleted(it.id, store.episode(it.id)) }.take(6) }
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("Продолжить просмотр", fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            recent.forEach { anime ->
                Column(Modifier.width(174.dp).clickable(onClickLabel = "Продолжить ${anime.title}") { onOpen(anime) }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp)).background(SurfaceOne)) {
                        AsyncImage(model = anime.banner.ifBlank { anime.cover }, contentDescription = null,
                            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .5f), CircleShape)
                            .padding(7.dp)) { Icon(Icons.Default.PlayArrow, null, tint = Color.White) }
                    }
                    Text(anime.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                    Text("Серия ${store.episode(anime.id)}", color = Muted, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
internal fun AnimeCompactCard(anime: Anime, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Открыть ${anime.title}", onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))
            .background(SurfaceOne)) {
            AsyncImage(model = anime.cover.ifBlank { anime.banner }, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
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

