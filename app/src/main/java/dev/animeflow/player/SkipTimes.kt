package dev.animeflow.player

import dev.animeflow.data.BoundedCache
import dev.animeflow.data.Http
import dev.animeflow.data.LibraryProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject

internal enum class SkipKind(val label: String) {
    OPENING("Пропустить опенинг"), ENDING("Пропустить эндинг"), RECAP("Пропустить повтор")
}
internal data class SkipInterval(val start: Long, val end: Long, val kind: SkipKind)

/** One session for all player surfaces and server changes within a single episode. */
internal class EpisodeSkips(private val scope: CoroutineScope,
    private val load: suspend (Int, Int, Long) -> List<SkipInterval> = SkipTimes::load) {
    private val mutableIntervals = MutableStateFlow<List<SkipInterval>>(emptyList())
    val intervals = mutableIntervals.asStateFlow()
    private var key: Triple<Int, Int, Long>? = null
    private var job: Job? = null
    private val skipped = mutableSetOf<SkipKind>()
    val endingStart get() = intervals.value.singleOrNull { it.kind == SkipKind.ENDING }?.start

    fun update(malId: Int?, episode: Int, duration: Long, enabled: Boolean) {
        val next = if (enabled && malId != null && malId > 0 && duration > 0)
            Triple(malId, episode, duration / 1000) else null
        if (next == key) return
        job?.cancel()
        key = next
        mutableIntervals.value = emptyList()
        if (next != null) job = scope.launch {
            val rows = load(next.first, next.second, duration)
            ensureActive()
            if (key == next) mutableIntervals.value = rows
        }
    }

    fun autoTarget(position: Long, duration: Long, profile: LibraryProfile): Long? {
        val rows = intervals.value
        val interval = rows.singleOrNull { position >= it.start && position < it.end - 500 } ?: return null
        val enabled = when (interval.kind) {
            SkipKind.OPENING -> profile.skipOpenings && interval.end < duration
            SkipKind.ENDING -> profile.skipEndings && duration - interval.start <= 300_000
            SkipKind.RECAP -> false
        }
        // Ambiguous timings remain manual. Seeking back after a skip lets the viewer watch it.
        if (!enabled || interval.end > duration || rows.count { it.kind == interval.kind } != 1 ||
            !skipped.add(interval.kind)) return null
        return interval.end
    }

    fun replay() = skipped.clear()
    fun clear() { update(null, 0, 0, false); replay() }
}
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
            val kind = when (row.optString("skipType")) {
                "op" -> SkipKind.OPENING
                "ed" -> SkipKind.ENDING
                "recap" -> SkipKind.RECAP
                else -> return@mapNotNull null
            }
            val total = row.optDouble("episodeLength")
            if (!total.isFinite() || kotlin.math.abs(total * 1000 - duration) > 4000) return@mapNotNull null
            val times = row.optJSONObject("interval") ?: return@mapNotNull null
            val start = times.optDouble("startTime")
            val end = times.optDouble("endTime")
            if (!start.isFinite() || !end.isFinite() || start < 0 || end - start !in 3.0..300.0 ||
                end * 1000 > duration + 1000) return@mapNotNull null
            SkipInterval((start * 1000).toLong(), minOf(duration, (end * 1000).toLong()), kind)
        }.distinct()
    }
}
