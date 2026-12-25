package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.browser.BrowserSessionManager
import com.example.data.db.AppDatabase
import com.example.data.db.BrowserSessionEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import com.example.data.repository.AppRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseAndSessionIsolationTest {

  private lateinit var context: Context
  private lateinit var db: AppDatabase
  private lateinit var repository: AppRepository

  @Before
  fun setup() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    repository = AppRepository(db)
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `seeds 30+ manufacturers across Android 7-16 and desktop platforms`() = runBlocking {
    repository.ensureSeeded()
    val profiles = repository.getAllDeviceProfiles()
    val brands = profiles.map { it.brand }.distinct()
    assertTrue("Expected at least 30 manufacturers, got ${brands.size}", brands.size >= 30)

    val androidVersions = profiles.mapNotNull { it.androidMajorVersion }.toSet()
    for (ver in 7..16) {
      assertTrue("Missing Android $ver profile", ver in androidVersions)
    }
    assertTrue(profiles.any { it.category == "Windows" && it.osVersion.contains("10") })
    assertTrue(profiles.any { it.category == "Windows" && it.osVersion.contains("11") })
    assertTrue(profiles.any { it.category == "macOS" })
    assertTrue(profiles.any { it.category == "MacBook" })

    for (p in profiles) {
      assertTrue("Missing RAM on ${p.name}", p.ramProfile.contains("GB"))
      assertTrue("Missing ROM on ${p.name}", p.storageProfile.contains("GB") || p.storageProfile.contains("TB"))
      assertTrue("Invalid resolution on ${p.name}", Regex("""\d+\s*x\s*\d+""").matches(p.screenResolution))
      assertTrue("Missing UA on ${p.name}", p.userAgent.startsWith("Mozilla/5.0"))
    }
  }

  @Test
  fun `deduplicates proxies and persists settings and error logs in SQLite`() = runBlocking {
    repository.ensureSeeded()
    val p1 = ProxyEntity(host = "10.0.0.1", port = 8080, protocol = ProxyProtocol.HTTP.name)
    val p1Dup = ProxyEntity(host = "10.0.0.1", port = 8080, protocol = ProxyProtocol.HTTP.name)
    val p2 = ProxyEntity(host = "10.0.0.1", port = 8080, protocol = ProxyProtocol.SOCKS5.name)

    val (added, skipped) = repository.insertProxiesDeduplicated(listOf(p1, p1Dup, p2))
    assertEquals(2, added)
    assertEquals(1, skipped)

    val saved = repository.getAllProxies()
    assertEquals(2, saved.size)

    repository.logError("PROXY_ENGINE", "Timeout", "SocketTimeoutException on 10.0.0.1:8080")
    val errors = repository.errorLogs.first()
    assertEquals(1, errors.size)
  }

  @Test
  fun `isolates cookies and disk cache between browser sessions and resets independently`() {
    val manager = BrowserSessionManager(context)
    val sessionA = BrowserSessionEntity(
      id = "SES-AAAAAA",
      name = "Session A",
      profileKey = "prof_a",
      proxyLabel = "Direct",
      deviceProfileId = 1,
      deviceProfileName = "Pixel",
      browserEngine = "Isolated",
      targetUrl = "https://example.com",
      currentUrl = "https://example.com"
    )
    val sessionB = BrowserSessionEntity(
      id = "SES-BBBBBB",
      name = "Session B",
      profileKey = "prof_b",
      proxyLabel = "Direct",
      deviceProfileId = 2,
      deviceProfileName = "Samsung",
      browserEngine = "Isolated",
      targetUrl = "https://example.org",
      currentUrl = "https://example.org"
    )

    val ctxA = manager.getOrCreateContext(sessionA, null, 10)
    val ctxB = manager.getOrCreateContext(sessionB, null, 10)

    val url = "https://example.com".toHttpUrl()
    ctxA.cookieJar.saveFromResponse(
      url,
      listOf(Cookie.Builder().name("sid").value("token_a").domain("example.com").build())
    )
    ctxB.cookieJar.saveFromResponse(
      url,
      listOf(Cookie.Builder().name("sid").value("token_b").domain("example.com").build())
    )

    assertEquals("token_a", ctxA.cookieJar.loadForRequest(url).first().value)
    assertEquals("token_b", ctxB.cookieJar.loadForRequest(url).first().value)

    // Resetting session A must NOT affect session B
    manager.resetSessionData(sessionA.id, sessionA.profileKey)
    assertEquals(0, manager.getCookieCount(sessionA.id))
    assertEquals(1, manager.getCookieCount(sessionB.id))
    assertEquals("token_b", ctxB.cookieJar.loadForRequest(url).first().value)

    manager.releaseContext(sessionB.id)
  }

  @Test
  fun `supports bulk 1500+ proxy import with exact deduplication`() = runBlocking {
    repository.ensureSeeded()
    val batch = (1..1500).map { idx ->
      val octet3 = idx / 250
      val octet4 = (idx % 250) + 1
      ProxyEntity(
        host = "10.10.$octet3.$octet4",
        port = 8000 + (idx % 100),
        protocol = if (idx % 2 == 0) ProxyProtocol.HTTP.name else ProxyProtocol.SOCKS5.name
      )
    }
    val duplicates = batch.take(100)
    val (added, skipped) = repository.insertProxiesDeduplicated(batch + duplicates)
    assertEquals(1500, added)
    assertEquals(100, skipped)
    assertEquals(1500, repository.getAllProxies().size)
  }

  @Test
  fun `auto-picks random Android device profile without repeating previous profile`() = runBlocking {
    repository.ensureSeeded()
    val first = repository.pickRandomAndroidOrAnyProfile(excludeProfileId = null, preferAndroid = true)
    assertTrue("Expected a valid Android profile", first != null && first.category == "Android")

    repeat(10) {
      val next = repository.pickRandomAndroidOrAnyProfile(excludeProfileId = first!!.id, preferAndroid = true)
      assertTrue(next != null && next.category == "Android")
      assertTrue("Expected random profile to differ from excluded ID", next!!.id != first.id)
      assertTrue(next.ramProfile.isNotBlank() && next.storageProfile.isNotBlank())
    }
  }

  @Test
  fun `persists configurable dwell duration and auto-randomize setting`() = runBlocking {
    repository.ensureSeeded()
    val updated = repository.getSettings().copy(
      websiteTestDwellSeconds = 42,
      autoRandomizeProfile = false
    )
    repository.updateSettings(updated)

    val loaded = repository.getSettings()
    assertEquals(42, loaded.websiteTestDwellSeconds)
    assertEquals(false, loaded.autoRandomizeProfile)
  }
}
