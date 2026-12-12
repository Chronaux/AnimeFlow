package dev.animeflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
            Color.Black.copy(alpha = .12f), Color.Transparent, PageBg.copy(alpha = .45f)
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
    var failed by remember(anime.cover) { mutableStateOf(false) }
    val artwork = anime.cover.takeUnless { failed || it.isBlank() } ?: anime.banner
    Box(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(SurfaceOne)) {
        if (artwork.isNotBlank()) AsyncImage(
            model = remember(context, artwork) { ImageRequest.Builder(context).data(artwork).crossfade(160).build() },
            onError = { failed = true },
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}
