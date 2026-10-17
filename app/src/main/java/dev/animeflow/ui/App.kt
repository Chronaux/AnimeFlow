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
    val repo = remember { AniListRepository() }
    val kaa = remember { KaaSource() }
    val store = remember { WatchStore(context.applicationContext) }
    var page by remember { mutableStateOf<Page>(Page.Home) }
    var updateCheckRequest by remember { mutableIntStateOf(0) }
    val goBack = {
        page = when (val p = page) {
            is Page.Player -> Page.Detail(p.anime)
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
            Page.Home -> HomePage(Modifier.padding(padding), repo,
                onOpen = { page = Page.Detail(it) },
                onCheckUpdates = { updateCheckRequest++ })
            Page.Favorites -> FavoritesPage(Modifier.padding(padding), repo, store,
                onOpen = { page = Page.Detail(it) })
            is Page.Detail -> DetailPage(Modifier.padding(padding), current.anime, kaa, store,
                onBack = goBack, onPlay = { show, ep -> page = Page.Player(current.anime, show, ep) })
            is Page.Player -> PlayerPage(Modifier.padding(padding), current.anime, current.show,
                current.episode, kaa, store, onBack = goBack)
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
        IconButton(onClick = onCheckUpdates) {
            Icon(Icons.Default.SystemUpdate, contentDescription = "Проверить обновления", tint = Muted)
        }
        Text("BETA 0.1.3", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun HomePage(modifier: Modifier, repo: AniListRepository, onOpen: (Anime) -> Unit,
    onCheckUpdates: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Тренды") }
    var anime by remember { mutableStateOf<List<Anime>>(emptyList()) }
    var pending by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query, sort) {
        delay(if (query.isNotBlank()) 400 else 80)
        pending = true; error = null
        try { anime = repo.discover(query.trim(), popular = sort == "Популярное") }
        catch (e: Exception) { anime = emptyList(); error = "Каталог недоступен: ${e.message}" }
        finally { pending = false }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 26.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                Brand(onCheckUpdates)
                Spacer(Modifier.height(26.dp))
                Text("Твоя следующая история", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("Оригинальная озвучка · English subtitles", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(20.dp))
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Поиск аниме...") }, shape = RoundedCornerShape(18.dp))
                Spacer(Modifier.height(17.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Тренды", "Популярное").forEach { option ->
                        FilterChip(selected = sort == option, onClick = { sort = option },
                            label = { Text(option) })
                    }
                }
            }
        }
        if (pending) item { LoadingSection("Загружаем каталог AniList...") }
        error?.let { message -> item { ErrorSection(message) } }
        if (!pending && error == null && anime.isEmpty()) item { ErrorSection("Ничего не найдено") }
        if (query.isBlank() && anime.isNotEmpty()) {
            item { FeaturedAnime(anime.first(), onClick = { onOpen(anime.first()) }) }
        }
        if (anime.isNotEmpty()) {
            item {
                Text(if (query.isBlank()) "Выбор сообщества" else "Результаты поиска",
                    modifier = Modifier.padding(start = 20.dp, top = 26.dp, bottom = 16.dp),
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            items(anime.chunked(2)) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { item -> AnimeTile(item, Modifier.weight(1f), onClick = { onOpen(item) }) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FeaturedAnime(anime: Anime, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(228.dp).padding(horizontal = 20.dp)
        .clip(RoundedCornerShape(23.dp)).background(SurfaceOne).clickable(onClick = onClick)) {
        AsyncImage(model = anime.banner.ifEmpty { anime.cover }, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,
            PageBg.copy(alpha = 0.97f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Text("НА ПИКЕ ПОПУЛЯРНОСТИ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Accent)
            Spacer(Modifier.height(6.dp))
            Text(anime.title, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 2,
                lineHeight = 24.sp, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text("${anime.year ?: "—"}  ·  ${anime.rating?.let { "${it / 10f}/10" } ?: "Без оценки"}  ·  Смотреть серии",
                fontSize = 12.sp, color = Color.White.copy(alpha = 0.86f))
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
        Text(anime.title, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 2,
            minLines = 2, lineHeight = 17.sp, overflow = TextOverflow.Ellipsis)
        Text("${anime.year ?: "—"}  ·  ${anime.episodes?.let { "$it сер." } ?: "Аниме"}",
            color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun FavoritesPage(modifier: Modifier, repo: AniListRepository, store: WatchStore,
    onOpen: (Anime) -> Unit) {
    var anime by remember { mutableStateOf<List<Anime>>(emptyList()) }
    var pending by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        pending = true
        anime = store.favorites().sorted().mapNotNull { id -> runCatching { repo.byId(id) }.getOrNull() }
        pending = false
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        item { Text("Избранное", fontSize = 28.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 26.dp)) }
        if (pending) item { LoadingSection("Загружаем сохранённые тайтлы...") }
        if (!pending && anime.isEmpty()) item { ErrorSection("Пока пусто. Открой аниме и нажми на закладку.") }
        items(anime) { item ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = item.cover, contentDescription = null,
                    modifier = Modifier.size(width = 70.dp, height = 94.dp).clip(RoundedCornerShape(11.dp)),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.width(14.dp))
                Column { Text(item.title, fontWeight = FontWeight.Bold); Text("${item.year ?: "—"} · AniList",
                    color = Muted, fontSize = 12.sp) }
            }
            HorizontalDivider(color = SurfaceTwo)
        }
    }
}

@Composable
private fun DetailPage(modifier: Modifier, anime: Anime, source: KaaSource, store: WatchStore,
    onBack: () -> Unit, onPlay: (KaaShow, Episode) -> Unit) {
    var candidates by remember(anime.id) { mutableStateOf<List<KaaShow>>(emptyList()) }
    var selected by remember(anime.id) { mutableStateOf<KaaShow?>(null) }
    var episodes by remember(anime.id) { mutableStateOf<List<Episode>>(emptyList()) }
    var loadingShows by remember(anime.id) { mutableStateOf(true) }
    var loadingEpisodes by remember(anime.id) { mutableStateOf(false) }
    var sourceError by remember(anime.id) { mutableStateOf<String?>(null) }
    var favorite by remember(anime.id) { mutableStateOf(store.isFavorite(anime.id)) }

    LaunchedEffect(anime.id) {
        loadingShows = true; sourceError = null
        try { candidates = source.search(anime) }
        catch (e: Exception) { sourceError = "Не удалось найти источник: ${e.message}" }
        finally { loadingShows = false }
    }
    LaunchedEffect(selected?.slug) {
        val s = selected ?: return@LaunchedEffect
        loadingEpisodes = true; sourceError = null; episodes = emptyList()
        try { episodes = source.episodes(s) }
        catch (e: Exception) { sourceError = "Ошибка загрузки серий: ${e.message}" }
        finally { loadingEpisodes = false }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            Box(Modifier.fillMaxWidth().height(250.dp).background(SurfaceOne)) {
                AsyncImage(model = anime.banner.ifBlank { anime.cover }, contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                    Color.Black.copy(alpha = .40f), PageBg.copy(alpha = .9f)))))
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
                Text("${anime.year ?: "—"}   ·   ${anime.rating?.let { "★ ${it / 10.0}" } ?: "Без оценки"}   ·   ${anime.episodes?.let { "$it сер." } ?: "TV / Movie"}",
                    color = Accent, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                if (anime.synopsis.isNotBlank()) Text(anime.synopsis, color = Color(0xFFCDD6E5),
                    fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(10.dp))
                Text(anime.genres.take(4).joinToString("  ·  "), fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(27.dp))
                Text("Источник воспроизведения", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("KAA · оригинальная дорожка / English subtitles", fontSize = 12.sp, color = Muted)
            }
        }
        if (loadingShows) item { LoadingSection("Ищем совпадения на KAA...") }
        if (!loadingShows && candidates.isEmpty()) item {
            ErrorSection("KAA не вернул подходящих тайтлов. ${sourceError.orEmpty()}")
        }
        if (!loadingShows && candidates.isNotEmpty()) {
            item {
                Text("Выбери правильный тайтл на KAA (совпадение не гарантировано):",
                    color = Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), fontSize = 12.sp)
            }
            items(candidates.take(7)) { show ->
                val chosen = selected?.slug == show.slug
                Row(Modifier.fillMaxWidth().clickable { selected = show }
                    .padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = chosen, onClick = { selected = show })
                    Spacer(Modifier.width(5.dp))
                    Column(Modifier.weight(1f)) {
                        Text(show.title, fontSize = 14.sp, maxLines = 2)
                        Text("KAA · ${show.year ?: "—"} · сходство ${show.score}%",
                            color = Muted, fontSize = 11.sp)
                    }
                }
            }
        }
        if (loadingEpisodes) item { LoadingSection("Получаем серии...") }
        if (!loadingEpisodes && selected != null && episodes.isEmpty()) item {
            ErrorSection(sourceError ?: "Серии не найдены")
        }
        if (episodes.isNotEmpty()) {
            item {
                Text("Серии · ${episodes.size}", fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, top = 25.dp, bottom = 10.dp))
            }
            items(episodes) { ep ->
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
