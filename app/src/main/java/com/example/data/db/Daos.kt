package com.example.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProxyDao {
  @Query("SELECT * FROM proxies ORDER BY createdAt DESC, id DESC")
  fun observeAll(): Flow<List<ProxyEntity>>

  @Query("SELECT * FROM proxies ORDER BY createdAt DESC, id DESC")
  suspend fun getAll(): List<ProxyEntity>

  @Query("SELECT * FROM proxies WHERE id = :id")
  suspend fun getById(id: Long): ProxyEntity?

  @Query("SELECT * FROM proxies WHERE protocol = :protocol AND host = :host AND port = :port LIMIT 1")
  suspend fun findDuplicate(protocol: String, host: String, port: Int): ProxyEntity?

  @Query("SELECT LOWER(protocol) || '://' || host || ':' || port FROM proxies")
  suspend fun getExistingNormalizedKeys(): List<String>

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insert(proxy: ProxyEntity): Long

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertAll(proxies: List<ProxyEntity>): List<Long>

  @Update
  suspend fun update(proxy: ProxyEntity)

  @Delete
  suspend fun delete(proxy: ProxyEntity)

  @Query("DELETE FROM proxies WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM proxies WHERE status = :status")
  suspend fun deleteByStatus(status: String)

  @Query("DELETE FROM proxies")
  suspend fun deleteAll()

  @Query("UPDATE proxies SET status = 'UNTESTED' WHERE status = 'TESTING'")
  suspend fun resetStuckTesting()
}

@Dao
interface DeviceProfileDao {
  @Query("SELECT * FROM device_profiles ORDER BY isCustom DESC, category ASC, brand ASC, androidMajorVersion DESC")
  fun observeAll(): Flow<List<DeviceProfileEntity>>

  @Query("SELECT * FROM device_profiles ORDER BY id ASC")
  suspend fun getAll(): List<DeviceProfileEntity>

  @Query("SELECT * FROM device_profiles WHERE id = :id")
  suspend fun getById(id: Long): DeviceProfileEntity?

  @Query("SELECT COUNT(*) FROM device_profiles")
  suspend fun count(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(profiles: List<DeviceProfileEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(profile: DeviceProfileEntity): Long

  @Update
  suspend fun update(profile: DeviceProfileEntity)

  @Query("DELETE FROM device_profiles WHERE id = :id AND isCustom = 1")
  suspend fun deleteCustomById(id: Long)
}

@Dao
interface BrowserSessionDao {
  @Query("SELECT * FROM browser_sessions ORDER BY updatedAt DESC")
  fun observeAll(): Flow<List<BrowserSessionEntity>>

  @Query("SELECT * FROM browser_sessions ORDER BY updatedAt DESC")
  suspend fun getAll(): List<BrowserSessionEntity>

  @Query("SELECT * FROM browser_sessions WHERE id = :id")
  suspend fun getById(id: String): BrowserSessionEntity?

  @Query("SELECT * FROM browser_sessions WHERE id = :id")
  fun observeById(id: String): Flow<BrowserSessionEntity?>

  @Query("SELECT COUNT(*) FROM browser_sessions WHERE status = 'RUNNING'")
  suspend fun countRunning(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(session: BrowserSessionEntity)

  @Query("DELETE FROM browser_sessions WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("UPDATE browser_sessions SET status = 'PAUSED' WHERE status = 'RUNNING'")
  suspend fun pauseAllRunning()
}

@Dao
interface SessionLogDao {
  @Query("SELECT * FROM session_logs WHERE sessionId = :sessionId ORDER BY timestamp DESC, id DESC LIMIT 200")
  fun observeForSession(sessionId: String): Flow<List<SessionLogEntity>>

  @Insert
  suspend fun insert(log: SessionLogEntity)

  @Query("DELETE FROM session_logs WHERE sessionId = :sessionId")
  suspend fun deleteForSession(sessionId: String)
}

@Dao
interface WebsiteTestDao {
  @Query("SELECT * FROM website_tests ORDER BY testedAt DESC, id DESC")
  fun observeAll(): Flow<List<WebsiteTestEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(test: WebsiteTestEntity): Long

  @Update
  suspend fun update(test: WebsiteTestEntity)

  @Query("DELETE FROM website_tests WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM website_tests")
  suspend fun deleteAll()

  @Query("UPDATE website_tests SET status = 'STOPPED', errorMessage = COALESCE(errorMessage, 'Test stopped by user') WHERE status = 'RUNNING'")
  suspend fun stopAllRunning()
}

@Dao
interface AppSettingsDao {
  @Query("SELECT * FROM app_settings WHERE id = 1")
  fun observe(): Flow<AppSettingsEntity?>

  @Query("SELECT * FROM app_settings WHERE id = 1")
  suspend fun get(): AppSettingsEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(settings: AppSettingsEntity)
}

@Dao
interface ErrorLogDao {
  @Query("SELECT * FROM error_logs ORDER BY timestamp DESC, id DESC LIMIT 250")
  fun observeAll(): Flow<List<ErrorLogEntity>>

  @Insert
  suspend fun insert(error: ErrorLogEntity)

  @Query("DELETE FROM error_logs")
  suspend fun clearAll()
}

@Dao
interface ActivityEventDao {
  @Query("SELECT * FROM activity_events ORDER BY timestamp DESC, id DESC LIMIT 30")
  fun observeRecent(): Flow<List<ActivityEventEntity>>

  @Insert
  suspend fun insert(event: ActivityEventEntity)

  @Query("DELETE FROM activity_events")
  suspend fun clearAll()
}
