package dev.animeflow.data

import java.net.URI
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Access order and eviction are protected by the same monitor. No live iterators escape. */
internal class BoundedCache<K, V : Any>(private val capacity: Int) {
    private val map = LinkedHashMap<K, V>(16, .75f, true)
    @Synchronized operator fun get(key: K): V? = map[key]
    @Synchronized operator fun set(key: K, value: V) {
        map[key] = value
        if (map.size > capacity) map.remove(map.keys.first())
    }
    @Synchronized fun remove(key: K) = map.remove(key)
    @Synchronized fun clear() = map.clear()
    @Synchronized fun removeIf(test: (K) -> Boolean) { map.keys.removeAll(test) }
    @Synchronized fun update(key: K, transform: (V?) -> V) { this[key] = transform(map[key]) }
    @Synchronized fun replaceAll(transform: (K, V) -> V) { map.replaceAll(transform) }
}

internal fun episodeTtl(status: String) = if (status == "FINISHED") 86_400_000L else 240_000L

private val signedDate = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX", java.util.Locale.ROOT)
internal fun linkExpiry(url: String): Long? = runCatching {
    val query = URI(url).rawQuery ?: return null
    val pairs = query.split('&').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
    val absolute = listOf("expires", "exp", "expire", "expiration").mapNotNull { name ->
        pairs[name]?.toLongOrNull()?.let { if (it in 1_000_000_000..9_999_999_999L) it * 1000 else it.takeIf { v -> v > 1_000_000_000_000L } }
    }.minOrNull()
    absolute ?: listOf("x-amz", "x-goog").firstNotNullOfOrNull { prefix ->
        val date = pairs["$prefix-date"] ?: return@firstNotNullOfOrNull null
        val ttl = pairs["$prefix-expires"]?.toLongOrNull() ?: return@firstNotNullOfOrNull null
        Instant.from(signedDate.parse(date)).plusSeconds(ttl).toEpochMilli()
    }
}.getOrNull()

internal fun StreamInfo.linkDeadline(): Long? =
    (listOf(url) + subtitles.map { it.url }).mapNotNull(::linkExpiry).minOrNull()

internal fun StreamInfo.validUntil(now: Long): Long =
    linkDeadline()?.let { minOf(it - 8_000L, now + 90_000L) } ?: (now + 90_000L)

internal fun List<Episode>.consecutive(current: Int) = firstOrNull { it.number == current + 1 }

internal fun resumeNumber(last: Int, completed: Boolean, position: Long) = when {
    last <= 0 -> 1
    completed && position == 0L -> last + 1
    else -> last
}

internal fun List<Episode>.resumeTarget(last: Int, completed: Boolean, position: Long): Episode? {
    val target = resumeNumber(last, completed, position)
    return firstOrNull { it.number == target }
}
