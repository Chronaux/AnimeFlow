package dev.animeflow.player

internal fun shouldPrepare(position: Long, duration: Long, buffered: Long, speed: Float,
    endingStart: Long? = null): Boolean {
    if (speed !in .25f..4f || duration <= 0 || position !in 0 until duration) return false
    // Keep an in-flight fetch alive across the credits boundary. The final window also
    // refreshes short-lived links if the viewer stays for the credits or a post-credit scene.
    val nearEnding = endingStart != null && endingStart in 1 until duration &&
        duration - endingStart <= 300_000 && (endingStart - position) / speed in -20_000f..40_000f
    return (nearEnding || (duration - position) / speed <= 40_000f) &&
        (buffered >= duration - 500 || (buffered - position) / speed >= 8_000f)
}
