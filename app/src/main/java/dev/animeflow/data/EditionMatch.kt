package dev.animeflow.data

/** Strong mismatches outrank fuzzy title overlap. A missing format is not evidence. */
private val seasonNumber = Regex("""(?i)\b(?:season\s*(\d{1,2})|s(\d{1,2})|(\d{1,2})(?:st|nd|rd|th)\s+season|(\d{1,2})\s*ki)\b""")
private val trailingSeason = Regex("""\s([2-9]|1\d)$""")
private fun season(title: String): Int? =
    seasonNumber.find(title)?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
        ?: trailingSeason.find(title)?.groupValues?.get(1)?.toIntOrNull()

internal fun compatibleEdition(anime: Anime, english: String, original: String, format: String): Boolean {
    val type = format.uppercase()
    val separate = setOf("MOVIE", "SPECIAL", "OVA")
    if (type in separate && anime.format.isNotEmpty() && type != anime.format) return false
    if (type in setOf("TV", "TV_SHORT") && anime.format in separate) return false
    val requested = listOf(anime.title, anime.romajiTitle, anime.englishTitle)
    val wanted = requested.mapNotNull(::season).toSet()
    val candidates = listOf(english, original).filter { it.isNotBlank() }
    val actual = candidates.mapNotNull(::season).toSet()
    if (actual.isNotEmpty() && wanted.isNotEmpty() && actual.intersect(wanted).isEmpty()) return false
    val exact = requested.any { name -> candidates.any { it.equals(name, true) } }
    if (!exact && actual.any { it > 1 } && wanted.isEmpty()) return false
    if (!exact && wanted.any { it > 1 } && actual.isEmpty()) return false
    return true
}
