package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.data.*
import kotlinx.coroutines.flow.*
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

