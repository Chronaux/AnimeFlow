package dev.animeflow.player

internal fun shouldPrepare(position: Long, duration: Long, buffered: Long, speed: Float): Boolean {
    if (speed !in .25f..4f || duration <= 0 || position !in 0 until duration) return false
    val remaining = duration - position
    return remaining / speed <= 40_000f &&
        (buffered >= duration - 500 || (buffered - position) / speed >= 8_000f)
}
