package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Query(
        "UPDATE downloads SET statusName = :pausedStatus, speedBytesPerSec = 0 " +
            "WHERE statusName IN ('QUEUED', 'PROBING', 'DOWNLOADING', 'MERGING')"
    )
    suspend fun pauseInterruptedDownloads(pausedStatus: String = "PAUSED")

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM downloads WHERE statusName IN ('COMPLETED', 'CANCELLED', 'FAILED')")
    suspend fun clearFinished()
}
