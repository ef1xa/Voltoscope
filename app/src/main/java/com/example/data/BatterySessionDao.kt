package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BatterySessionDao {
    @Query("SELECT * FROM battery_sessions ORDER BY endTimeMs DESC LIMIT :limit")
    fun observeRecentSessions(limit: Int = 60): Flow<List<BatterySessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: BatterySessionEntity)

    @Query("DELETE FROM battery_sessions WHERE id = :id")
    suspend fun deleteSession(id: Long)

    @Query("DELETE FROM battery_sessions")
    suspend fun clearAllSessions()
}
