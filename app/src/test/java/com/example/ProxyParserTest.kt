package com.example

import com.example.data.db.ProxyProtocol
import com.example.network.ProxyParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyParserTest {

  @Test
  fun `parses multiline mixed protocol proxies and detects duplicates and invalid lines`() {
    val raw = """
      # comment line
      http://192.168.1.10:8080
      https://user1:pass1@proxy.example.com:443
      socks4://10.0.0.5:1080
      socks5://alice:secret@203.0.113.9:1080
      198.51.100.2:3128
      198.51.100.3:8888:bob:pw
      http://192.168.1.10:8080
      bad_port:99999
      ftp://1.2.3.4:21
    """.trimIndent()

    val result = ProxyParser.parseBulk(raw, defaultProtocol = ProxyProtocol.HTTP)
    assertEquals(6, result.valid.size)
    assertEquals(1, result.duplicateInInputCount)
    assertEquals(2, result.invalid.size)

    assertEquals("HTTP", result.valid[0].protocol)
    assertEquals("HTTPS", result.valid[1].protocol)
    assertEquals("user1", result.valid[1].username)
    assertEquals("SOCKS4", result.valid[2].protocol)
    assertEquals("SOCKS5", result.valid[3].protocol)
    assertEquals("alice", result.valid[3].username)
    assertEquals("HTTP", result.valid[4].protocol)
    assertEquals("bob", result.valid[5].username)
    assertEquals("pw", result.valid[5].password)

    val exported = ProxyParser.formatExport(result.valid)
    assertTrue(exported.contains("socks5://alice:secret@203.0.113.9:1080"))
    assertTrue(exported.contains("http://192.168.1.10:8080"))

    val bareIp = ProxyParser.parseBulk("38.188.49.183")
    assertEquals(0, bareIp.valid.size)
    assertEquals(1, bareIp.invalid.size)
    assertTrue(bareIp.invalid.first().reason.contains("Missing port"))
  }
}
