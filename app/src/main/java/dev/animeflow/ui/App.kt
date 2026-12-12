package dev.animeflow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import dev.animeflow.data.*
import dev.animeflow.player.PlayerPage
import dev.animeflow.player.PlayerViewModel
import dev.animeflow.update.UpdatePromptHost
import kotlinx.coroutines.flow.*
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
fun AnimeFlowApp() {
    val context = LocalContext.current
    val container = (context.applicationContext as AnimeFlowApplication).container
    val appModel: AppViewModel = viewModel(factory = viewModelFactory {
        initializer { AppViewModel(createSavedStateHandle(), container) }
    })
    val navigation by appModel.navigation.collectAsStateWithLifecycle()
    val resuming by appModel.resuming.collectAsStateWithLifecycle()
    val page = navigation.page
    val mini = navigation.mini != null
    val store = container.store
    val ready by store.ready.collectAsStateWithLifecycle()
    val storageError by store.storageError.collectAsStateWithLifecycle()
    if (!ready) {
        Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            FlowMark(Modifier.size(96.dp, 72.dp))
            if (storageError == null) LinearProgressIndicator(Modifier.width(90.dp).padding(top = 24.dp).height(3.dp),
                color = Accent, trackColor = SurfaceTwo)
            else RetrySection(storageError!!) { store.retryStorage() }
        }
        return
    }
    if (storageError != null) AlertDialog(onDismissRequest = {},
        icon = { Icon(Icons.Default.ErrorOutline, null, tint = Warning) },
        title = { Text("Не удалось сохранить данные") }, text = { Text(storageError!!) },
        confirmButton = { TextButton(onClick = { store.retryStorage() }) { Text("Повторить") } })
    val repo = container.catalog
    val resolver = container.sources
    val manager = container.discovery
    LaunchedEffect(page, mini) {
        if (page == Page.Home && !mini) {
            kotlinx.coroutines.delay(750)
            val snapshot = store.snapshot.value
            val ids = (store.recentIds() + store.favorites()).distinct()
                .filter { snapshot.anime[it]?.status != "FINISHED" }.take(50)
            try { repo.byIds(ids).forEach(store::cacheAnime) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { /* Keep saved cards offline. */ }
        }
    }
    val libraryModel: LibraryViewModel = viewModel(factory = viewModelFactory {
        initializer { LibraryViewModel(createSavedStateHandle(), repo, store) }
    })
    val detailModel: DetailViewModel = viewModel(factory = viewModelFactory {
        initializer { DetailViewModel(createSavedStateHandle(), repo, resolver, manager, store, container.metrics) }
    })
    val savedPages = rememberSaveableStateHolder()
    var updateCheckRequest by remember { mutableIntStateOf(0) }
    val goBack = { appModel.back() }
    BackHandler(page !is Page.Home, onBack = goBack)
    resuming?.let { anime ->
        BackHandler(onBack = appModel::cancelResume)
        // Avoid flashing a dialog when the episode list is already cached.
        var waiting by remember(anime.id) { mutableStateOf(false) }
        LaunchedEffect(anime.id) { kotlinx.coroutines.delay(300); waiting = true }
        if (waiting) AlertDialog(onDismissRequest = appModel::cancelResume,
            title = { Text(anime.title, maxLines = 2) },
            text = { LoadingSection("Ищем серию…") },
            confirmButton = { TextButton(onClick = appModel::cancelResume) { Text("Отмена") } },
            dismissButton = { TextButton(onClick = { appModel.open(anime) }) { Text("К тайтлу") } })
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(page, mini, lifecycleOwner) {
        fun updateBrowsing() = manager.setBrowsing(
            !mini && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                (page == Page.Home || page == Page.Search || page == Page.Favorites))
        updateBrowsing()
        val observer = LifecycleEventObserver { _, _ -> updateBrowsing() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); manager.setBrowsing(false) }
    }

    Scaffold(containerColor = PageBg,
        // Let the video occupy the whole window when system bars are hidden.
        contentWindowInsets = if (page is Page.Player) WindowInsets(0, 0, 0, 0)
            else ScaffoldDefaults.contentWindowInsets,
        bottomBar = {
            if (page == Page.Home || page == Page.Favorites || page == Page.Search) {
                CatalogNavigation(page, appModel::tab)
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val content = if (mini) Modifier.padding(bottom = 78.dp) else Modifier
            if (page !is Page.Player) CatalogTransition(page) { current ->
                when (current) {
                    Page.Home -> savedPages.SaveableStateProvider("home") {
                        val homeModel: CatalogViewModel = viewModel(key = "catalog-home", factory = viewModelFactory {
                            initializer { CatalogViewModel(createSavedStateHandle(), repo, false, container.metrics) }
                        })
                        HomePage(content, homeModel, store, manager,
                            onOpen = appModel::open, onResume = appModel::resume,
                            onCheckUpdates = { updateCheckRequest++ })
                    }
                    Page.Search -> savedPages.SaveableStateProvider("search") {
                        val searchModel: CatalogViewModel = viewModel(key = "catalog-search", factory = viewModelFactory {
                            initializer { CatalogViewModel(createSavedStateHandle(), repo, true, container.metrics) }
                        })
                        HomePage(content, searchModel, store, manager,
                            onOpen = appModel::open,
                            onCheckUpdates = { updateCheckRequest++ }, searchMode = true,
                            onBack = { appModel.tab(Page.Home) })
                    }
                    Page.Favorites -> savedPages.SaveableStateProvider("library") {
                        FavoritesPage(content, libraryModel, manager,
                            onOpen = appModel::open, onBrowse = { appModel.tab(Page.Home) })
                    }
                    is Page.Detail -> savedPages.SaveableStateProvider("detail-${current.anime.id}") { DetailPage(content, current.anime, detailModel, store,
                        onBack = goBack, onPlay = appModel::play, onRelated = appModel::open) }
                    is Page.Player -> Unit
                }
            }
            // Keep the session at a single composition site when changing tabs or collapsing.
            navigation.player?.let { current ->
                val playerModel: PlayerViewModel = viewModel(factory = viewModelFactory {
                    initializer { PlayerViewModel(context.applicationContext, resolver, store, container.metrics) }
                })
                PlayerPage(Modifier.align(Alignment.BottomCenter), current.anime, current.show,
                    current.episode, playerModel, store, onBack = goBack, onEpisodeChange = appModel::next,
                    mini = mini, onMinimize = appModel::minimize, onExpand = appModel::expand,
                    onCloseMini = appModel::dismissMini)
            }
        }
    }
    UpdatePromptHost(updateCheckRequest, automaticPromptAllowed = navigation.player == null && resuming == null)
}

@Composable
private fun CatalogNavigation(page: Page, navigate: (Page) -> Unit) {
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = Selection,
        unselectedIconColor = Muted, unselectedTextColor = Muted)
    Column {
        HorizontalDivider(color = Hairline, thickness = .5.dp)
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
            listOf(Page.Home, Page.Search, Page.Favorites).forEach { tab ->
                val selected = page == tab
                val label = when (tab) { Page.Home -> "Главная"; Page.Search -> "Поиск"; else -> "Библиотека" }
                val icon = when (tab) {
                    Page.Home -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
                    Page.Search -> Icons.Outlined.Search
                    else -> if (selected) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary
                }
                NavigationBarItem(selected = selected, onClick = { navigate(tab) }, icon = { Icon(icon, null) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }, colors = colors)
            }
        }
    }
}
