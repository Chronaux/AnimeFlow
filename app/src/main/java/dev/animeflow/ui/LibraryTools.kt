package dev.animeflow.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.animeflow.data.*
import dev.animeflow.player.SegmentCache
import dev.animeflow.ui.state.LibraryViewModel
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun LibraryTools(model: LibraryViewModel, snapshot: WatchSnapshot, sort: Int, onSort: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    val store = model.store
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    fun message(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val bytes = store.exportJson()
                    checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                }
                message("Копия сохранена")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("Не удалось сохранить копию") }
        }
    }
    val restoreFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.readBackup({
            checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                val data = ByteArrayOutputStream()
                val buffer = ByteArray(16384)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    require(data.size() + read <= LibraryArchive.LIMIT)
                    data.write(buffer, 0, read)
                }
                data.toString("UTF-8")
            }
        }) { ok -> message(if (ok) "Библиотека восстановлена" else "Ошибка чтения или неверный формат копии") }
    }
    Box {
        IconButton(onClick = { sorting = true }) { Icon(Icons.Default.Sort, "Сортировка") }
        DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
            listOf("По умолчанию", "По названию", "По моей оценке").forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { onSort(index); sorting = false },
                    trailingIcon = { if (index == sort) Icon(Icons.Default.Check, null) })
            }
        }
    }
    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Данные и настройки") }
    if (menu) AlertDialog(onDismissRequest = { menu = false }, title = { Text("Данные и настройки") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val completed = remember(snapshot.progress) { snapshot.progress.values.count { it.completed } }
                val minutes = remember(snapshot.progress, snapshot.anime) { snapshot.progress.values.sumOf { row ->
                    if (row.completed) (snapshot.anime[row.animeId]?.durationMinutes ?: 0).toLong() else row.positionMs / 60_000
                } }
                Text("Просмотрено серий · $completed")
                Text("По длительности и позициям · ≈ ${minutes / 60} ч ${minutes % 60} мин", color = Muted)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Разделы главной")
                val profile = snapshot.profile
                profile.sections.forEachIndexed { index, section ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(section !in profile.hidden, onCheckedChange = { visible ->
                            store.profile { it.copy(hidden = if (visible) it.hidden - section else it.hidden + section) }
                        })
                        Text(section.label, Modifier.weight(1f))
                        IconButton(enabled = index > 0, onClick = {
                            store.profile { it.copy(sections = it.sections.toMutableList().apply {
                                java.util.Collections.swap(this, index, index - 1)
                            }) }
                        }) { Icon(Icons.Default.KeyboardArrowUp, "Поднять раздел") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Размывать кадры непросмотренных серий", Modifier.weight(1f))
                    Switch(profile.blur, onCheckedChange = { enabled -> store.profile { it.copy(blur = enabled) } })
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { export.launch("AnimeFlow-backup.json") }) { Text("Сохранить копию JSON") }
                TextButton(onClick = { restore = true }) { Text("Восстановить из копии") }
                TextButton(onClick = {
                    scope.launch {
                        try {
                            SegmentCache.clear()
                            withContext(Dispatchers.IO) { EpisodeArt.clear() }
                            message("Кеш видео и превью очищен")
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { message("Не удалось полностью очистить кеш") }
                    }
                }) { Text("Очистить кеш видео и превью") }
            }
        },
        confirmButton = { TextButton(onClick = { menu = false }) { Text("Готово") } })
    if (restore) AlertDialog(onDismissRequest = { restore = false }, title = { Text("Восстановить библиотеку?") },
        text = { Text("Ваш прогресс, оценки и избранное сохранятся. Недостающие записи добавятся из копии. Настройки плеера и главной заменятся настройками из файла.") },
        confirmButton = { TextButton(onClick = { restore = false; restoreFile.launch(arrayOf("application/json", "text/plain")) }) { Text("Выбрать файл") } },
        dismissButton = { TextButton(onClick = { restore = false }) { Text("Отмена") } })
}

@Composable
internal fun ShelfControl(anime: Anime, store: WatchStore, snapshot: WatchSnapshot) {
    var open by remember(anime.id) { mutableStateOf(false) }
    val shelf = snapshot.shelf(anime.id)
    val rating = snapshot.profile.ratings[anime.id]
    TextButton(onClick = { open = true }) {
        Icon(Icons.Default.PlaylistAdd, null)
        Spacer(Modifier.width(8.dp))
        Text((shelf?.label ?: "В библиотеку") + (rating?.let { "  ·  ★ $it/10" } ?: "  ·  Оценить"))
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Моя библиотека") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (listOf<Shelf?>(null) + Shelf.entries).forEach { option ->
                    Row(Modifier.fillMaxWidth().clickable {
                        store.cacheAnime(anime)
                        store.profile { p -> p.copy(shelves = if (option == null) p.shelves - anime.id else p.shelves + (anime.id to option)) }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(snapshot.profile.shelves[anime.id] == option, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(option?.label ?: "По прогрессу")
                    }
                }
                Text("Моя оценка", style = MaterialTheme.typography.titleMedium)
                (1..10).chunked(5).forEach { group ->
                    Row { group.forEach { value ->
                        TextButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(0.dp), onClick = {
                            store.cacheAnime(anime)
                            store.profile { p -> p.copy(ratings = if (value == rating) p.ratings - anime.id else p.ratings + (anime.id to value)) }
                        }) { Text(if (value == rating) "★$value" else "$value", color = if (value == rating) Accent else androidx.compose.ui.graphics.Color.White) }
                    } }
                }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } })
}
