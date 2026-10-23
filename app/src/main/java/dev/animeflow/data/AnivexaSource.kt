package dev.animeflow.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional independent catalog of source providers. The remote service can fail or
 * change its API at any time; KAA stays usable when it does.
 * Only direct HTTPS HLS sources are passed to Media3; no embeds/DRM/proxies.
 */
internal class AnivexaSource {
    private val base = "https://lvrcdn2.rewcrew.lv"
    // Focus on direct-stream providers observed to return usable video.
    // Do not probe embed-only/no-result providers on every details screen.
    internal val providerIds = listOf(
        "anineko", "anizone", "anikoto", "reanime", "mkissa", "anibd", "kaa",
        "animedunya", "senshi"
    )
    private data class CacheEntry(val expiresAt: Long, val value: JSONObject)
    private val episodesCache = ConcurrentHashMap<String, CacheEntry>()
    private val indexMutex = Array(32) { Mutex() }

    fun invalidate(id: Int) { episodesCache.keys.removeAll { it.startsWith("$id:") } }

    private suspend fun index(anilistId: Int, provider: String): JSONObject {
        val key = "$anilistId:$provider"
        require(anilistId > 0) { "Некорректный AniList ID" }
        episodesCache[key]?.takeIf { it.expiresAt > System.currentTimeMillis() }
            ?.let { return it.value }
        // Deduplicate a provider lookup; unrelated providers may complete independently.
        return indexMutex[(key.hashCode() and Int.MAX_VALUE) % indexMutex.size].withLock {
            episodesCache[key]?.takeIf {
                it.expiresAt > System.currentTimeMillis()
            }?.let { return@withLock it.value }
            val response = Http.jsonGet(
                "$base/episodes/$provider/$anilistId?map=false"
            )
            if (episodesCache.size >= 128) episodesCache.clear()
            episodesCache[key] =
                CacheEntry(System.currentTimeMillis() + 5 * 60_000, response)
            response
        }
    }

    suspend fun find(anime: Anime, provider: String): ProviderTitle? {
        require(provider in providerIds)
        val rows = index(anime.id, provider).optJSONObject(provider)
            ?.optJSONObject("episodes")?.optJSONArray("sub")
        return if (rows != null && rows.length() > 0)
            ProviderTitle(anime.id.toString(), anime.title, "", anime.year, 100, "anivexa:$provider") else null
    }

    suspend fun discoverProgressively(anime: Anime, onFound: suspend (ProviderTitle) -> Unit) = supervisorScope {
        providerIds.forEach { provider ->
            launch {
                try {
                    val rows = withTimeoutOrNull(6500) {
                        index(anime.id, provider).optJSONObject(provider)
                            ?.optJSONObject("episodes")?.optJSONArray("sub")
                    }
                    if (rows != null && rows.length() > 0)
                        onFound(ProviderTitle(anime.id.toString(), anime.title, "", anime.year, 100, "anivexa:$provider"))
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { }
            }
        }
    }

    suspend fun episodes(show: ProviderTitle): List<Episode> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val provider = show.provider.removePrefix("anivexa:")
        if (provider !in providerIds) return emptyList()
        val rows = index(id, provider).optJSONObject(provider)
            ?.optJSONObject("episodes")?.optJSONArray("sub") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val item = rows.optJSONObject(i) ?: return@mapNotNull null
            val number = item.optInt("number").takeIf { it in 1..10000 } ?: return@mapNotNull null
            val watchPath = item.optString("id")
            if (!validWatchPath(watchPath, provider, id)) return@mapNotNull null
            Episode(number, watchPath, item.optString("title").takeUnless { it == "null" }.orEmpty(),
                item.optInt("duration").takeIf { it > 0 }?.div(60),
                item.optString("image").takeIf(::safeHttps).orEmpty())
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    suspend fun availableStreams(
        anime: Anime, episodeNumber: Int, exclude: String? = null,
        onStreams: suspend (List<StreamInfo>) -> Unit
    ) = discoverProgressively(anime) { show ->
        if (show.provider != exclude) {
            val episode = episodes(show).firstOrNull { it.number == episodeNumber }
            if (episode != null) onStreams(streams(show, episode))
        }
    }

    suspend fun streams(show: ProviderTitle, episode: Episode): List<StreamInfo> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val provider = show.provider.removePrefix("anivexa:")
        if (provider !in providerIds || !validWatchPath(episode.slug, provider, id)) return emptyList()
        return parseStreamResponse(provider, Http.jsonGet("$base/${episode.slug}"))
    }

    /** A provider may list episodes but expose only embed URLs, not usable HLS. */
    internal fun parseStreamResponse(provider: String, response: JSONObject): List<StreamInfo> {
        val streams = response.optJSONArray("streams") ?: JSONArray()
        val rootSubtitles = parseSubtitles(response.optJSONArray("subtitles")) +
            parseSubtitles(response.optJSONArray("tracks"))
        val playable = (0 until streams.length()).mapNotNull { i ->
            val item = streams.optJSONObject(i) ?: return@mapNotNull null
            val url = item.optString("url")
            val format = item.optString("type").lowercase()
            if (format !in setOf("hls", "dash") || !safeHttps(url)) {
                return@mapNotNull null
            }
            val referer = item.optString("referer").takeIf(::safeHttps)
                ?: item.optJSONObject("headers")?.optString("Referer")?.takeIf(::safeHttps)
                ?: "$base/"
            val origin = try {
                val parsed = URI(referer)
                "${parsed.scheme}://${parsed.host}"
            } catch (_: Exception) {
                base
            }
            val inner = parseSubtitles(item.optJSONArray("subtitles")) +
                parseSubtitles(item.optJSONArray("tracks"))
            StreamInfo(
                url = url,
                referer = referer,
                origin = origin,
                server = "${name(provider)} · ${item.optString("server").ifBlank { "HLS" }}",
                subtitles = (inner + rootSubtitles).distinctBy { it.url },
                format = format
            )
        }
        if (playable.isEmpty()) {
            val embedOnly = (0 until streams.length()).any {
                streams.optJSONObject(it)?.optString("type")?.equals("embed", true) == true
            }
            throw IllegalStateException(
                if (embedOnly) "${name(provider)} предлагает только веб-плееры, без прямого HLS."
                else "${name(provider)} не предоставил совместимый видеопоток."
            )
        }
        return StreamRanking.rank(playable)
    }

    private fun parseSubtitles(rows: JSONArray?): List<SubtitleTrack> {
        if (rows == null) return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val item = rows.optJSONObject(i) ?: return@mapNotNull null
            val url = listOf("url", "file", "src").firstNotNullOfOrNull {
                item.optString(it).takeIf(::safeHttps)
            } ?: return@mapNotNull null
            if (item.optString("kind") in listOf("thumbnails", "chapters")) return@mapNotNull null
            val label = item.optString("label").ifBlank { item.optString("language").ifBlank { "Субтитры" } }
            val language = item.optString("srclang").ifBlank {
                item.optString("lang").ifBlank {
                    item.optString("language").ifBlank {
                        if (label.contains("english", true) || label.equals("EN", true))
                            "en" else "und"
                    }
                }
            }
            SubtitleTrack(normalizeSubtitleLanguage(language, label), label, url,
                subtitleMimeType(url, item.optString("type")))
        }
    }

    companion object {
        internal fun safeHttps(value: String): Boolean = try {
            val uri = URI(value)
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
                !uri.host.equals("localhost", true) &&
                !uri.host.endsWith(".local", true) &&
                uri.host != "127.0.0.1" && uri.host != "0.0.0.0" &&
                uri.userInfo == null
        } catch (_: Exception) { false }

        internal fun validWatchPath(path: String, provider: String, id: Int): Boolean =
            Regex("^watch/[a-z0-9]+/$id/sub/[a-z0-9]+-[a-zA-Z0-9_-]+$")
                .matches(path) && path.startsWith("watch/$provider/$id/sub/$provider-")

        fun name(provider: String): String = mapOf(
            "anineko" to "AniNeko", "anizone" to "AniZone",
            "reanime" to "Reanime", "anibd" to "AniBD",
            "anidbapp" to "AniDBApp", "mkissa" to "MKissa",
            "animedunya" to "AnimeDunya", "senshi" to "Senshi",
            "2dhive" to "2DHive", "animenosub" to "AnimeNoSub",
            "anikoto" to "Anikoto", "animegg" to "AnimeGG",
            "dunya" to "AnimeDunya", "kaa" to "KAA", "anipm" to "Ani.pm"
        )[provider] ?: provider
    }
}

