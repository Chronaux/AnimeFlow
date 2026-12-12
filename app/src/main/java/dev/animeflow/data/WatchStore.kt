package dev.animeflow.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.room.withTransaction
import dev.animeflow.data.local.*
import kotlinx.coroutines.*
import kotlinx.collections.immutable.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/** Immutable, observable local data. UI reads never open the database. */
data class WatchSnapshot(
    val anime: Map<Int, Anime> = emptyMap(),
    val library: Map<Int, LibraryEntity> = emptyMap(),
    val progress: PersistentMap<Pair<Int, Int>, ProgressEntity> = persistentMapOf(),
    val profile: LibraryProfile = LibraryProfile()
)

internal data class PlayerSettings(
    val speed: Float = 1f, val subtitles: String = "en", val audio: String = "ja",
    val quality: Int = 0, val subtitleSize: Int = 100, val autoNext: Boolean = true
) {
    fun write(prefs: MutablePreferences) {
        prefs[floatPreferencesKey("speed")] = speed
        prefs[stringPreferencesKey("subtitles")] = subtitles
        prefs[stringPreferencesKey("audio")] = audio
        prefs[intPreferencesKey("quality")] = quality
        prefs[intPreferencesKey("subtitle_size")] = subtitleSize
        prefs[booleanPreferencesKey("auto_next")] = autoNext
    }
    companion object {
        fun read(prefs: Preferences) = PlayerSettings(
            (prefs[floatPreferencesKey("speed")] ?: 1f).let { if (it.isFinite()) it.coerceIn(.5f, 2f) else 1f },
            prefs[stringPreferencesKey("subtitles")] ?: "en", prefs[stringPreferencesKey("audio")] ?: "ja",
            (prefs[intPreferencesKey("quality")] ?: 0).coerceAtLeast(0),
            (prefs[intPreferencesKey("subtitle_size")] ?: 100).coerceIn(75, 150),
            prefs[booleanPreferencesKey("auto_next")] ?: true)
        fun legacy(values: Map<String, *>) = PlayerSettings(
            (values["player_speed"] as? Number)?.toFloat()?.let { if (it.isFinite()) it.coerceIn(.5f, 2f) else 1f } ?: 1f,
            values["player_subtitles"] as? String ?: "en", values["player_audio"] as? String ?: "ja",
            ((values["player_quality_height"] as? Number)?.toInt() ?: 0).coerceAtLeast(0),
            ((values["player_subtitle_size"] as? Number)?.toInt() ?: 100).coerceIn(75, 150),
            values["player_autonext"] as? Boolean ?: true)
    }
}

/**
 * Compatibility facade for the player while storage is migrated independently.
 * Bootstrap and writes run on IO; FIFO writes cannot let an old position overwrite a new one.
 * The old preferences are retained as a recovery copy and never read after migration.
 */
class WatchStore(
    context: Context,
    name: String = "animeflow",
    legacyName: String = "animeflow_preferences"
) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val database = Room.databaseBuilder(app, LibraryDatabase::class.java, "$name.db").build()
    private val dao = database.library()
    private val settings = PreferenceDataStoreFactory.create(scope = scope) {
        app.preferencesDataStoreFile("$name-settings")
    }
    private val legacy = app.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val retries = Channel<Unit>(Channel.CONFLATED)
    private val mutableSnapshot = MutableStateFlow(WatchSnapshot())
    val snapshot = mutableSnapshot.asStateFlow()
    private val mutableReady = MutableStateFlow(false)
    val ready = mutableReady.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val storageError = mutableError.asStateFlow()
    @Volatile private var playerSettings = PlayerSettings()

    init {
        scope.launch {
            persistWithRetry { initialize() }
            mutableReady.value = true
            for (command in commands) persistWithRetry(command)
        }
    }

    private suspend fun persistWithRetry(command: suspend () -> Unit) {
        while (true) {
            try { command(); mutableError.value = null; return }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                mutableError.value = "Не удалось прочитать или сохранить локальные данные. Освободите место и повторите."
                retries.receive()
            }
        }
    }

    private suspend fun initialize() {
        val values = legacy.all
        database.withTransaction {
            if (dao.meta("legacy_import") == null) {
                val imported = LegacyImport.read(values)
                imported.anime.forEach { dao.putAnime(it) }
                imported.library.forEach { dao.putLibrary(it) }
                imported.progress.forEach { dao.putProgress(it) }
                dao.putMeta(StoreMeta("legacy_import", "1"))
            }
        }
        settings.edit { prefs ->
            if (prefs[booleanPreferencesKey("legacy_import")] != true) {
                PlayerSettings.legacy(values).write(prefs)
                prefs[booleanPreferencesKey("legacy_import")] = true
            }
        }
        playerSettings = PlayerSettings.read(settings.data.first())
        mutableSnapshot.value = WatchSnapshot(
            dao.anime().mapNotNull { row -> AnimeJson.decode(row.payload)?.let { row.id to it } }.toMap(),
            dao.library().associateBy { it.animeId }, dao.progress().associateBy { it.animeId to it.episode }.toPersistentMap(),
            dao.meta("profile_v1")?.let { LibraryProfile.read(org.json.JSONObject(it)) } ?: LibraryProfile())
    }

    suspend fun awaitReady() { ready.first { it } }
    /** Barrier used by persistence/reopen tests, not a main-thread blocking operation. */
    suspend fun flush() {
        awaitReady()
        val done = CompletableDeferred<Unit>()
        commands.send { done.complete(Unit); Unit }
        done.await()
    }
    fun retryStorage() { retries.trySend(Unit) }
    suspend fun shutdown() {
        flush()
        scope.coroutineContext[Job]?.cancelAndJoin()
        database.close()
    }

    private fun enqueue(command: suspend () -> Unit) {
        check(mutableReady.value) { "WatchStore must finish initialization before use" }
        check(commands.trySend(command).isSuccess)
    }
    private fun library(id: Int) = snapshot.value.library[id] ?: LibraryEntity(id)
    private fun putLibrary(row: LibraryEntity) {
        mutableSnapshot.update { it.copy(library = it.library + (row.animeId to row)) }
    }
    fun isFavorite(id: Int) = snapshot.value.library[id]?.favorite == true
    fun favorites() = snapshot.value.library.values.filter { it.favorite }.mapTo(HashSet()) { it.animeId }
    fun toggleFavorite(id: Int): Boolean {
        val row = library(id).copy(favorite = !isFavorite(id))
        putLibrary(row); enqueue { dao.putLibrary(row) }; return row.favorite
    }
    fun position(animeId: Int, episode: Int) = snapshot.value.progress[animeId to episode]?.positionMs ?: 0L
    fun episode(animeId: Int) = snapshot.value.library[animeId]?.lastEpisode ?: 0
    fun isCompleted(animeId: Int, episode: Int) = snapshot.value.progress[animeId to episode]?.completed == true
    private fun writeProgress(animeId: Int, episode: Int, position: Long, completed: Boolean) {
        val row = ProgressEntity(animeId, episode, position.coerceAtLeast(0), completed)
        val previous = library(animeId)
        val changed = previous.lastEpisode != episode
        val key = animeId to episode
        if (!changed && snapshot.value.progress[key] == row) return
        val title = if (changed) previous.copy(lastEpisode = episode) else previous
        mutableSnapshot.update { it.copy(progress = it.progress.put(key, row),
            library = if (changed) it.library + (animeId to title) else it.library) }
        enqueue {
            if (changed) database.withTransaction { dao.putProgress(row); dao.putLibrary(title) }
            else dao.putProgress(row)
        }
    }
    fun save(animeId: Int, episode: Int, positionMs: Long) =
        writeProgress(animeId, episode, positionMs, isCompleted(animeId, episode))
    fun markCompleted(animeId: Int, episode: Int) = writeProgress(animeId, episode, 0, true)
    fun cachedAnime(id: Int) = snapshot.value.anime[id]
    fun cacheAnime(anime: Anime) {
        // A catalog card must not erase an already loaded description or detailed metadata.
        val old = cachedAnime(anime.id)
        val merged = if (old == null) anime else anime.copy(
            synopsis = anime.synopsis.ifBlank { old.synopsis }, status = anime.status.ifBlank { old.status },
            format = anime.format.ifBlank { old.format }, durationMinutes = anime.durationMinutes ?: old.durationMinutes,
            studios = anime.studios.ifEmpty { old.studios }, ratingsCount = anime.ratingsCount ?: old.ratingsCount)
        if (merged == old) return
        mutableSnapshot.update { it.copy(anime = it.anime + (anime.id to merged)) }
        enqueue { dao.putAnime(AnimeEntity(anime.id, AnimeJson.encode(merged))) }
    }
    fun recentIds() = snapshot.value.library.values.filter { it.watchedAt > 0 }
        .sortedByDescending { it.watchedAt }.map { it.animeId }
    /** Hide from history without removing favorites or watch progress. */
    fun removeFromHistory(animeId: Int) {
        val row = library(animeId).copy(watchedAt = 0L)
        putLibrary(row)
        enqueue { dao.putLibrary(row) }
    }
    fun profile(change: (LibraryProfile) -> LibraryProfile) {
        val old = snapshot.value.profile
        val updated = change(old)
        if (old == updated) return
        mutableSnapshot.update { it.copy(profile = updated) }
        enqueue { dao.putMeta(StoreMeta("profile_v1", updated.json().toString())) }
    }
    fun search(query: String) {
        val q = query.trim().take(100)
        if (q.isNotEmpty()) profile { p -> p.copy(searches = (listOf(q) + p.searches.filterNot { it.equals(q, true) }).take(12)) }
    }
    fun setCompleted(id: Int, number: Int, completed: Boolean) {
        val row = ProgressEntity(id, number, 0, completed)
        mutableSnapshot.update { it.copy(progress = it.progress.put(id to number, row)) }
        enqueue { dao.putProgress(row) }
    }
    suspend fun exportJson() = withContext(Dispatchers.IO) {
        awaitReady()
        LibraryArchive(snapshot.value, playerSettings).encode().toByteArray().also { require(it.size <= LibraryArchive.LIMIT) }
    }

    /** Merge on the UI dispatcher like ordinary edits. Existing local progress wins.
     * Serialize the transaction behind earlier writes, and ahead of all later user edits. */
    suspend fun importJson(json: String) {
        val archive = withContext(Dispatchers.Default) { LibraryArchive.decode(json) }
        awaitReady()
        withContext(Dispatchers.Main.immediate) {
            val current = snapshot.value
            val incoming = archive.snapshot
            val additions = incoming.progress.filterKeys { it !in current.progress }
            val cards = incoming.anime.filterKeys { it !in current.anime }
            val library = incoming.library.mapValues { (id, row) ->
                val old = current.library[id] ?: return@mapValues row
                (if (old.watchedAt > 0 || old.lastEpisode > 0) old else row).copy(favorite = row.favorite || old.favorite)
            }
            val merged = incoming.profile.copy(shelves = incoming.profile.shelves + current.profile.shelves,
                ratings = incoming.profile.ratings + current.profile.ratings,
                searches = (current.profile.searches + incoming.profile.searches).distinct().take(12))
            mutableSnapshot.value = current.copy(anime = current.anime + cards, library = current.library + library,
                progress = current.progress.putAll(additions), profile = merged)
            enqueue {
                database.withTransaction {
                    cards.values.forEach { dao.putAnime(AnimeEntity(it.id, AnimeJson.encode(it))) }
                    library.values.forEach { dao.putLibrary(it) }
                    additions.values.forEach { dao.putProgress(it) }
                    dao.putMeta(StoreMeta("profile_v1", merged.json().toString()))
                }
            }
            updateSettings { archive.settings }
        }
        flush()
    }

    fun recordWatch(anime: Anime) {
        cacheAnime(anime)
        if (snapshot.value.profile.shelves[anime.id] in listOf(Shelf.PLANNED, Shelf.PAUSED, Shelf.DROPPED))
            profile { it.copy(shelves = it.shelves - anime.id) }
        val row = library(anime.id).copy(watchedAt = System.currentTimeMillis())
        putLibrary(row); enqueue { dao.putLibrary(row) }
    }
    private fun updateSettings(transform: (PlayerSettings) -> PlayerSettings) {
        val next = transform(playerSettings)
        if (next == playerSettings) return
        playerSettings = next
        enqueue { settings.edit { next.write(it) } }
    }
    fun playbackSpeed() = playerSettings.speed
    fun setPlaybackSpeed(speed: Float) = updateSettings { it.copy(speed = if (speed.isFinite()) speed.coerceIn(.5f, 2f) else 1f) }
    fun subtitleLanguage() = playerSettings.subtitles
    fun setSubtitleLanguage(language: String) = updateSettings { it.copy(subtitles = language) }
    fun audioLanguage() = playerSettings.audio
    fun setAudioLanguage(language: String) = updateSettings { it.copy(audio = language) }
    fun qualityHeight() = playerSettings.quality
    fun setQualityHeight(height: Int) = updateSettings { it.copy(quality = height.coerceAtLeast(0)) }
    fun subtitleSize() = playerSettings.subtitleSize
    fun setSubtitleSize(size: Int) = updateSettings { it.copy(subtitleSize = size.coerceIn(75, 150)) }
    fun autoNext() = playerSettings.autoNext
    fun setAutoNext(enabled: Boolean) = updateSettings { it.copy(autoNext = enabled) }
}
