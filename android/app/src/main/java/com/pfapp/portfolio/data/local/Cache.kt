package com.pfapp.portfolio.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/** 本地缓存表：key → 后端原始响应 JSON 文本 + 写入时间 */
@Entity(tableName = "cached_payload")
data class CachedPayloadEntity(
    @PrimaryKey val cacheKey: String,
    val payload: String,
    val savedAt: Long,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cached_payload WHERE cacheKey = :key")
    suspend fun get(key: String): CachedPayloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: CachedPayloadEntity)

    @Query("DELETE FROM cached_payload")
    suspend fun clear()

    @Query("DELETE FROM cached_payload WHERE cacheKey LIKE :prefix || '%'")
    suspend fun deleteByPrefix(prefix: String)
}

@Database(entities = [CachedPayloadEntity::class], version = 1, exportSchema = false)
abstract class CacheDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
}

/** 缓存键约定：overview:{currency} / summary:{portfolioId}:{currency} / portfolios:{currency} */
@Singleton
class PayloadCache @Inject constructor(
    private val dao: CacheDao,
    private val json: Json,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun <T> put(key: String, serializer: KSerializer<T>, value: T) = withContext(io) {
        dao.put(CachedPayloadEntity(key, json.encodeToString(serializer, value), System.currentTimeMillis()))
        Unit
    }

    suspend fun <T> get(key: String, serializer: KSerializer<T>): Pair<T, Long>? = withContext(io) {
        val hit = dao.get(key) ?: return@withContext null
        val decoded = runCatching { json.decodeFromString(serializer, hit.payload) }.getOrNull() ?: return@withContext null
        decoded to hit.savedAt
    }

    suspend fun clear() = withContext(io) { dao.clear() }

    suspend fun deleteByPrefix(prefix: String) = withContext(io) { dao.deleteByPrefix(prefix) }
}