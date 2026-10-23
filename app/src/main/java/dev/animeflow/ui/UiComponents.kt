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
internal fun CatalogSkeleton() {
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
internal fun RetrySection(message: String, onRetry: () -> Unit) {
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
internal fun LoadingSection(label: String) {
    Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Muted, fontSize = 13.sp)
    }
}

@Composable
internal fun ErrorSection(message: String) {
    Text(message, modifier = Modifier.fillMaxWidth().padding(23.dp), color = Muted, fontSize = 13.sp)
}

internal fun statusLabel(status: String): String? = when (status) {
    "RELEASING" -> "Выходит"
    "FINISHED" -> "Завершено"
    "NOT_YET_RELEASED" -> "Ожидается"
    "HIATUS" -> "Приостановлено"
    "CANCELLED" -> "Отменено"
    else -> null
}

internal val genreTranslations = mapOf(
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

internal fun localizedGenre(genre: String): String = genreTranslations[genre] ?: genre

