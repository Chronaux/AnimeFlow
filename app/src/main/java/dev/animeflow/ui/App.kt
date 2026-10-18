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

private sealed interface Page {
    data object Home : Page
    data object Favorites : Page
    data object Search : Page
    data class Detail(val anime: Anime) : Page
    data class Player(val anime: Anime, val show: KaaShow, val episode: Episode) : Page
}

@Composable
fun AnimeFlowApp() {
    val context = LocalContext.current
    val repo = remember { AniListRepository(context.filesDir) }
    val kaa = remember { KaaSource(java.io.File(context.filesDir, "source-discovery")) }
    val manager = remember {
        SourceDiscoveryManager(kaa, isMetered = {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            connectivity?.isActiveNetworkMetered ?: true
        })
    }
    DisposableEffect(manager) { onDispose { manager.close() } }
    val store = remember { WatchStore(context.applicationContext) }
    var page by remember { mutableStateOf<Page>(Page.Home) }
    var detailOrigin by remember { mutableStateOf<Page>(Page.Home) }
    val savedPages = rememberSaveableStateHolder()
    var updateCheckRequest by remember { mutableIntStateOf(0) }
    val goBack = {
        page = when (val p = page) {
            is Page.Player -> Page.Detail(p.anime)
            is Page.Detail -> detailOrigin
            else -> Page.Home
        }
    }
    BackHandler(page !is Page.Home, onBack = goBack)
    LaunchedEffect(page) {
        manager.setBrowsing(page == Page.Home || page == Page.Search || page == Page.Favorites)
    }

    Scaffold(containerColor = PageBg,
        // Let the video occupy the whole window when system bars are hidden.
        contentWindowInsets = if (page is Page.Player) WindowInsets(0, 0, 0, 0)
            else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (page == Page.Home || page == Page.Favorites || page == Page.Search) {
                NavigationBar(containerColor = PageBg, tonalElevation = 0.dp) {
                    NavigationBarItem(selected = page == Page.Home, onClick = { page = Page.Home },
                        icon = { Icon(Icons.Default.Home, null) }, label = { Text("Главная", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                    NavigationBarItem(selected = page == Page.Search, onClick = { page = Page.Search },
                        icon = { Icon(Icons.Default.Search, null) }, label = { Text("Поиск", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                    NavigationBarItem(selected = page == Page.Favorites, onClick = { page = Page.Favorites },
                        icon = { Icon(Icons.Default.VideoLibrary, null) }, label = { Text("Библиотека", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                }
            }
        }
    ) { padding ->
        when (val current = page) {
            Page.Home -> savedPages.SaveableStateProvider("home") {
                HomePage(Modifier.padding(padding), repo, store, manager,
                    onOpen = { manager.open(it); detailOrigin = Page.Home; page = Page.Detail(it) },
                    onCheckUpdates = { updateCheckRequest++ })
            }
            Page.Search -> savedPages.SaveableStateProvider("search") {
                HomePage(Modifier.padding(padding), repo, store, manager,
                    onOpen = { manager.open(it); detailOrigin = Page.Search; page = Page.Detail(it) },
                    onCheckUpdates = { updateCheckRequest++ }, searchMode = true,
                    onBack = { page = Page.Home })
            }
            Page.Favorites -> FavoritesPage(Modifier.padding(padding), repo, store, manager,
                onOpen = { manager.open(it); detailOrigin = Page.Favorites; page = Page.Detail(it) })
            is Page.Detail -> savedPages.SaveableStateProvider("detail-${current.anime.id}") { DetailPage(Modifier.padding(padding), current.anime, repo, kaa, store, manager,
                onBack = goBack, onPlay = { details, show, ep -> page = Page.Player(details, show, ep) }) }
            is Page.Player -> PlayerPage(Modifier.padding(padding), current.anime, current.show,
                current.episode, kaa, store, onBack = goBack,
                onEpisodeChange = { next -> page = Page.Player(current.anime, current.show, next) })
        }
    }
    UpdatePromptHost(updateCheckRequest)
}

@Composable
private fun Brand(onCheckUpdates: () -> Unit) {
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
private fun HomePage(modifier: Modifier, repo: AniListRepository, store: WatchStore,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit,
    onCheckUpdates: () -> Unit, searchMode: Boolean = false, onBack: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("Тренды") }
    var genreFilter by rememberSaveable { mutableStateOf("Все жанры") }
    var yearFilter by rememberSaveable { mutableStateOf("Все годы") }
    var statusFilter by rememberSaveable { mutableStateOf("Любой статус") }
    val genre = genreFilter.takeUnless { it == "Все жанры" }
    val year = yearFilter.toIntOrNull()
    val status = when (statusFilter) {
        "Выходит" -> "RELEASING"
        "Завершено" -> "FINISHED"
        "Ожидается" -> "NOT_YET_RELEASED"
        else -> null
    }
    var anime by remember(query, sort, searchMode, genre, year, status) {
        mutableStateOf(repo.memoryDiscover(query, sort == "Популярное", genre = genre, year = year, status = status))
    }
    var nextPage by remember(query, sort, searchMode, genre, year, status) { mutableIntStateOf(1) }
    var canLoadMore by remember(query, sort, searchMode, genre, year, status) { mutableStateOf(false) }
    var loadingMore by remember(query, sort, searchMode, genre, year, status) { mutableStateOf(false) }
    var moreError by remember(query, sort, searchMode, genre, year, status) { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    var pending by remember { mutableStateOf(!searchMode) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var appliedRefresh by remember { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val open: (Anime) -> Unit = { focus.clearFocus(); onOpen(it) }
    LaunchedEffect(searchMode) { if (searchMode) requester.requestFocus() }
    LaunchedEffect(query, sort, genre, year, status) { gridState.scrollToItem(0) }
    LaunchedEffect(query, sort, refresh, genre, year, status) {
        error = null
        val force = refresh != appliedRefresh
        appliedRefresh = refresh
        canLoadMore = false
        moreError = false
        if (searchMode && query.isBlank()) { anime = emptyList(); pending = false; return@LaunchedEffect }
        pending = true
        anime = repo.memoryDiscover(query, sort == "Популярное", genre = genre, year = year, status = status)
        if (query.isNotBlank()) delay(300)
        if (anime.isEmpty()) anime = repo.cachedDiscover(query, sort == "Популярное", genre = genre, year = year, status = status)
        try {
            anime = repo.discover(query.trim(), popular = sort == "Популярное", forceRefresh = force,
                genre = genre, year = year, status = status)
            canLoadMore = repo.hasNextPage(query, sort == "Популярное", 1, genre, year, status)
        }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { error = if (anime.isEmpty()) "Каталог недоступен: ${e.message}"
            else "Сохранённый каталог · обновление недоступно" }
        finally { pending = false }
    }
    LaunchedEffect(nextPage, query, sort, genre, year, status) {
        if (nextPage <= 1) return@LaunchedEffect
        loadingMore = true; moreError = false
        try {
            val more = repo.discover(query.trim(), popular = sort == "Популярное", page = nextPage,
                genre = genre, year = year, status = status)
            anime = (anime + more).distinctBy { it.id }
            canLoadMore = more.isNotEmpty() && repo.hasNextPage(query, sort == "Популярное", nextPage, genre, year, status)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { moreError = true; canLoadMore = false }
        finally { loadingMore = false }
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
            OutlinedTextField(query, onValueChange = { query = it }, singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(requester),
                placeholder = { Text("Поиск аниме", fontSize = 14.sp) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Очистить поиск") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                shape = RoundedCornerShape(28.dp), colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = SurfaceOne, focusedContainerColor = SurfaceOne,
                    unfocusedBorderColor = Color.Transparent, focusedBorderColor = SurfaceTwo))
        }
        if (!searchMode) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Тренды", "Популярное").forEach { option ->
                FilterChip(selected = sort == option, onClick = { sort = option }, label = { Text(option) },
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
                        onClick = { genreFilter = value; genreMenu = false }) }
                }
            }
            Box {
                FilterChip(selected = year != null, onClick = { yearMenu = true },
                    label = { Text(yearFilter) }, shape = RoundedCornerShape(8.dp))
                DropdownMenu(expanded = yearMenu, onDismissRequest = { yearMenu = false }) {
                    (listOf("Все годы") + (2027 downTo 2022).map { it.toString() }).forEach { value ->
                        DropdownMenuItem(text = { Text(value) },
                            onClick = { yearFilter = value; yearMenu = false })
                    }
                }
            }
            Box {
                FilterChip(selected = status != null, onClick = { statusMenu = true },
                    label = { Text(statusFilter) }, shape = RoundedCornerShape(8.dp))
                DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                    listOf("Любой статус", "Выходит", "Завершено", "Ожидается").forEach { value ->
                        DropdownMenuItem(text = { Text(value) },
                            onClick = { statusFilter = value; statusMenu = false })
                    }
                }
            }
        }
        if (pending && anime.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Accent, trackColor = SurfaceTwo)
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).imePadding(),
            state = gridState, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (error != null) item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(error!!) { refresh++ } }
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
                RetrySection("Не удалось загрузить следующую страницу") { moreError = false; canLoadMore = true }
            }
            if (!pending && !loadingMore && canLoadMore && anime.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                LaunchedEffect(query, sort, genre, year, status, nextPage) { canLoadMore = false; nextPage++ }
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
private fun ContinueWatchingStrip(store: WatchStore, onOpen: (Anime) -> Unit) {
    val recent = remember { store.recentIds().mapNotNull(store::cachedAnime).filter { store.episode(it.id) > 0 }.take(6) }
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
private fun AnimeCompactCard(anime: Anime, onClick: () -> Unit) {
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

@Composable
private fun FavoritesPage(modifier: Modifier, repo: AniListRepository, store: WatchStore,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit) {
    var tab by rememberSaveable { mutableStateOf("Избранное") }
    var anime by remember { mutableStateOf<List<Anime>>(emptyList()) }
    var pending by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(tab, retry) {
        val ids = if (tab == "Избранное") store.favorites().sorted() else store.recentIds()
        anime = ids.mapNotNull(store::cachedAnime)
        pending = true; error = null
        try { anime = repo.byIds(ids).ifEmpty { anime } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (anime.isEmpty()) error = "Не удалось загрузить библиотеку" }
        finally { pending = false }
    }
    LaunchedEffect(anime, tab) {
        if (anime.isNotEmpty()) manager.prefetch(anime.take(3))
    }
    Column(modifier.fillMaxSize()) {
        Text("Библиотека", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Избранное", "История").forEach { option -> FilterChip(selected = tab == option, onClick = { tab = option },
                label = { Text(option) }, shape = RoundedCornerShape(8.dp), border = null,
                colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceOne, selectedContainerColor = Color.White,
                    selectedLabelColor = PageBg, labelColor = Color.White)) }
        }
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { LoadingSection("Загружаем библиотеку…") }
            error?.let { message -> item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(message) { retry++ } } }
            if (!pending && error == null && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                ErrorSection(if (tab == "История") "Здесь появятся просмотренные тайтлы." else "Сохраняйте интересные тайтлы кнопкой «В избранное».")
            }
            gridItems(anime, key = { it.id }) { item -> AnimeCompactCard(item) { onOpen(item) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailPage(modifier: Modifier, anime: Anime, repo: AniListRepository, source: KaaSource, store: WatchStore,
    manager: SourceDiscoveryManager, onBack: () -> Unit, onPlay: (Anime, KaaShow, Episode) -> Unit) {
    val discovery by remember(anime.id, manager) { manager.observe(anime.id) }.collectAsState()
    val candidates = discovery.shows
    val loadingShows = discovery.loading
    val sourceError = discovery.error
    var selectedKey by rememberSaveable(anime.id) { mutableStateOf("") }
    var selected by remember(anime.id) { mutableStateOf<KaaShow?>(null) }
    var episodes by remember(anime.id) { mutableStateOf<List<Episode>>(emptyList()) }
    var loadingEpisodes by remember(anime.id) { mutableStateOf(false) }
    var episodeError by remember(anime.id) { mutableStateOf<String?>(null) }
    var favorite by remember(anime.id) { mutableStateOf(store.isFavorite(anime.id)) }
    var details by remember(anime.id) { mutableStateOf(anime) }
    var retry by remember(anime.id) { mutableIntStateOf(0) }
    var episodeQuery by rememberSaveable(anime.id) { mutableStateOf("") }
    var detailsError by remember(anime.id) { mutableStateOf(false) }
    var sourceSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focus = LocalFocusManager.current
    LaunchedEffect(anime.id) { store.cacheAnime(anime) }
    LaunchedEffect(anime.id, retry) {
        try { details = repo.byId(anime.id) ?: anime; detailsError = false }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { detailsError = true }
    }
    var descriptionExpanded by remember(anime.id) { mutableStateOf(false) }
    val description = remember(details.synopsis) {
        details.synopsis.replace(
            Regex("\\s*\\(Source:\\s*[^)]*\\)\\s*$", RegexOption.IGNORE_CASE), ""
        ).trim()
    }

    LaunchedEffect(anime.id, retry) {
        if (retry == 0) manager.open(anime) else manager.retry(anime)
    }
    LaunchedEffect(candidates, selectedKey) {
        // Keep the user's selection while newly verified options arrive.
        selected = candidates.firstOrNull { it.provider + ":" + it.slug == selectedKey }
            ?: candidates.firstOrNull()
        if (selected != null && selectedKey.isEmpty())
            selectedKey = selected!!.provider + ":" + selected!!.slug
    }
    LaunchedEffect(selected?.provider, selected?.slug, retry) {
        val s = selected ?: return@LaunchedEffect
        loadingEpisodes = true; episodeError = null; episodes = emptyList()
        try { episodes = source.episodes(s) }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { episodeError = "Ошибка загрузки серий: ${e.message}" }
        finally { loadingEpisodes = false }
    }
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
                    FilledTonalIconButton(onClick = { store.cacheAnime(details); favorite = store.toggleFavorite(anime.id) },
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
                if (detailsError && description.isBlank()) TextButton(onClick = { retry++ }) { Text("Загрузить описание") }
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
            RetrySection(sourceError ?: "Сейчас нет подтверждённых видеопотоков для этого аниме.") { retry++ }
        }
        if (loadingEpisodes) item { LoadingSection("Получаем серии…") }
        if (!loadingEpisodes && selected != null && episodes.isEmpty()) item {
            RetrySection(episodeError ?: "Серии не найдены") { retry++ }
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
                    modifier = Modifier.clickable { selected = show; selectedKey = show.provider + ":" + show.slug; sourceSheet = false },
                    colors = ListItemDefaults.colors(containerColor = SurfaceOne))
            }
        }
    }
}

@Composable
private fun CatalogSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(2) {
            Column {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne))
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(38.dp).background(SurfaceTwo, CircleShape))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(.85f).height(14.dp).background(SurfaceOne, RoundedCornerShape(4.dp)))
                        Box(Modifier.fillMaxWidth(.6f).height(11.dp).background(SurfaceOne, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
private fun RetrySection(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        Text(message, color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRetry) {
            Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Повторить")
        }
    }
}

@Composable
private fun LoadingSection(label: String) {
    Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun ErrorSection(message: String) {
    Text(message, modifier = Modifier.fillMaxWidth().padding(23.dp), color = Muted, fontSize = 13.sp)
}

private fun statusLabel(status: String): String? = when (status) {
    "RELEASING" -> "Выходит"
    "FINISHED" -> "Завершено"
    "NOT_YET_RELEASED" -> "Ожидается"
    "HIATUS" -> "Приостановлено"
    "CANCELLED" -> "Отменено"
    else -> null
}

private val genreTranslations = mapOf(
    "Action" to "Экшен", "Adventure" to "Приключения",
    "Comedy" to "Комедия", "Drama" to "Драма",
    "Fantasy" to "Фэнтези", "Sci-Fi" to "Научная фантастика",
    "Romance" to "Романтика", "Slice of Life" to "Повседневность",
    "Mystery" to "Детектив", "Supernatural" to "Сверхъестественное",
    "Psychological" to "Психология", "Horror" to "Ужасы",
    "Sports" to "Спорт", "Music" to "Музыка", "Thriller" to "Триллер",
    "Mecha" to "Меха", "Mahou Shoujo" to "Девочки-волшебницы",
    "Ecchi" to "Этти"
)

private fun localizedGenre(genre: String): String = genreTranslations[genre] ?: genre

