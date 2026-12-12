package dev.animeflow.player

import dev.animeflow.data.BoundedCache
import dev.animeflow.data.Http
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class SkipInterval(val start: Long, val end: Long, val label: String)
internal object SkipTimes {
    private val cache = BoundedCache<Triple<Int, Int, Long>, List<SkipInterval>>(48)
    suspend fun load(id: Int, episode: Int, duration: Long): List<SkipInterval> {
        if (id <= 0 || episode <= 0 || duration <= 0) return emptyList()
        val key = Triple(id, episode, duration / 1000)
        cache[key]?.let { return it }
        return try {
            withTimeoutOrNull(4500) {
                val url = "https://api.aniskip.com/v2/skip-times/$id/$episode?types=op&types=ed&types=recap&episodeLength=0"
                parse(Http.jsonGet(url), duration).also { cache[key] = it }
            }.orEmpty()
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { emptyList() }
    }

    internal fun parse(data: JSONObject, duration: Long): List<SkipInterval> {
        val rows = data.optJSONArray("results") ?: return emptyList()
        return (0 until minOf(32, rows.length())).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val label = when (row.optString("skipType")) {
                "op" -> "Пропустить опенинг"
                "ed" -> "Пропустить эндинг"
                "recap" -> "Пропустить повтор"
                else -> return@mapNotNull null
            }
            val total = row.optDouble("episodeLength")
            if (!total.isFinite() || kotlin.math.abs(total * 1000 - duration) > 4000) return@mapNotNull null
            val times = row.optJSONObject("interval") ?: return@mapNotNull null
            val start = times.optDouble("startTime")
            val end = times.optDouble("endTime")
            if (!start.isFinite() || !end.isFinite() || start < 0 || end - start !in 3.0..300.0 ||
                end * 1000 > duration + 1000) return@mapNotNull null
            SkipInterval((start * 1000).toLong(), minOf(duration, (end * 1000).toLong()), label)
        }.distinct()
    }
}
