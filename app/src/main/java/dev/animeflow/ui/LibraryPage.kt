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
internal fun FavoritesPage(modifier: Modifier, model: LibraryViewModel,
    manager: SourceDiscoveryManager, onOpen: (Anime) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val tab = state.tab
    val anime = state.anime
    val pending = state.pending
    val error = state.error
    DisposableEffect(model) { model.activate(); onDispose { model.deactivate() } }
    LaunchedEffect(anime, tab) {
        if (anime.isNotEmpty()) manager.prefetch(anime.take(3))
    }
    Column(modifier.fillMaxSize()) {
        Text("Библиотека", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Избранное", "История").forEach { option -> FilterChip(selected = tab == option, onClick = { model.select(option) },
                label = { Text(option) }, shape = RoundedCornerShape(8.dp), border = null,
                colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceOne, selectedContainerColor = Color.White,
                    selectedLabelColor = PageBg, labelColor = Color.White)) }
        }
        LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (pending && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { LoadingSection("Загружаем библиотеку…") }
            error?.let { message -> item(span = { GridItemSpan(maxLineSpan) }) { RetrySection(message) { model.retry() } } }
            if (!pending && error == null && anime.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                ErrorSection(if (tab == "История") "Здесь появятся просмотренные тайтлы." else "Сохраняйте интересные тайтлы кнопкой «В избранное».")
            }
            gridItems(anime, key = { it.id }) { item -> AnimeCompactCard(item) { onOpen(item) } }
        }
    }
}

