package dev.animeflow.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.withPermit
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
    private val providers = listOf(
        "anineko", "anizone", "anikoto", "reanime", "mkissa", "anibd", "kaa"
    )
    private data class CacheEntry(val expiresAt: Long, val value: JSONObject)
    private val episodesCache = ConcurrentHashMap<Int, CacheEntry>()
    private val indexMutex = Mutex()

    private suspend fun index(anilistId: Int): JSONObject {
        require(anilistId > 0) { "Некорректный AniList ID" }
        episodesCache[anilistId]?.takeIf { it.expiresAt > System.currentTimeMillis() }
            ?.let { return it.value }
        // Multiple parallel checks must share one AniList-ID lookup.
        return indexMutex.withLock {
            episodesCache[anilistId]?.takeIf {
                it.expiresAt > System.currentTimeMillis()
            }?.let { return@withLock it.value }
            val response = Http.jsonGet(
                "$base/episodes/${providers.joinToString("/")}/$anilistId?map=false"
            )
            episodesCache[anilistId] =
                CacheEntry(System.currentTimeMillis() + 5 * 60_000, response)
            response
        }
    }

    suspend fun discover(anime: Anime): List<KaaShow> {
        val response = index(anime.id)
        return providers.mapNotNull { provider ->
            val group = response.optJSONObject(provider) ?: return@mapNotNull null
            if ((group.optJSONObject("episodes")?.optJSONArray("sub")?.length() ?: 0) == 0) {
                return@mapNotNull null
            }
            KaaShow(anime.id.toString(), anime.title, "", anime.year, 100, "anivexa:$provider")
        }
    }

    suspend fun episodes(show: KaaShow): List<Episode> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val provider = show.provider.removePrefix("anivexa:")
        if (provider !in providers) return emptyList()
        val rows = index(id).optJSONObject(provider)
            ?.optJSONObject("episodes")?.optJSONArray("sub") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val item = rows.optJSONObject(i) ?: return@mapNotNull null
            val number = item.optInt("number").takeIf { it in 1..10000 } ?: return@mapNotNull null
            val watchPath = item.optString("id")
            if (!validWatchPath(watchPath, provider, id)) return@mapNotNull null
            Episode(number, watchPath, item.optString("title").takeUnless { it == "null" }.orEmpty())
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    suspend fun availableStreams(anilistId: Int, episodeNumber: Int, exclude: String? = null): List<StreamInfo> =
        supervisorScope {
            val options = discoverById(anilistId).filter { it.provider != exclude }
            val permits = kotlinx.coroutines.sync.Semaphore(5)
            options.map { show ->
                async {
                    permits.withPermit {
                        try {
                            withTimeoutOrNull(6000) {
                                val episode = episodes(show).firstOrNull { it.number == episodeNumber }
                                if (episode == null) emptyList() else streams(show, episode)
                            } ?: emptyList()
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten().distinctBy { it.url }
        }

    private suspend fun discoverById(id: Int): List<KaaShow> {
        val response = index(id)
        return providers.mapNotNull { name ->
            val count = response.optJSONObject(name)?.optJSONObject("episodes")
                ?.optJSONArray("sub")?.length() ?: 0
            if (count > 0) KaaShow(id.toString(), name, "", null, 100, "anivexa:$name")
            else null
        }
    }

    suspend fun streams(show: KaaShow, episode: Episode): List<StreamInfo> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val provider = show.provider.removePrefix("anivexa:")
        if (provider !in providers || !validWatchPath(episode.slug, provider, id)) return emptyList()
        return parseStreamResponse(provider, Http.jsonGet("$base/${episode.slug}"))
    }

    /** A provider may list episodes but expose only embed URLs, not usable HLS. */
    internal fun parseStreamResponse(provider: String, response: JSONObject): List<StreamInfo> {
        val streams = response.optJSONArray("streams") ?: JSONArray()
        val rootSubtitles = parseSubtitles(response.optJSONArray("subtitles"))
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
            val inner = parseSubtitles(item.optJSONArray("subtitles"))
            StreamInfo(
                url = url,
                referer = referer,
                origin = origin,
                server = "${name(provider)} · ${item.optString("server").ifBlank { "HLS" }}",
                subtitles = (inner + rootSubtitles).distinctBy { it.url },
                format = format
            )
        }.distinctBy { it.url }
        if (playable.isEmpty()) {
            val embedOnly = (0 until streams.length()).any {
                streams.optJSONObject(it)?.optString("type")?.equals("embed", true) == true
            }
            throw IllegalStateException(
                if (embedOnly) "${name(provider)} предлагает только веб-плееры, без прямого HLS."
                else "${name(provider)} не предоставил совместимый видеопоток."
            )
        }
        return playable
    }

    private fun parseSubtitles(rows: JSONArray?): List<SubtitleTrack> {
        if (rows == null) return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val item = rows.optJSONObject(i) ?: return@mapNotNull null
            val url = listOf("url", "file", "src").firstNotNullOfOrNull {
                item.optString(it).takeIf(::safeHttps)
            } ?: return@mapNotNull null
            val label = item.optString("label").ifBlank { "Субтитры" }
            val language = item.optString("srclang").ifBlank {
                item.optString("lang").ifBlank {
                    item.optString("language").ifBlank {
                        if (label.contains("english", true) || label.equals("EN", true))
                            "en" else "und"
                    }
                }
            }
            SubtitleTrack(language, label, url)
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
            "kaa" to "KAA"
        )[provider] ?: provider
    }
}
