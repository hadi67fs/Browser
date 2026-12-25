package com.example

import com.example.data.catalog.DeviceProfileCatalog
import com.example.data.db.AppSettingsEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import com.example.network.GeoIpDetails
import com.example.network.ProxyTestingEngine
import com.example.network.TimezoneLocaleHelper
import com.example.network.WebsiteTestingEngine
import com.example.network.applyGeoDetails
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyAndWebsiteEngineTest {

  @Test
  fun `tests local HTTP proxy connectivity, website loading, and failure handling`() = runBlocking {
    val pool = Executors.newCachedThreadPool()
    // 1. Local target HTTP server
    val targetServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val targetPort = targetServer.localPort
    val targetThread = pool.submit {
      while (!targetServer.isClosed) {
        val client = runCatching { targetServer.accept() }.getOrNull() ?: break
        pool.submit {
          client.use { sock ->
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            var line = reader.readLine()
            val reqLine = line.orEmpty()
            while (!line.isNullOrEmpty()) {
              line = reader.readLine()
            }
            val body = if (reqLine.contains("/ip")) {
              """{"origin":"127.0.0.1"}"""
            } else {
              """<html><head><meta name="viewport" content="width=device-width, initial-scale=1.0"><title>Local Test Page</title></head><body>OK</body></html>"""
            }
            val contentType = if (reqLine.contains("/ip")) "application/json" else "text/html"
            val resp = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
            sock.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
            sock.getOutputStream().flush()
          }
        }
      }
    }

    // 2. Local HTTP forward proxy server
    val proxyServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val proxyPort = proxyServer.localPort
    val proxyThread = pool.submit {
      while (!proxyServer.isClosed) {
        val client = runCatching { proxyServer.accept() }.getOrNull() ?: break
        pool.submit {
          client.use { c ->
            val reader = BufferedReader(InputStreamReader(c.getInputStream()))
            val reqLine = reader.readLine() ?: return@use
            val headers = mutableListOf<String>()
            while (true) {
              val h = reader.readLine() ?: break
              if (h.isEmpty()) break
              headers.add(h)
            }
            // Forward GET http://127.0.0.1:<targetPort>/... to targetServer
            val parts = reqLine.split(" ")
            val path = if (parts.size >= 2) parts[1].substringAfter("127.0.0.1:$targetPort", "/") else "/"
            Socket("127.0.0.1", targetPort).use { upstream ->
              val out = upstream.getOutputStream()
              out.write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:$targetPort\r\nConnection: close\r\n\r\n".toByteArray())
              out.flush()
              upstream.getInputStream().copyTo(c.getOutputStream())
              c.getOutputStream().flush()
            }
          }
        }
      }
    }

    // 3. Local SOCKS5 proxy server (minimal RFC 1928)
    val socksServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val socksPort = socksServer.localPort
    val socksThread = pool.submit {
      while (!socksServer.isClosed) {
        val client = runCatching { socksServer.accept() }.getOrNull() ?: break
        pool.submit {
          client.use { c ->
            val inp = c.getInputStream()
            val out = c.getOutputStream()
            val ver = inp.read()
            val nMethods = inp.read()
            val methods = ByteArray(nMethods)
            inp.read(methods)
            out.write(byteArrayOf(0x05, 0x00)) // No auth
            out.flush()

            val hdr = ByteArray(4)
            inp.read(hdr)
            val atyp = hdr[3].toInt() and 0xFF
            val host = when (atyp) {
              0x01 -> {
                val b = ByteArray(4)
                inp.read(b)
                InetAddress.getByAddress(b).hostAddress!!
              }
              0x03 -> {
                val len = inp.read()
                val b = ByteArray(len)
                inp.read(b)
                String(b, StandardCharsets.US_ASCII)
              }
              else -> "127.0.0.1"
            }
            val portHi = inp.read()
            val portLo = inp.read()
            val dstPort = (portHi shl 8) or portLo

            Socket(host, dstPort).use { upstream ->
              out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0))
              out.flush()
              val f1 = pool.submit { runCatching { inp.copyTo(upstream.getOutputStream()) } }
              val f2 = pool.submit { runCatching { upstream.getInputStream().copyTo(out) } }
              f1.get()
              f2.get()
            }
          }
        }
      }
    }

    try {
      val settings = AppSettingsEntity(
        proxyTimeoutSeconds = 5,
        proxyTestTargetUrl = "http://127.0.0.1:$targetPort/ip",
        enableGeoIpLookup = false
      )
      val proxyEngine = ProxyTestingEngine()

      // Test HTTP proxy
      val httpProxy = ProxyEntity(host = "127.0.0.1", port = proxyPort, protocol = ProxyProtocol.HTTP.name)
      val httpOutcome = proxyEngine.testProxy(httpProxy, settings)
      assertTrue("Expected HTTP proxy working, got error: ${httpOutcome.errorMessage}", httpOutcome.working)
      assertEquals("127.0.0.1", httpOutcome.exitIp)
      assertTrue(httpOutcome.responseTimeMs >= 1L)

      // Test SOCKS5 proxy
      val socksProxy = ProxyEntity(host = "127.0.0.1", port = socksPort, protocol = ProxyProtocol.SOCKS5.name)
      val socksOutcome = proxyEngine.testProxy(socksProxy, settings)
      assertTrue("Expected SOCKS5 proxy working, got error: ${socksOutcome.errorMessage}", socksOutcome.working)
      assertEquals("127.0.0.1", socksOutcome.exitIp)

      // Test automatic protocol detection (unlabeled SOCKS5 server marked as HTTP)
      val unlabeledSocks = ProxyEntity(host = "127.0.0.1", port = socksPort, protocol = ProxyProtocol.HTTP.name)
      val probedOutcome = proxyEngine.testProxy(unlabeledSocks, settings, autoProbeProtocol = true)
      assertTrue("Expected auto-probe to detect SOCKS5, got: ${probedOutcome.errorMessage}", probedOutcome.working)
      assertEquals(ProxyProtocol.SOCKS5.name, probedOutcome.detectedProtocol)

      // Test failing proxy (closed port)
      val deadPort = ServerSocket(0).use { it.localPort }
      val deadProxy = ProxyEntity(host = "127.0.0.1", port = deadPort, protocol = ProxyProtocol.SOCKS5.name)
      val deadOutcome = proxyEngine.testProxy(deadProxy, settings)
      assertFalse(deadOutcome.working)
      assertNotNull(deadOutcome.errorMessage)

      // Test WebsiteTestingEngine through HTTP proxy with a DeviceProfile
      val websiteEngine = WebsiteTestingEngine()
      val profile = DeviceProfileCatalog.defaultProfiles().first()
      val webOutcome = websiteEngine.runTest(
        url = "http://127.0.0.1:$targetPort/page",
        proxy = httpProxy,
        profile = profile,
        settings = settings
      )
      assertTrue("Expected website test to pass, got: ${webOutcome.errorMessage}", webOutcome.passed)
      assertEquals(200, webOutcome.httpStatusCode)
      assertEquals("Local Test Page", webOutcome.pageTitle)
      assertTrue(webOutcome.renderingSummary?.contains("Responsive viewport meta present") == true)
    } finally {
      runCatching { targetServer.close() }
      runCatching { proxyServer.close() }
      runCatching { socksServer.close() }
      targetThread.cancel(true)
      proxyThread.cancel(true)
      socksThread.cancel(true)
      pool.shutdownNow()
    }
  }

  @Test
  fun `builds proxy-aligned timezone, locale, Accept-Language, and WebView JS shim`() {
    val baseProxy = ProxyEntity(host = "198.51.100.10", port = 8080, protocol = ProxyProtocol.HTTP.name)
    val enriched = baseProxy.applyGeoDetails(
      GeoIpDetails(
        country = "Germany",
        countryCode = "DE",
        region = "Hesse",
        city = "Frankfurt am Main",
        timezone = "Europe/Berlin",
        utcOffsetSeconds = 3600,
        exitIp = "198.51.100.10"
      )
    )

    assertEquals("Frankfurt am Main, Hesse, Germany", enriched.formattedLocation())

    val ctx = TimezoneLocaleHelper.buildContext(enriched)
    assertEquals("198.51.100.10", ctx.exitIp)
    assertEquals("Europe/Berlin", ctx.ianaTimezone)
    assertEquals(3600, ctx.utcOffsetSeconds)
    assertEquals("de-DE", ctx.jsLocaleTag)
    assertEquals("de-DE,de;q=0.9,en;q=0.8", ctx.acceptLanguageHeader)

    val shim = TimezoneLocaleHelper.buildWebViewTimezoneShim(ctx)
    assertTrue(shim.contains("var targetTz = 'Europe/Berlin';"))
    assertTrue(shim.contains("var targetLocale = 'de-DE';"))
    assertTrue(shim.contains("var targetOffset = -60;"))

    assertEquals("UTC+1", TimezoneLocaleHelper.formatUtcOffset(3600))
    assertEquals("UTC-5", TimezoneLocaleHelper.formatUtcOffset(-18000))
    assertEquals("UTC+5:30", TimezoneLocaleHelper.formatUtcOffset(19800))
  }
}
