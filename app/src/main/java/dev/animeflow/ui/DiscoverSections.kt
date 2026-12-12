package dev.animeflow.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.data.*
import kotlinx.coroutines.delay

@Composable
internal fun EpisodeGroups(episodes: List<Episode>, current: Int, select: (Int) -> Unit) {
    val groups = remember(episodes) { episodes.map { (it.number - 1) / 50 }.distinct() }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = groups.indexOf(current).coerceAtLeast(0))
    LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
        item { FilterChip(current < 0, onClick = { select(-1) }, label = { Text("Все") }) }
        items(groups) { number ->
            FilterChip(selected = current == number, onClick = { select(number) },
                label = { Text("${number * 50 + 1}–${minOf(number * 50 + 50, episodes.last().number)}") })
        }
    }
}

@Composable
internal fun PosterStrip(title: String, cards: List<Pair<String, Anime>>, onOpen: (Anime) -> Unit) {
    if (cards.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp, bottom = 10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
            items(cards, key = { it.second.id }) { (label, anime) ->
                Column(Modifier.width(108.dp).clickable { onOpen(anime) }) {
                    AnimePoster(anime, Modifier.fillMaxWidth())
                    Text(label, color = Accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(anime.title, fontSize = 12.sp, maxLines = 2, lineHeight = 16.sp, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun AiringCountdown(anime: Anime) {
    val at = anime.airingAt ?: return
    val episode = anime.airingEpisode ?: return
    val remaining by produceState(at - System.currentTimeMillis() / 1000, at) {
        while (value > 0) { delay(30_000); value = at - System.currentTimeMillis() / 1000 }
    }
    if (remaining > 0) Text("Серия $episode через ${remaining / 86400} д ${remaining / 3600 % 24} ч ${remaining / 60 % 60} мин",
        color = Accent, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
}

internal fun personalPicks(snapshot: WatchSnapshot, cards: List<Anime>): List<Pair<String, Anime>> {
    val genres = snapshot.library.values.filter { it.watchedAt > 0 && snapshot.shelf(it.animeId) != Shelf.DROPPED }
        .sortedByDescending { it.watchedAt }.take(20).flatMap { snapshot.anime[it.animeId]?.genres.orEmpty() }
        .groupingBy { it }.eachCount()
    if (genres.isEmpty()) return emptyList()
    return cards.filterNot { snapshot.library.containsKey(it.id) || snapshot.profile.shelves.containsKey(it.id) }
        .map { card -> card to card.genres.sumOf { genres[it] ?: 0 } }
        .filter { it.second > 0 }.sortedByDescending { it.second }.take(8)
        .map { (card, _) -> localizedGenre(card.genres.maxBy { genres[it] ?: 0 }) to card }
}

internal fun newEpisodes(snapshot: WatchSnapshot): List<Pair<String, Anime>> =
    (snapshot.library.keys + snapshot.profile.shelves.keys).mapNotNull { id ->
        val anime = snapshot.anime[id] ?: return@mapNotNull null
        val last = snapshot.library[id]?.lastEpisode ?: 0
        val available = (anime.airingEpisode?.minus(1) ?: return@mapNotNull null)
        if (available < 1 || anime.status != "RELEASING" || available <= last ||
            (snapshot.library[id]?.favorite != true && snapshot.shelf(id) != Shelf.WATCHING)) return@mapNotNull null
        "Вышла серия $available" to anime
    }.take(12)

internal fun resumeLabel(anime: Anime, episode: Int, position: Long, done: Boolean): String {
    if (done && position == 0L) return "Далее · серия ${episode + 1}"
    val minutes = anime.durationMinutes ?: return "Серия $episode · ${playbackPositionLabel(position)}"
    val remaining = ((minutes * 60_000L - position + 59_999) / 60_000).coerceAtLeast(0)
    return "Серия $episode · ~$remaining мин"
}
