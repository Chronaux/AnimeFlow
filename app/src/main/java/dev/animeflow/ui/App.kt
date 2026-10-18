package dev.animeflow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import dev.animeflow.update.UpdatePromptHost
import kotlinx.coroutines.delay

private sealed interface Page {
    data object Home : Page
    data object Favorites : Page
    data class Detail(val anime: Anime) : Page
    data class Player(val anime: Anime, val show: KaaShow, val episode: Episode) : Page
}

@Composable
fun AnimeFlowApp() {
    val context = LocalContext.current
    val repo = remember { AniListRepository(context.cacheDir) }
    val kaa = remember { KaaSource() }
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

    Scaffold(containerColor = PageBg,
        // Let the video occupy the whole window when system bars are hidden.
        contentWindowInsets = if (page is Page.Player) WindowInsets(0, 0, 0, 0)
            else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (page == Page.Home || page == Page.Favorites) {
                NavigationBar(containerColor = SurfaceOne) {
                    NavigationBarItem(selected = page == Page.Home, onClick = { page = Page.Home },
                        icon = { Icon(Icons.Default.Home, contentDescription = null) }, label = { Text("Обзор") })
                    NavigationBarItem(selected = page == Page.Favorites, onClick = { page = Page.Favorites },
                        icon = { Icon(Icons.Default.Bookmark, contentDescription = null) }, label = { Text("Избранное") })
                }
            }
        }
    ) { padding ->
        when (val current = page) {
            Page.Home -> savedPages.SaveableStateProvider("home") {
                HomePage(Modifier.padding(padding), repo,
                    onOpen = { detailOrigin = Page.Home; page = Page.Detail(it) },
                    onCheckUpdates = { updateCheckRequest++ })
            }
            Page.Favorites -> FavoritesPage(Modifier.padding(padding), repo, store,
                onOpen = { detailOrigin = Page.Favorites; page = Page.Detail(it) })
            is Page.Detail -> savedPages.SaveableStateProvider("detail-${current.anime.id}") { DetailPage(Modifier.padding(padding), current.anime, repo, kaa, store,
                onBack = goBack, onPlay = { show, ep -> page = Page.Player(current.anime, show, ep) }) }
            is Page.Player -> PlayerPage(Modifier.padding(padding), current.anime, current.show,
                current.episode, kaa, store, onBack = goBack,
                onEpisodeChange = { next -> page = Page.Player(current.anime, current.show, next) })
        }
    }
    UpdatePromptHost(updateCheckRequest)
}

@Composable
private fun Brand(onCheckUpdates: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Accent),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = PageBg)
        }
        Spacer(Modifier.width(10.dp))
        Text("Anime", fontWeight = FontWeight.Bold, fontSize = 23.sp, color = Color.White)
        Text("Flow", fontWeight = FontWeight.Bold, fontSize = 23.sp, color = Accent)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onCheckUpdates,
            modifier = Modifier.clip(RoundedCornerShape(13.dp)).background(SurfaceOne)) {
            Icon(Icons.Default.SystemUpdate, contentDescription = "Проверить обновления", tint = Accent)
        }
    }
}

@Composable
private fun HomePage(modifier: Modifier, repo: AniListRepository, onOpen: (Anime) -> Unit,
    onCheckUpdates: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("Тренды") }
    var anime by remember { mutableStateOf(repo.memoryDiscover(query, sort == "Популярное")) }
    var pending by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    val columns = (LocalConfiguration.current.screenWidthDp / 170).coerceIn(2, 4)
    var displayedKey by remember { mutableStateOf(query to sort) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(query, sort, refresh) {
        pending = true; error = null
        if (displayedKey != (query to sort)) { anime = emptyList(); displayedKey = query to sort }
        if (query.isNotBlank()) delay(300)
        anime = repo.cachedDiscover(query, sort == "Популярное")
        try { anime = repo.discover(query.trim(), popular = sort == "Популярное") }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { error = if (anime.isEmpty()) "Каталог недоступен: ${e.message}"
            else "Показан сохранённый каталог. Не удалось обновить данные." }
        finally { pending = false }
    }
    val gridAnime = if (query.isBlank()) anime.drop(1) else anime
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 26.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                Brand(onCheckUpdates)
                Spacer(Modifier.height(32.dp))
                Text("Твоя следующая история", fontSize = 29.sp,
                    fontWeight = FontWeight.Bold, lineHeight = 34.sp)
                Spacer(Modifier.height(7.dp))
                Text("Выбери, что посмотреть сегодня", color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(24.dp))
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Название аниме") },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Close, "Очистить поиск")
                    } }, shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = SurfaceOne,
                        focusedContainerColor = SurfaceOne,
                        unfocusedBorderColor = SurfaceTwo,
                        focusedBorderColor = Accent
                    ))
                Spacer(Modifier.height(17.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Тренды", "Популярное").forEach { option ->
                        FilterChip(selected = sort == option, onClick = { sort = option },
                            label = { Text(option) }, shape = RoundedCornerShape(12.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = SurfaceOne, labelColor = Muted,
                                selectedContainerColor = Accent, selectedLabelColor = PageBg
                            ))
                    }
                }
            }
        }
        if (pending && anime.isEmpty()) item { CatalogSkeleton() }
        else if (pending) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) }
        error?.let { message -> item { RetrySection(message) { refresh++ } } }
        if (!pending && error == null && anime.isEmpty()) item { ErrorSection("Ничего не найдено") }
        if (query.isBlank() && anime.isNotEmpty()) {
            item { FeaturedAnime(anime.first(), onClick = { onOpen(anime.first()) }) }
        }
        if (gridAnime.isNotEmpty()) {
            item {
                Text(if (query.isNotBlank()) "Результаты поиска"
                    else if (sort == "Тренды") "В тренде" else "Популярное",
                    modifier = Modifier.padding(start = 20.dp, top = 28.dp, bottom = 16.dp),
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            items(gridAnime.chunked(columns), key = { row -> row.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { item -> AnimeTile(item, Modifier.weight(1f), onClick = { onOpen(item) }) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun FeaturedAnime(anime: Anime, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(242.dp).padding(horizontal = 20.dp)
        .clip(RoundedCornerShape(24.dp)).background(SurfaceOne).clickable(onClick = onClick)) {
        AsyncImage(model = anime.banner.ifEmpty { anime.cover }, contentDescription = anime.title,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            Color.Black.copy(alpha = .04f), Color.Black.copy(alpha = .26f),
            PageBg.copy(alpha = .98f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Text("В ЦЕНТРЕ ВНИМАНИЯ", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                color = Accent, letterSpacing = 1.sp)
            Spacer(Modifier.height(8.dp))
            Text(anime.title, fontWeight = FontWeight.Bold, fontSize = 23.sp, maxLines = 2,
                lineHeight = 27.sp, overflow = TextOverflow.Ellipsis)
            val facts = listOfNotNull(
                anime.year?.toString(),
                anime.rating?.let { "★ ${"%.1f".format(it / 10.0)}" },
                anime.episodes?.let { "$it сер." }
            )
            if (facts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(facts.joinToString("   ·   "), fontSize = 12.sp,
                    color = Color.White.copy(alpha = .88f))
            }
        }
    }
}

@Composable
private fun AnimeTile(anime: Anime, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(15.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(.75f).clip(RoundedCornerShape(15.dp)).background(SurfaceTwo)) {
            AsyncImage(model = anime.cover, contentDescription = anime.title,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            anime.rating?.let { score ->
                Text("★ ${"%.1f".format(score / 10.0)}", fontSize = 12.sp, color = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(9.dp)
                        .clip(RoundedCornerShape(9.dp)).background(Color.Black.copy(alpha = .76f))
                        .padding(horizontal = 8.dp, vertical = 5.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(anime.title, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 2,
            minLines = 2, lineHeight = 19.sp, overflow = TextOverflow.Ellipsis)
        val facts = listOfNotNull(anime.year?.toString(), anime.episodes?.let { "$it сер." })
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "),
            color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun FavoritesPage(modifier: Modifier, repo: AniListRepository, store: WatchStore,
    onOpen: (Anime) -> Unit) {
    var anime by remember { mutableStateOf<List<Anime>>(emptyList()) }
    var pending by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(retry) {
        pending = true; error = null
        try { anime = repo.byIds(store.favorites().sorted()) }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { error = "Не удалось загрузить избранное: ${e.message}" }
        finally { pending = false }
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        item { Text("Избранное", fontSize = 28.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 26.dp)) }
        if (pending) item { LoadingSection("Загружаем сохранённые тайтлы...") }
        error?.let { message -> item { RetrySection(message) { retry++ } } }
        if (!pending && error == null && anime.isEmpty()) item { ErrorSection("Пока пусто. Открой аниме и нажми на закладку.") }
        items(anime) { item ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = item.cover, contentDescription = null,
                    modifier = Modifier.size(width = 70.dp, height = 94.dp).clip(RoundedCornerShape(11.dp)),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(item.title, fontWeight = FontWeight.Bold)
                    item.year?.let { Text(it.toString(), color = Muted, fontSize = 12.sp) }
                }
            }
            HorizontalDivider(color = SurfaceTwo)
        }
    }
}

@Composable
private fun DetailPage(modifier: Modifier, anime: Anime, repo: AniListRepository, source: KaaSource, store: WatchStore,
    onBack: () -> Unit, onPlay: (KaaShow, Episode) -> Unit) {
    var candidates by remember(anime.id) { mutableStateOf<List<KaaShow>>(emptyList()) }
    var selectedKey by rememberSaveable(anime.id) { mutableStateOf("") }
    var selected by remember(anime.id) { mutableStateOf<KaaShow?>(null) }
    var episodes by remember(anime.id) { mutableStateOf<List<Episode>>(emptyList()) }
    var loadingShows by remember(anime.id) { mutableStateOf(true) }
    var loadingEpisodes by remember(anime.id) { mutableStateOf(false) }
    var sourceError by remember(anime.id) { mutableStateOf<String?>(null) }
    var favorite by remember(anime.id) { mutableStateOf(store.isFavorite(anime.id)) }
    var details by remember(anime.id) { mutableStateOf(anime) }
    var retry by remember(anime.id) { mutableIntStateOf(0) }
    var episodeQuery by rememberSaveable(anime.id) { mutableStateOf("") }
    var detailsError by remember(anime.id) { mutableStateOf(false) }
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
        loadingShows = true
        sourceError = null
        candidates = emptyList()
        try {
            source.discoverAvailable(anime) { verified ->
                candidates = (candidates + verified)
                    .distinctBy { it.provider + ":" + it.slug }
                    .sortedWith(compareByDescending<KaaShow> { it.hasEnglishSubs }
                        .thenBy { it.latencyMs ?: Long.MAX_VALUE })
                // Keep the viewer's selection stable as more sources arrive.
                if (selected == null && (selectedKey.isEmpty() || selectedKey == verified.provider + ":" + verified.slug)) {
                    selected = verified; selectedKey = verified.provider + ":" + verified.slug
                }
            }
            if (selected == null) candidates.firstOrNull()?.let {
                selected = it; selectedKey = it.provider + ":" + it.slug
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            sourceError = "Не удалось проверить видеосерверы. Попробуйте позднее."
        } finally { loadingShows = false }
    }
    LaunchedEffect(selected?.provider, selected?.slug, retry) {
        val s = selected ?: return@LaunchedEffect
        loadingEpisodes = true; sourceError = null; episodes = emptyList()
        try { episodes = source.episodes(s) }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) { sourceError = "Ошибка загрузки серий: ${e.message}" }
        finally { loadingEpisodes = false }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Box(Modifier.fillMaxWidth().height(250.dp).background(SurfaceOne)) {
                AsyncImage(model = anime.banner.ifBlank { anime.cover }, contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                    Color.Black.copy(alpha = .25f), Color.Transparent,
                    PageBg.copy(alpha = .98f)))))
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
                    .clip(RoundedCornerShape(100)).background(PageBg.copy(alpha = .70f))) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад")
                }
                IconButton(onClick = { favorite = store.toggleFavorite(anime.id) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                        .clip(RoundedCornerShape(100)).background(PageBg.copy(alpha = .70f))) {
                    Icon(if (favorite) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        "Избранное", tint = Accent)
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(anime.title, fontSize = 27.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp)
                if (anime.romajiTitle.isNotBlank() && anime.romajiTitle != anime.title)
                    Text(anime.romajiTitle, color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                val facts = listOfNotNull(
                    anime.year?.toString(),
                    anime.rating?.let { "★ ${"%.1f".format(it / 10.0)}" },
                    anime.episodes?.let { "$it сер." }
                )
                if (facts.isNotEmpty()) Text(facts.joinToString("   ·   "),
                    color = Accent, fontSize = 13.sp)
                if (anime.genres.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(anime.genres.take(4).joinToString("   ·   ") { localizedGenre(it) },
                        fontSize = 12.sp, color = Muted)
                }
                if (description.isNotBlank()) {
                    Spacer(Modifier.height(25.dp))
                    Text("Описание", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(9.dp))
                    Text(description, color = Color(0xFFCDD6E5),
                        fontSize = 14.sp, lineHeight = 22.sp,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 6,
                        overflow = TextOverflow.Ellipsis)
                    if (description.length > 300) {
                        TextButton(onClick = { descriptionExpanded = !descriptionExpanded },
                            contentPadding = PaddingValues(0.dp)) {
                            Text(if (descriptionExpanded) "Свернуть" else "Читать полностью")
                        }
                    }
                }
                if (detailsError && description.isBlank()) TextButton(onClick = { retry++ }) {
                    Text("Загрузить описание повторно")
                }
                Spacer(Modifier.height(28.dp))
                Text("Смотреть", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (loadingShows) item {
            LoadingSection(if (candidates.isEmpty()) "Ищем доступные потоки..." else "Проверяем остальные источники...")
        }
        if (!loadingShows && candidates.isEmpty()) item {
            RetrySection(sourceError ?: "Сейчас нет подтверждённых видеопотоков для этого аниме.") {
                source.invalidate(anime.id); retry++
            }
        }
        if (candidates.isNotEmpty()) {
            item {
                Text(if (candidates.size == 1) "Доступный источник" else "Источники просмотра",
                    color = Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    fontSize = 13.sp)
            }
            items(candidates, key = { it.provider + ":" + it.slug }) { show ->
                val chosen = selected?.slug == show.slug && selected?.provider == show.provider
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (chosen) Accent.copy(alpha = .12f) else SurfaceOne)
                    .border(1.dp, if (chosen) Accent.copy(alpha = .5f) else SurfaceTwo, RoundedCornerShape(18.dp))
                    .clickable { selected = show; selectedKey = show.provider + ":" + show.slug }.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = chosen, onClick = { selected = show; selectedKey = show.provider + ":" + show.slug })
                    Spacer(Modifier.width(5.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (show.provider == "kaa") "KAA · ${show.title}"
                            else AnivexaSource.name(show.provider.removePrefix("anivexa:")),
                            fontSize = 14.sp, maxLines = 2)
                        val details = listOfNotNull(
                            show.year?.toString(),
                            show.originalTitle.takeIf { it.isNotBlank() && it != show.title }
                        )
                        if (details.isNotEmpty()) Text(details.joinToString(" · "),
                            color = Muted, fontSize = 11.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(
                            show.latencyMs?.let { "Поток проверен · ${it} мс" + if (show.hasEnglishSubs) " · EN soft-subs" else "" }
                                ?: "Поток проверен",
                            color = Accent, fontSize = 11.sp
                        )
                    }
                }
            }
        }
        if (loadingEpisodes) item { LoadingSection("Получаем серии...") }
        if (!loadingEpisodes && selected != null && episodes.isEmpty()) item {
            RetrySection(sourceError ?: "Серии не найдены") { source.invalidate(anime.id); retry++ }
        }
        if (episodes.isNotEmpty()) {
            item {
                Text("Серии · ${episodes.size}", fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, top = 25.dp, bottom = 10.dp))
            }
            if (episodes.size > 24) item {
                OutlinedTextField(value = episodeQuery, onValueChange = { episodeQuery = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    placeholder = { Text("Номер или название серии") }, singleLine = true,
                    shape = RoundedCornerShape(16.dp), leadingIcon = { Icon(Icons.Default.Search, null) })
            }
            items(episodes.filter { episodeQuery.isBlank() || it.number.toString().contains(episodeQuery) ||
                it.title.contains(episodeQuery, true) }, key = { it.slug }) { ep ->
                Row(Modifier.fillMaxWidth().clickable { selected?.let { onPlay(it, ep) } }
                    .padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 62.dp, height = 52.dp).clip(RoundedCornerShape(13.dp))
                        .background(SurfaceTwo), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Accent)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Серия ${ep.number}", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        if (ep.title.isNotBlank()) Text(ep.title, color = Muted, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (store.episode(anime.id) == ep.number) {
                        Text("Продолжить", color = Accent, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogSkeleton() {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(24.dp)).background(SurfaceOne))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) { Box(Modifier.weight(1f).height(230.dp).clip(RoundedCornerShape(16.dp)).background(SurfaceOne)) }
        }
        LoadingSection("Загружаем каталог...")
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

