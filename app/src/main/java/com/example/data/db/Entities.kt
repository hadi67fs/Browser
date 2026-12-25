package com.example.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ProxyProtocol(val scheme: String, val displayName: String) {
  HTTP("http", "HTTP"),
  HTTPS("https", "HTTPS"),
  SOCKS4("socks4", "SOCKS4"),
  SOCKS5("socks5", "SOCKS5");

  companion object {
    fun fromString(value: String): ProxyProtocol =
      entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) } ?: HTTP
  }
}

enum class ProxyStatus {
  UNTESTED,
  TESTING,
  WORKING,
  FAILED
}

enum class SessionStatus {
  IDLE,
  RUNNING,
  PAUSED,
  STOPPED,
  ERROR
}

enum class TestStatus {
  RUNNING,
  PASSED,
  FAILED,
  STOPPED
}

enum class ThemePreference(val label: String) {
  SYSTEM("System"),
  DARK("Dark"),
  LIGHT("Light");

  companion object {
    fun fromString(value: String): ThemePreference =
      entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SYSTEM
  }
}

@Entity(
  tableName = "proxies",
  indices = [Index(value = ["protocol", "host", "port"], unique = true)]
)
data class ProxyEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val host: String,
  val port: Int,
  val protocol: String,
  val username: String? = null,
  val password: String? = null,
  val status: String = ProxyStatus.UNTESTED.name,
  val responseTimeMs: Long? = null,
  val country: String? = null,
  val countryCode: String? = null,
  val region: String? = null,
  val city: String? = null,
  val timezone: String? = null,
  val utcOffsetSeconds: Int? = null,
  val exitIp: String? = null,
  val lastError: String? = null,
  val lastTestedAt: Long? = null,
  val createdAt: Long = System.currentTimeMillis()
) {
  fun normalizedEndpoint(): String = "${protocol.lowercase()}://$host:$port"

  fun displayAddress(): String =
    if (!username.isNullOrBlank()) "${protocol.lowercase()}://$username@$host:$port"
    else "${protocol.lowercase()}://$host:$port"

  fun formattedLocation(): String {
    val parts = listOfNotNull(
      city?.takeIf { it.isNotBlank() },
      region?.takeIf { it.isNotBlank() },
      country?.takeIf { it.isNotBlank() }
    )
    return if (parts.isNotEmpty()) parts.joinToString(", ") else "Unknown"
  }
}

@Entity(tableName = "device_profiles")
data class DeviceProfileEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val brand: String,
  val category: String, // Android, Windows, macOS, MacBook
  val osVersion: String,
  val androidMajorVersion: Int? = null, // 7..16 for Android
  val ramProfile: String,
  val storageProfile: String,
  val screenResolution: String,
  val screenSize: String,
  val browserCompatibility: String,
  val userAgent: String,
  val viewportWidthDp: Int,
  val viewportHeightDp: Int,
  val devicePixelRatio: Float,
  val isCustom: Boolean = false
)

@Entity(tableName = "browser_sessions")
data class BrowserSessionEntity(
  @PrimaryKey val id: String,
  val name: String,
  val profileKey: String,
  val proxyId: Long? = null,
  val proxyLabel: String,
  val proxyStatusSnapshot: String = ProxyStatus.UNTESTED.name,
  val deviceProfileId: Long,
  val deviceProfileName: String,
  val browserEngine: String,
  val targetUrl: String,
  val currentUrl: String,
  val status: String = SessionStatus.IDLE.name,
  val autoAssigned: Boolean = false,
  val cookieCount: Int = 0,
  val cacheBytes: Long = 0L,
  val startedAt: Long? = null,
  val updatedAt: Long = System.currentTimeMillis(),
  val createdAt: Long = System.currentTimeMillis()
)

@Entity(
  tableName = "session_logs",
  indices = [Index(value = ["sessionId"])]
)
data class SessionLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sessionId: String,
  val level: String, // INFO, NET, WARN, ERROR
  val message: String,
  val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "website_tests")
data class WebsiteTestEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val url: String,
  val proxyId: Long? = null,
  val proxyLabel: String,
  val deviceProfileId: Long? = null,
  val deviceProfileName: String,
  val sessionId: String? = null,
  val status: String = TestStatus.RUNNING.name,
  val httpStatusCode: Int? = null,
  val httpProtocol: String? = null,
  val contentType: String? = null,
  val contentLengthBytes: Long? = null,
  val ttfbMs: Long? = null,
  val loadDurationMs: Long? = null,
  val pageTitle: String? = null,
  val renderingSummary: String? = null,
  val headersSummary: String? = null,
  val errorMessage: String? = null,
  val proxyExitIp: String? = null,
  val proxyLocation: String? = null,
  val proxyTimezone: String? = null,
  val dwellSeconds: Int = 0,
  val deviceSpecs: String? = null,
  val testedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
  @PrimaryKey val id: Int = 1,
  val themeMode: String = ThemePreference.SYSTEM.name,
  val proxyTimeoutSeconds: Int = 10,
  val proxyConcurrencyLimit: Int = 5,
  val maxActiveSessions: Int = 3,
  val defaultProxyProtocol: String = ProxyProtocol.HTTP.name,
  val proxyTestTargetUrl: String = "https://httpbin.org/ip",
  val enableGeoIpLookup: Boolean = true,
  val respectRateLimits: Boolean = true,
  val websiteTestDwellSeconds: Int = 15,
  val autoRandomizeProfile: Boolean = true
)

@Entity(tableName = "error_logs")
data class ErrorLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val source: String,
  val summary: String,
  val details: String,
  val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "activity_events")
data class ActivityEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val category: String, // PROXY, SESSION, WEBSITE_TEST, ERROR
  val title: String,
  val subtitle: String,
  val isError: Boolean = false,
  val timestamp: Long = System.currentTimeMillis()
)
