package dev.animeflow.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import dev.animeflow.BuildConfig
import dev.animeflow.data.*
import dev.animeflow.player.SegmentCache
import dev.animeflow.ui.state.LibraryViewModel
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalMaterial3Api::class)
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
        FlowTool(Icons.AutoMirrored.Filled.Sort, "Сортировка", { sorting = true }, sort != 0)
        DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
            listOf("По умолчанию", "По названию", "По моей оценке").forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { onSort(index); sorting = false },
                    trailingIcon = { if (index == sort) Icon(Icons.Default.Check, null, tint = Accent) })
            }
        }
    }
    FlowTool(Icons.Default.Settings, "Данные и настройки", { menu = true })
    if (menu) ModalBottomSheet(onDismissRequest = { menu = false }, shape = SheetShape,
        containerColor = SurfaceOne, contentColor = Ink, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Данные и настройки", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { menu = false }) { Text("Готово") }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 16.dp)) {
            val completed = remember(snapshot.progress) { snapshot.progress.values.count { it.completed } }
            val minutes = remember(snapshot.progress, snapshot.anime) { snapshot.progress.values.sumOf { row ->
                if (row.completed) (snapshot.anime[row.animeId]?.durationMinutes ?: 0).toLong() else row.positionMs / 60_000
            } }
            Row(Modifier.fillMaxWidth().background(SurfaceTwo, RadiusMedium).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("$completed", style = MaterialTheme.typography.titleLarge, color = Accent)
                    Text("Серий просмотрено", style = MaterialTheme.typography.bodySmall, color = Muted)
                }
                Column(Modifier.weight(1.25f)) {
                    Text("≈ ${minutes / 60} ч ${minutes % 60} мин", style = MaterialTheme.typography.titleLarge, color = Iris)
                    Text("Время просмотра", style = MaterialTheme.typography.bodySmall, color = Muted)
                }
            }
            FlowTitle("Разделы главной", Modifier.padding(top = 20.dp, bottom = 6.dp))
            val profile = snapshot.profile
            profile.sections.forEachIndexed { index, section ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(section !in profile.hidden, onCheckedChange = { visible ->
                        store.profile { it.copy(hidden = if (visible) it.hidden - section else it.hidden + section) }
                    })
                    Text(section.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton(enabled = index > 0, onClick = {
                        store.profile { it.copy(sections = it.sections.toMutableList().apply {
                            java.util.Collections.swap(this, index, index - 1)
                        }) }
                    }) { Icon(Icons.Default.KeyboardArrowUp, "Поднять раздел") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Размывать кадры непросмотренных серий", Modifier.weight(1f).padding(end = 14.dp), style = MaterialTheme.typography.bodyMedium)
                Switch(profile.blur, onCheckedChange = { enabled -> store.profile { it.copy(blur = enabled) } })
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            DropdownMenuItem(text = { Text("Сохранить копию JSON") }, leadingIcon = { Icon(Icons.Default.FileDownload, null, tint = Accent) },
                onClick = { export.launch("AnimeFlow-backup.json") })
            DropdownMenuItem(text = { Text("Восстановить из копии") }, leadingIcon = { Icon(Icons.Default.FileUpload, null, tint = Accent) },
                onClick = { restore = true })
            DropdownMenuItem(text = { Text("Очистить кеш видео и превью") }, leadingIcon = { Icon(Icons.Default.CleaningServices, null, tint = Accent) }, onClick = {
                scope.launch {
                    try {
                        SegmentCache.clear()
                        withContext(Dispatchers.IO) { EpisodeArt.clear() }
                        message("Кеш видео и превью очищен")
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { message("Не удалось полностью очистить кеш") }
                }
            })
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                FlowMark(Modifier.size(25.dp, 19.dp))
                Spacer(Modifier.width(9.dp))
                Text("AnimeFlow ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = Muted)
            }
        }
    }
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
        Icon(if (shelf != null) Icons.AutoMirrored.Filled.PlaylistAddCheck else Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = Iris)
        Spacer(Modifier.width(8.dp))
        Text((shelf?.label ?: "В библиотеку") + (rating?.let { "  ·  ★ $it/10" } ?: "  ·  Оценить"), color = Iris)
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
                        TextButton(modifier = Modifier.weight(1f).padding(2.dp).clip(RadiusSmall).background(if (value == rating) Selection else SurfaceTwo), contentPadding = PaddingValues(0.dp), onClick = {
                            store.cacheAnime(anime)
                            store.profile { p -> p.copy(ratings = if (value == rating) p.ratings - anime.id else p.ratings + (anime.id to value)) }
                        }) { Text(if (value == rating) "★$value" else "$value", color = if (value == rating) Accent else Ink) }
                    } }
                }
            }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } })
}
