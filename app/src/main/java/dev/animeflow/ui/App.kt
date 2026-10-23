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
fun AnimeFlowApp() {
    val context = LocalContext.current
    val container = (context.applicationContext as AnimeFlowApplication).container
    val appModel: AppViewModel = viewModel(factory = viewModelFactory {
        initializer { AppViewModel(createSavedStateHandle(), container) }
    })
    val navigation by appModel.navigation.collectAsStateWithLifecycle()
    val page = navigation.page
    val store = container.store
    val ready by store.ready.collectAsStateWithLifecycle()
    val storageError by store.storageError.collectAsStateWithLifecycle()
    if (!ready) {
        Column(Modifier.fillMaxSize().systemBarsPadding(), verticalArrangement = Arrangement.Center) {
            if (storageError == null) LoadingSection("Подготавливаем библиотеку…")
            else RetrySection(storageError!!) { store.retryStorage() }
        }
        return
    }
    if (storageError != null) AlertDialog(onDismissRequest = {},
        title = { Text("Не удалось сохранить данные") }, text = { Text(storageError!!) },
        confirmButton = { TextButton(onClick = { store.retryStorage() }) { Text("Повторить") } })
    val repo = container.catalog
    val kaa = container.sources
    val manager = container.discovery
    val libraryModel: LibraryViewModel = viewModel(factory = viewModelFactory {
        initializer { LibraryViewModel(createSavedStateHandle(), repo, store) }
    })
    val detailModel: DetailViewModel = viewModel(factory = viewModelFactory {
        initializer { DetailViewModel(createSavedStateHandle(), repo, kaa, manager, store, container.metrics) }
    })
    val savedPages = rememberSaveableStateHolder()
    var updateCheckRequest by remember { mutableIntStateOf(0) }
    val goBack = { appModel.back() }
    BackHandler(page !is Page.Home, onBack = goBack)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(page, lifecycleOwner) {
        fun updateBrowsing() = manager.setBrowsing(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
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
                NavigationBar(containerColor = PageBg, tonalElevation = 0.dp) {
                    NavigationBarItem(selected = page == Page.Home, onClick = { appModel.tab(Page.Home) },
                        icon = { Icon(Icons.Default.Home, null) }, label = { Text("Главная", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                    NavigationBarItem(selected = page == Page.Search, onClick = { appModel.tab(Page.Search) },
                        icon = { Icon(Icons.Default.Search, null) }, label = { Text("Поиск", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                    NavigationBarItem(selected = page == Page.Favorites, onClick = { appModel.tab(Page.Favorites) },
                        icon = { Icon(Icons.Default.VideoLibrary, null) }, label = { Text("Библиотека", fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = SurfaceTwo, selectedIconColor = Color.White))
                }
            }
        }
    ) { padding ->
        when (val current = page) {
            Page.Home -> savedPages.SaveableStateProvider("home") {
                val homeModel: CatalogViewModel = viewModel(key = "catalog-home", factory = viewModelFactory {
                    initializer { CatalogViewModel(createSavedStateHandle(), repo, false, container.metrics) }
                })
                HomePage(Modifier.padding(padding), homeModel, store, manager,
                    onOpen = appModel::open,
                    onCheckUpdates = { updateCheckRequest++ })
            }
            Page.Search -> savedPages.SaveableStateProvider("search") {
                val searchModel: CatalogViewModel = viewModel(key = "catalog-search", factory = viewModelFactory {
                    initializer { CatalogViewModel(createSavedStateHandle(), repo, true, container.metrics) }
                })
                HomePage(Modifier.padding(padding), searchModel, store, manager,
                    onOpen = appModel::open,
                    onCheckUpdates = { updateCheckRequest++ }, searchMode = true,
                    onBack = { appModel.tab(Page.Home) })
            }
            Page.Favorites -> FavoritesPage(Modifier.padding(padding), libraryModel, manager, onOpen = appModel::open)
            is Page.Detail -> savedPages.SaveableStateProvider("detail-${current.anime.id}") { DetailPage(Modifier.padding(padding), current.anime, detailModel, store,
                onBack = goBack, onPlay = appModel::play) }
            is Page.Player -> PlayerPage(Modifier.padding(padding), current.anime, current.show,
                current.episode, kaa, store, onBack = goBack,
                onEpisodeChange = appModel::next, metrics = container.metrics)
        }
    }
    UpdatePromptHost(updateCheckRequest)
}

