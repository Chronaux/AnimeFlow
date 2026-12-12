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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
internal fun Brand(onCheckUpdates: () -> Unit, feed: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Wordmark(Modifier.weight(1f))
        FlowTool(if (feed) Icons.Default.GridView else Icons.Default.ViewAgenda,
            if (feed) "Показать сетку" else "Показать ленту", toggle)
        FlowTool(Icons.Default.SystemUpdate, "Проверить обновления", onCheckUpdates)
    }
}

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class)
@Composable
internal fun HomePage(modifier: Modifier, model: CatalogViewModel, store: WatchStore,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit,
    onCheckUpdates: () -> Unit, searchMode: Boolean = false, onBack: () -> Unit = {},
    onResume: (Anime) -> Unit = onOpen) {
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
    val snapshot by store.snapshot.collectAsStateWithLifecycle()
    val feed = !searchMode && !snapshot.profile.grid
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    var filterSheet by remember { mutableStateOf(false) }
    val open: (Anime) -> Unit = { if (searchMode) store.search(query); focus.clearFocus(); onOpen(it) }
    val picks = remember(searchMode, anime, snapshot.anime, snapshot.library, snapshot.profile) {
        if (searchMode) emptyList() else personalPicks(snapshot, anime)
    }
    val aired = remember(searchMode, snapshot.anime, snapshot.library, snapshot.profile) {
        if (searchMode) emptyList() else newEpisodes(snapshot)
    }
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
        if (!searchMode) Brand(onCheckUpdates, feed) { store.profile { it.copy(grid = feed) } }
        else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            OutlinedTextField(query, onValueChange = { value -> model.filters { it.copy(query = value) } }, singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(requester),
                placeholder = { Text("Поиск аниме", fontSize = 15.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { model.filters { it.copy(query = "") } }) { Icon(Icons.Default.Close, "Очистить поиск") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { store.search(query); focus.clearFocus() }),
                shape = RadiusMedium, colors = flowFieldColors())
        }
        if (!searchMode) {
            val count = listOfNotNull(genre, year, statusFilter.takeUnless { it == "Любой статус" }).size
            Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                FlowTabs(Modifier.weight(1f)) {
                    listOf("Тренды", "Популярное", "В этом сезоне", "Недавно завершились").forEach { option ->
                        FlowTab(option, sort == option) {
                            model.filters { it.copy(sort = option, statusLabel = "Любой статус", yearLabel = "Все годы") }
                        }
                    }
                    listOf("Action", "Adventure", "Fantasy", "Comedy", "Drama", "Sci-Fi", "Romance").forEach { topic ->
                        FlowChip(localizedGenre(topic), genre == topic, {
                            model.filters { it.copy(genreLabel = if (genre == topic) "Все жанры" else topic) }
                        })
                    }
                }
                FlowTool(Icons.Default.Tune, if (count > 0) "Фильтры ($count)" else "Фильтры", { filterSheet = true }, count > 0)
            }
            if (count > 0) Text(listOfNotNull(genre?.let(::localizedGenre), year?.toString(),
                statusFilter.takeUnless { it == "Любой статус" }).joinToString(" · "), color = Iris,
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        }
        if (pending && anime.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = SurfaceTwo)
        PullToRefreshBox(isRefreshing = pending && anime.isNotEmpty(),
            onRefresh = { model.reload(force = true) }, modifier = Modifier.weight(1f).imePadding()) {
            LazyVerticalGrid(columns = GridCells.Adaptive(if (feed) 320.dp else 144.dp), modifier = Modifier.fillMaxSize(),
                state = gridState, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(error!!) { model.reload(force = true) } }
                if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { CatalogSkeleton() }
                if (searchMode && query.isBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
                    SearchStart(snapshot.profile.searches,
                        onChoose = { q -> model.filters { it.copy(query = q) } },
                        onClear = { store.profile { it.copy(searches = emptyList()) } })
                }
                if (!pending && error == null && anime.isEmpty() && query.isNotBlank())
                    item(span = { GridItemSpan(maxLineSpan) }) { ErrorSection("Ничего не найдено") }
                if (!searchMode) snapshot.profile.sections.filterNot { it in snapshot.profile.hidden }.forEach { section ->
                    if ((section == HomeSection.NEW && aired.isEmpty()) || (section == HomeSection.PICKS && picks.isEmpty())) return@forEach
                    item(key = section.name, span = { GridItemSpan(maxLineSpan) }) {
                        when (section) {
                            HomeSection.CONTINUE -> ContinueWatchingStrip(store, onResume, open)
                            HomeSection.NEW -> PosterStrip(section.label, aired, open)
                            HomeSection.PICKS -> PosterStrip(section.label, picks, open)
                        }
                    }
                }
                val hero = anime.firstOrNull()?.takeIf { feed && it.banner.isNotBlank() }
                if (hero != null) item(key = hero.id, span = { GridItemSpan(maxLineSpan) }) {
                    FeaturedTitle(hero, favorite = snapshot.library[hero.id]?.favorite == true,
                        onOpen = { open(hero) }, onSave = { store.cacheAnime(hero); store.toggleFavorite(hero.id) })
                }
                gridItems(if (hero == null) anime else anime.drop(1), key = { it.id }) { entry ->
                    if (feed) AnimeFeedCard(entry, onClick = { open(entry) },
                        favorite = snapshot.library[entry.id]?.favorite == true,
                        onSave = { store.cacheAnime(entry); store.toggleFavorite(entry.id) })
                    else AnimeCompactCard(entry, onClick = { open(entry) })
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
    if (filterSheet && !searchMode) ModalBottomSheet(onDismissRequest = { filterSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceOne, contentColor = Ink, shape = SheetShape) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Фильтры", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { model.filters { it.copy(genreLabel = "Все жанры",
                    yearLabel = "Все годы", statusLabel = "Любой статус") } }) { Text("Сбросить") }
            }
            Text("Жанр", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Все жанры", "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Romance", "Sci-Fi").forEach { option ->
                    FlowChip(localizedGenre(option), genreFilter == option, { model.filters { it.copy(genreLabel = option) } })
                }
            }
            Text("Год", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("Все годы") + (2027 downTo 2000).map(Int::toString)).forEach { option ->
                    FlowChip(option, yearFilter == option, { model.filters { it.copy(yearLabel = option, sort = if (sort == "В этом сезоне") "Тренды" else sort) } })
                }
            }
            Text("Статус", fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Любой статус", "Выходит", "Завершено", "Ожидается").forEach { option ->
                    FlowChip(option, statusFilter == option, { model.filters { it.copy(statusLabel = option, sort = if (sort in listOf("Недавно завершились", "В этом сезоне")) "Тренды" else sort) } })
                }
            }
            Button(onClick = { filterSheet = false }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RadiusMedium,
                colors = ButtonDefaults.buttonColors(containerColor = Accent)) { Text("Показать результаты") }
        }
    }
}

@Composable
internal fun AnimeFeedCard(anime: Anime, onClick: () -> Unit, modifier: Modifier = Modifier,
    favorite: Boolean = false, onSave: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().clip(RadiusMedium).background(SurfaceOne)
        .clickable(onClickLabel = "Открыть ${anime.title}", onClick = onClick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimePoster(anime, Modifier.width(98.dp).catalogPoster(anime.id))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                anime.rating?.let { RatingLabel(it) }
                Text(listOfNotNull(anime.year, anime.format.takeIf(String::isNotBlank)).joinToString(" · "),
                    color = Muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onSave != null) SaveControl(favorite, onSave)
            }
            Text(anime.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            TitleFacts(anime)
            if (anime.genres.isNotEmpty()) Text(anime.genres.take(3).joinToString(" · ") { localizedGenre(it) },
                color = Iris, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
        }
    }
}

@Composable
internal fun ContinueWatchingStrip(store: WatchStore, onResume: (Anime) -> Unit, onOpen: (Anime) -> Unit) {
    val snapshot by store.snapshot.collectAsStateWithLifecycle()
    val recent = remember(snapshot) { store.recentIds().mapNotNull(store::cachedAnime)
        .filter { store.episode(it.id) > 0 && snapshot.shelf(it.id) == Shelf.WATCHING &&
            (!store.isCompleted(it.id, store.episode(it.id)) || store.position(it.id, store.episode(it.id)) > 0 ||
                store.episode(it.id) < (it.airingEpisode?.minus(1) ?: it.episodes ?: Int.MAX_VALUE)) }.take(6) }
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        FlowTitle("Продолжить просмотр", Modifier.padding(start = 2.dp, bottom = 10.dp))
        if (recent.size == 1) {
            val anime = recent.first()
            val episode = store.episode(anime.id)
            Row(Modifier.fillMaxWidth().clip(RadiusMedium).background(Brush.horizontalGradient(listOf(Selection, SurfaceOne)))
                .clickable(onClickLabel = "Продолжить ${anime.title}") { onResume(anime) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AnimePoster(anime, Modifier.width(80.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(anime.title, style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(resumeLabel(anime, episode, store.position(anime.id, episode), store.isCompleted(anime.id, episode)),
                        color = Muted, fontSize = 11.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayArrow, null, tint = Accent, modifier = Modifier.size(20.dp))
                        Text("Продолжить", color = Accent, style = MaterialTheme.typography.labelLarge)
                    }
                }
                IconButton(onClick = { onOpen(anime) }) { Icon(Icons.Default.Info, "О тайтле ${anime.title}", tint = Muted) }
            }
        } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            recent.forEach { anime ->
                Column(Modifier.width(112.dp).clickable(onClickLabel = "Продолжить ${anime.title}") { onResume(anime) }) {
                    Box {
                        AnimePoster(anime, Modifier.fillMaxWidth())
                        IconButton(onClick = { onOpen(anime) }, modifier = Modifier.align(Alignment.TopEnd)) {
                            Icon(Icons.Default.Info, "О тайтле ${anime.title}",
                                Modifier.background(OnVideo, CircleShape).padding(4.dp), tint = Color.White)
                        }
                    }
                    Text(anime.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                    val ep = store.episode(anime.id)
                    val position = store.position(anime.id, ep)
                    Text(resumeLabel(anime, ep, position, store.isCompleted(anime.id, ep)), color = Muted, fontSize = 11.sp)
                    anime.durationMinutes?.takeIf { it > 0 }?.let { duration ->
                        FlowProgress(position / (duration * 60000f), Modifier.fillMaxWidth().padding(top = 5.dp).height(3.dp))
                    }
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
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RadiusSmall)
            .background(SurfaceOne)) {
            AnimePoster(anime, Modifier.fillMaxSize().catalogPoster(anime.id))
            if (anime.episodes != null) Text("${anime.episodes} сер.", color = Ink, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(OnVideo, RoundedCornerShape(7.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp))
        }
        Text(anime.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            anime.rating?.let { RatingLabel(it) }
            anime.year?.let { Text(it.toString(), color = Muted, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
private fun SaveControl(favorite: Boolean, onSave: () -> Unit, overArt: Boolean = false) {
    IconButton(onClick = onSave, modifier = Modifier.size(48.dp)) {
        Icon(if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            if (favorite) "Убрать из избранного" else "Сохранить в избранное",
            modifier = Modifier.background(if (overArt) OnVideo else Color.Transparent, CircleShape)
                .padding(8.dp).size(21.dp), tint = if (favorite) Accent else Ink)
    }
}

@Composable
private fun TitleFacts(anime: Anime) {
    val facts = listOfNotNull(statusLabel(anime.status), anime.episodes?.let { "$it сер." },
        anime.durationMinutes?.let { "$it мин." })
    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
        color = if (anime.status == "RELEASING") Accent else Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The first result keeps its original position, click target, poster and grid key. */
@Composable
internal fun FeaturedTitle(anime: Anime, favorite: Boolean, onOpen: () -> Unit, onSave: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RadiusLarge).background(SurfaceOne)
        .clickable(onClickLabel = "Открыть ${anime.title}", onClick = onOpen)) {
        // Keep a dark base under the title even when it wraps at large font scales.
        Box(Modifier.fillMaxWidth().height(170.dp)) {
            AsyncImage(model = anime.banner, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                0f to PageBg.copy(.12f), .33f to Color.Transparent, .63f to SurfaceOne.copy(.80f), 1f to SurfaceOne)))
        }
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                anime.rating?.let { RatingLabel(it, Modifier.background(OnVideo, RadiusSmall)
                    .padding(horizontal = 9.dp, vertical = 6.dp)) }
                Spacer(Modifier.weight(1f))
                SaveControl(favorite, onSave, overArt = true)
            }
            Spacer(Modifier.height(48.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AnimePoster(anime, Modifier.width(78.dp).catalogPoster(anime.id)
                    .border(1.dp, Ink.copy(.22f), RadiusSmall))
                Column(Modifier.weight(1f).padding(bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(anime.title, style = MaterialTheme.typography.titleLarge, color = Ink, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                    TitleFacts(anime)
                    val tags = listOfNotNull(anime.year?.toString()) + anime.genres.take(2).map(::localizedGenre)
                    if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = Iris,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SearchStart(history: List<String>, onChoose: (String) -> Unit, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth().clip(RadiusLarge)
            .background(Brush.linearGradient(listOf(Selection, SurfaceOne, SurfaceTwo)))) {
            FlowWaves(Modifier.align(Alignment.BottomEnd).fillMaxWidth(.76f).height(52.dp))
            Text("Что хотите посмотреть?", modifier = Modifier.padding(start = 20.dp, end = 18.dp, top = 19.dp, bottom = 46.dp),
                style = MaterialTheme.typography.headlineSmall, color = Ink)
        }
        if (history.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowTitle("Недавние запросы", Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Очистить") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                history.forEach { q -> FlowChip(q, false, { onChoose(q) }, Icons.Default.History) }
            }
        }
        FlowTitle("Быстрый поиск", Modifier.padding(top = 6.dp, start = 2.dp))
        Column(Modifier.fillMaxWidth().clip(RadiusMedium).background(SurfaceOne)) {
            listOf("Frieren", "Jujutsu Kaisen", "Naruto", "Hunter x Hunter").forEachIndexed { index, suggestion ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 50.dp), color = Hairline, thickness = .5.dp)
                Row(Modifier.fillMaxWidth().clickable { onChoose(suggestion) }.padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = Muted)
                    Text(suggestion, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Default.NorthWest, null, Modifier.size(17.dp), tint = Accent)
                }
            }
        }
    }
}
