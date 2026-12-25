package com.example.data.repository

import com.example.data.catalog.DeviceProfileCatalog
import com.example.data.db.ActivityEventEntity
import com.example.data.db.AppDatabase
import com.example.data.db.AppSettingsEntity
import com.example.data.db.BrowserSessionEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ErrorLogEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.SessionLogEntity
import com.example.data.db.WebsiteTestEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AppRepository(private val db: AppDatabase) {

  val proxies: Flow<List<ProxyEntity>> = db.proxyDao().observeAll()
  val deviceProfiles: Flow<List<DeviceProfileEntity>> = db.deviceProfileDao().observeAll()
  val sessions: Flow<List<BrowserSessionEntity>> = db.browserSessionDao().observeAll()
  val websiteTests: Flow<List<WebsiteTestEntity>> = db.websiteTestDao().observeAll()
  val errorLogs: Flow<List<ErrorLogEntity>> = db.errorLogDao().observeAll()
  val recentActivity: Flow<List<ActivityEventEntity>> = db.activityEventDao().observeRecent()
  val settings: Flow<AppSettingsEntity> = db.appSettingsDao().observe().map { it ?: AppSettingsEntity() }

  suspend fun ensureSeeded() {
    if (db.appSettingsDao().get() == null) {
      db.appSettingsDao().upsert(AppSettingsEntity())
    }
    val defaults = DeviceProfileCatalog.defaultProfiles()
    if (db.deviceProfileDao().count() == 0) {
      db.deviceProfileDao().insertAll(defaults)
    } else {
      val existing = db.deviceProfileDao().getAll().filter { !it.isCustom }
      for (def in defaults) {
        val match = existing.firstOrNull {
          it.brand == def.brand &&
            it.category == def.category &&
            (it.name == def.name || (def.name == "Redmi Note 14 Pro 5G" && it.name == "Redmi Note 14 Pro"))
        }
        if (match == null) {
          db.deviceProfileDao().insert(def)
        } else {
          val updated = def.copy(id = match.id)
          if (match != updated) {
            db.deviceProfileDao().update(updated)
          }
        }
      }
    }
    db.proxyDao().resetStuckTesting()
    db.websiteTestDao().stopAllRunning()
  }

  suspend fun getSettings(): AppSettingsEntity {
    return db.appSettingsDao().get() ?: AppSettingsEntity().also { db.appSettingsDao().upsert(it) }
  }

  suspend fun updateSettings(settings: AppSettingsEntity) {
    db.appSettingsDao().upsert(settings)
  }

  suspend fun resetSettings() {
    db.appSettingsDao().upsert(AppSettingsEntity())
  }

  suspend fun getAllProxies(): List<ProxyEntity> = db.proxyDao().getAll()

  suspend fun getProxyById(id: Long): ProxyEntity? = db.proxyDao().getById(id)

  suspend fun insertProxiesDeduplicated(candidates: List<ProxyEntity>): Pair<Int, Int> {
    if (candidates.isEmpty()) return 0 to 0

    val existingKeys = db.proxyDao().getExistingNormalizedKeys().toHashSet()
    val toInsert = ArrayList<ProxyEntity>(candidates.size)
    var skippedDuplicates = 0

    for (candidate in candidates) {
      val key = candidate.normalizedEndpoint()
      if (existingKeys.add(key)) {
        toInsert.add(candidate)
      } else {
        skippedDuplicates++
      }
    }

    var added = 0
    for (chunk in toInsert.chunked(250)) {
      val rowIds = db.proxyDao().insertAll(chunk)
      for (id in rowIds) {
        if (id != -1L) added++ else skippedDuplicates++
      }
    }

    if (added > 0) {
      logActivity(
        category = "PROXY",
        title = "Imported $added proxy endpoint${if (added == 1) "" else "s"}",
        subtitle = if (skippedDuplicates > 0) "$skippedDuplicates duplicate(s) skipped" else "Ready for connectivity testing"
      )
    }
    return added to skippedDuplicates
  }

  suspend fun updateProxy(proxy: ProxyEntity) {
    val existing = db.proxyDao().findDuplicate(proxy.protocol, proxy.host, proxy.port)
    if (existing != null && existing.id != proxy.id) {
      db.proxyDao().update(proxy.copy(id = existing.id))
      db.proxyDao().deleteById(proxy.id)
    } else {
      db.proxyDao().update(proxy)
    }
  }

  suspend fun resetStuckTestingProxies() = db.proxyDao().resetStuckTesting()

  suspend fun deleteProxy(id: Long) = db.proxyDao().deleteById(id)

  suspend fun deleteFailedProxies() = db.proxyDao().deleteByStatus("FAILED")

  suspend fun clearAllProxies() = db.proxyDao().deleteAll()

  suspend fun getAllDeviceProfiles(): List<DeviceProfileEntity> = db.deviceProfileDao().getAll()

  suspend fun pickRandomAndroidOrAnyProfile(
    excludeProfileId: Long? = null,
    preferAndroid: Boolean = true
  ): DeviceProfileEntity? {
    val all = db.deviceProfileDao().getAll()
    if (all.isEmpty()) return null
    val pool = if (preferAndroid) {
      all.filter { it.category == "Android" }.ifEmpty { all }
    } else {
      all
    }
    val nonRepeating = if (excludeProfileId != null && pool.size > 1) {
      pool.filter { it.id != excludeProfileId }
    } else {
      pool
    }
    return nonRepeating.random()
  }

  suspend fun getDeviceProfileById(id: Long): DeviceProfileEntity? = db.deviceProfileDao().getById(id)

  suspend fun saveCustomProfile(profile: DeviceProfileEntity): Long {
    val id = db.deviceProfileDao().insert(profile.copy(isCustom = true))
    logActivity("PROFILE", "Added custom profile ${profile.name}", "${profile.brand} • ${profile.osVersion}")
    return id
  }

  suspend fun deleteCustomProfile(id: Long) = db.deviceProfileDao().deleteCustomById(id)

  suspend fun getSessionById(id: String): BrowserSessionEntity? = db.browserSessionDao().getById(id)

  fun observeSessionById(id: String): Flow<BrowserSessionEntity?> = db.browserSessionDao().observeById(id)

  fun observeSessionLogs(sessionId: String): Flow<List<SessionLogEntity>> =
    db.sessionLogDao().observeForSession(sessionId)

  suspend fun getAllSessions(): List<BrowserSessionEntity> = db.browserSessionDao().getAll()

  suspend fun countRunningSessions(): Int = db.browserSessionDao().countRunning()

  suspend fun upsertSession(session: BrowserSessionEntity) = db.browserSessionDao().upsert(session)

  suspend fun deleteSession(sessionId: String) {
    db.sessionLogDao().deleteForSession(sessionId)
    db.browserSessionDao().deleteById(sessionId)
  }

  suspend fun addSessionLog(sessionId: String, level: String, message: String) {
    db.sessionLogDao().insert(SessionLogEntity(sessionId = sessionId, level = level, message = message))
  }

  suspend fun clearSessionLogs(sessionId: String) {
    db.sessionLogDao().deleteForSession(sessionId)
  }

  suspend fun pauseAllRunningSessions() {
    db.browserSessionDao().pauseAllRunning()
  }

  suspend fun insertWebsiteTest(test: WebsiteTestEntity): Long = db.websiteTestDao().insert(test)

  suspend fun updateWebsiteTest(test: WebsiteTestEntity) = db.websiteTestDao().update(test)

  suspend fun deleteWebsiteTest(id: Long) = db.websiteTestDao().deleteById(id)

  suspend fun clearWebsiteTests() = db.websiteTestDao().deleteAll()

  suspend fun stopAllRunningWebsiteTests() = db.websiteTestDao().stopAllRunning()

  suspend fun logError(source: String, summary: String, details: String) {
    db.errorLogDao().insert(ErrorLogEntity(source = source, summary = summary, details = details))
    logActivity("ERROR", summary, "$source: ${details.take(90)}", isError = true)
  }

  suspend fun clearErrorLogs() = db.errorLogDao().clearAll()

  suspend fun logActivity(category: String, title: String, subtitle: String, isError: Boolean = false) {
    db.activityEventDao().insert(
      ActivityEventEntity(category = category, title = title, subtitle = subtitle, isError = isError)
    )
  }

  suspend fun clearActivity() = db.activityEventDao().clearAll()
}
