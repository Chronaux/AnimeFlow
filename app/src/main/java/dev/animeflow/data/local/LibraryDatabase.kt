package dev.animeflow.data.local

import androidx.room.*

@Entity(tableName = "anime")
data class AnimeEntity(@PrimaryKey val id: Int, val payload: String)

@Entity(tableName = "library")
data class LibraryEntity(@PrimaryKey val animeId: Int, val favorite: Boolean = false,
    val lastEpisode: Int = 0, val watchedAt: Long = 0)

@Entity(tableName = "progress", primaryKeys = ["animeId", "episode"])
data class ProgressEntity(val animeId: Int, val episode: Int,
    val positionMs: Long = 0, val completed: Boolean = false)

@Entity(tableName = "store_meta")
data class StoreMeta(@PrimaryKey val key: String, val value: String)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM anime") suspend fun anime(): List<AnimeEntity>
    @Query("SELECT * FROM library") suspend fun library(): List<LibraryEntity>
    @Query("SELECT * FROM progress") suspend fun progress(): List<ProgressEntity>
    @Query("SELECT value FROM store_meta WHERE `key` = :key") suspend fun meta(key: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putAnime(row: AnimeEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putLibrary(row: LibraryEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putProgress(row: ProgressEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putMeta(row: StoreMeta)
}

@Database(entities = [AnimeEntity::class, LibraryEntity::class, ProgressEntity::class, StoreMeta::class],
    version = 1, exportSchema = true)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
}
