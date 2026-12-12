package dev.animeflow

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import dev.animeflow.data.*
import dev.animeflow.diagnostics.LoadingMetrics
import java.io.File

/** Process-owned dependencies; navigation/recomposition never recreates repositories. */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val store = WatchStore(app)
    val catalog = AniListRepository(app.filesDir)
    val sources = SourceResolver(File(app.filesDir, "source-discovery"), warm = dev.animeflow.player.SegmentCache::warm)
    val discovery = SourceDiscoveryManager(sources, isMetered = {
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
            ?.isActiveNetworkMetered ?: true
    })
    val metrics = LoadingMetrics()
    init {
        dev.animeflow.player.SegmentCache.initialize(app)
        EpisodeArt.directory = app.cacheDir.resolve("episode-art")
    }
}

class AnimeFlowApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
