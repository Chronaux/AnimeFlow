package dev.animeflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.animeflow.data.Anime

/** Keeps poster art vertical and wide art cinematic, without enlarging a portrait into 16:9. */
@Composable
internal fun AnimeWideArtwork(anime: Anime, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val banner = anime.banner.takeIf { it.isNotBlank() }
    val poster = anime.cover.takeIf { it.isNotBlank() }
    Box(modifier.background(SurfaceOne), contentAlignment = Alignment.Center) {
        if (banner == null && poster == null) {
            FlowWaves(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.29f))
            FlowMark(Modifier.size(62.dp, 48.dp))
        }
        if (banner != null) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(banner).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (poster != null) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(poster).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(24.dp)
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .48f)))
            AnimePoster(anime, Modifier.fillMaxHeight(.94f).aspectRatio(2f / 3f).catalogPoster(anime.id))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
            PageBg.copy(alpha = .32f), Color.Transparent, PageBg.copy(alpha = .92f)
        ))))
        if (banner != null && poster != null) {
            AnimePoster(anime, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 10.dp)
                .fillMaxHeight(.69f).aspectRatio(2f / 3f).catalogPoster(anime.id))
        }
    }
}

@Composable
internal fun AnimePoster(anime: Anime, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val choices = remember(anime.cover, anime.banner) { listOf(anime.cover, anime.banner).filter { it.isNotBlank() }.distinct() }
    var index by remember(choices) { mutableIntStateOf(0) }
    val artwork = choices.getOrNull(index)
    Box(modifier.aspectRatio(2f / 3f).clip(RadiusSmall).background(SurfaceTwo), contentAlignment = Alignment.Center) {
        if (artwork == null) {
            FlowWaves(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.32f))
            FlowMark(Modifier.fillMaxWidth(.39f).aspectRatio(4f / 3f))
        } else AsyncImage(
            model = remember(context, artwork) { ImageRequest.Builder(context).data(artwork).crossfade(160).build() },
            onError = { index++ },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}
