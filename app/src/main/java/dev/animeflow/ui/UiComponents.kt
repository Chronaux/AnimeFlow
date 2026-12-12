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
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth().height(222.dp).background(SurfaceOne, RadiusLarge))
        repeat(2) {
            Row(Modifier.fillMaxWidth().background(SurfaceOne, RadiusMedium).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.width(92.dp).aspectRatio(2f / 3f).background(SurfaceTwo, RadiusSmall))
                Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    listOf(.35f, .9f, .65f, .48f).forEach { length ->
                        Box(Modifier.fillMaxWidth(length).height(12.dp).background(SurfaceTwo, RadiusSmall))
                    }
                }
            }
        }
    }
}

@Composable
internal fun RetrySection(message: String, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp).background(SurfaceOne, RadiusMedium)
        .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Default.CloudOff, null, tint = Warning, modifier = Modifier.size(22.dp))
        Text(message, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onRetry) { Text("Повторить") }
    }
}

@Composable
internal fun LoadingSection(label: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Accent, trackColor = SurfaceTwo, strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun ErrorSection(message: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StateArtwork(Icons.Default.SearchOff, Modifier.size(190.dp, 104.dp))
        Text(message, color = Ink, style = MaterialTheme.typography.titleMedium)
        Text("Попробуйте другое название", color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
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
