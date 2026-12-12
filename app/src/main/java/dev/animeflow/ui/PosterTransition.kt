package dev.animeflow.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.animeflow.ui.state.Page

/** Bind a single poster per catalog row to the detail header. Strips may repeat that title. */
@OptIn(ExperimentalSharedTransitionApi::class)
private class PosterScopes(val layout: SharedTransitionScope, val screen: AnimatedVisibilityScope)

private val LocalPosterScopes = staticCompositionLocalOf<PosterScopes?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.catalogPoster(id: Int): Modifier {
    val scopes = LocalPosterScopes.current ?: return this
    return with(scopes.layout) {
        this@catalogPoster.sharedElement(rememberSharedContentState(key = id), animatedVisibilityScope = scopes.screen)
    }
}

/** Only transition across the catalog/detail boundary. Never duplicate player surfaces or detail models. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun CatalogTransition(page: Page, content: @Composable (Page) -> Unit) {
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        val layout = this
        AnimatedContent(targetState = page, contentKey = { it is Page.Detail },
            transitionSpec = { fadeIn(tween(190)) togetherWith fadeOut(tween(130)) },
            modifier = Modifier.fillMaxSize(), label = "catalog-detail") { current ->
            val screen = this
            val scopes = remember(layout, screen) { PosterScopes(layout, screen) }
            CompositionLocalProvider(LocalPosterScopes provides scopes) { content(current) }
        }
    }
}
