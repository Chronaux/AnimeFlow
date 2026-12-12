package dev.animeflow.data

data class EpisodeBatch(val rows: List<Episode>, val complete: Boolean = true)

/** Provider IDs and slugs are stable metadata; session URLs are not. */
interface AnimeProvider {
    val id: String
    suspend fun search(anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit = {}): List<ProviderTitle>
    suspend fun episodes(show: ProviderTitle): List<Episode>
    suspend fun episodePages(show: ProviderTitle, preferred: Int, publish: (List<Episode>) -> Unit): EpisodeBatch =
        EpisodeBatch(distinctThumbnails(episodes(show)))
    /** A provider with pagination can resolve the requested episode without loading the entire series. */
    suspend fun episodeForPlayback(show: ProviderTitle, number: Int,
        all: suspend () -> List<Episode>): Episode? = all().firstOrNull { it.number == number }
    suspend fun previewEpisode(show: ProviderTitle): Episode? = episodes(show).let { list ->
        list.firstOrNull { it.number == 1 } ?: list.firstOrNull()
    }
    suspend fun streams(show: ProviderTitle, episode: Episode,
        onCandidates: suspend (List<StreamInfo>) -> Unit = {}): List<StreamInfo>
    fun invalidate(animeId: Int) {}
    fun invalidateTitle(title: ProviderTitle) {}
}

internal fun networkProviders(): List<AnimeProvider> {
    val anivexa = AnivexaSource()
    fun settlar(anipm: AniPmSource) = object : AnimeProvider {
        override val id = anipm.providerId
        override suspend fun search(anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit) =
            listOfNotNull(anipm.show(anime)).also { onResults(it) }
        override suspend fun episodes(show: ProviderTitle) = anipm.episodes(show)
        override suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit) =
            anipm.streams(show, episode, onCandidates)
        override fun invalidate(animeId: Int) = anipm.invalidate(animeId)
    }
    val dunya = AnimeDunyaSource()
    return listOf(KaaSource(), settlar(AniPmSource("https://anipm.pk", "anipm-pk")), settlar(AniPmSource()), object : AnimeProvider {
        override val id = "dunya"
        override suspend fun search(anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit) =
            listOfNotNull(dunya.show(anime)).also { onResults(it) }
        override suspend fun episodes(show: ProviderTitle) = dunya.episodes(show)
        override suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit) =
            dunya.streams(show, episode).also { onCandidates(it) }
        override fun invalidate(animeId: Int) = dunya.invalidate()
    }) + anivexa.providerIds.map { provider -> object : AnimeProvider {
        override val id = "anivexa:$provider"
        override suspend fun search(anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit) =
            listOfNotNull(anivexa.find(anime, provider)).also { onResults(it) }
        override suspend fun episodes(show: ProviderTitle) = anivexa.episodes(show)
        override suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit) =
            anivexa.streams(show, episode).also { onCandidates(it) }
        override fun invalidate(animeId: Int) = anivexa.invalidate(animeId)
    } }
}
