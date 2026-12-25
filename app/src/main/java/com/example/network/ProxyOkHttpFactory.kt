package com.example.network

import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Cache
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * Builds isolated OkHttpClient instances configured for HTTP, HTTPS, SOCKS4, or SOCKS5 proxies
 * without relying on global static java.net.Authenticator state.
 */
object ProxyOkHttpFactory {

  private val ipv4LiteralRegex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")

  private val ipv4FirstDns = object : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
      return Dns.SYSTEM.lookup(hostname).sortedBy { if (it is Inet4Address) 0 else 1 }
    }
  }

  fun isTcpReachable(host: String, port: Int, timeoutMs: Int): Boolean {
    return runCatching {
      Socket().use { socket ->
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), timeoutMs.coerceIn(1500, 15000))
        true
      }
    }.getOrDefault(false)
  }

  fun createClient(
    proxy: ProxyEntity?,
    timeoutSeconds: Int,
    cookieJar: CookieJar = CookieJar.NO_COOKIES,
    cache: Cache? = null,
    followRedirects: Boolean = true,
    baseClient: OkHttpClient? = null
  ): OkHttpClient {
    val timeout = timeoutSeconds.coerceIn(2, 60).toLong()
    val builder = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
      .dns(ipv4FirstDns)
      .connectTimeout(timeout, TimeUnit.SECONDS)
      .readTimeout(timeout, TimeUnit.SECONDS)
      .writeTimeout(timeout, TimeUnit.SECONDS)
      .callTimeout((timeout * 2).coerceAtLeast(12L), TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .cookieJar(cookieJar)
      .followRedirects(followRedirects)
      .followSslRedirects(followRedirects)

    if (cache != null) {
      builder.cache(cache)
    }

    if (proxy == null) {
      return builder.build()
    }

    val protocol = ProxyProtocol.fromString(proxy.protocol)
    when (protocol) {
      ProxyProtocol.HTTP -> {
        builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
        if (!proxy.username.isNullOrBlank()) {
          builder.proxyAuthenticator { _, response ->
            if (response.request.header("Proxy-Authorization") != null) {
              null // Avoid infinite retry loop on bad credentials
            } else {
              val cred = Credentials.basic(proxy.username, proxy.password.orEmpty())
              response.request.newBuilder()
                .header("Proxy-Authorization", cred)
                .build()
            }
          }
        }
      }

      ProxyProtocol.HTTPS, ProxyProtocol.SOCKS4, ProxyProtocol.SOCKS5 -> {
        builder.proxy(Proxy.NO_PROXY)
        builder.socketFactory(TunnelSocketFactory(proxy, protocol, (timeout * 1000).toInt()))
      }
    }

    return builder.build()
  }
}

private class TunnelSocketFactory(
  private val proxy: ProxyEntity,
  private val protocol: ProxyProtocol,
  private val defaultTimeoutMs: Int
) : SocketFactory() {

  override fun createSocket(): Socket = TunneledProxySocket(proxy, protocol, defaultTimeoutMs)

  override fun createSocket(host: String, port: Int): Socket {
    val s = TunneledProxySocket(proxy, protocol, defaultTimeoutMs)
    s.connect(InetSocketAddress.createUnresolved(host, port), defaultTimeoutMs)
    return s
  }

  override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
    createSocket(host, port)

  override fun createSocket(host: InetAddress, port: Int): Socket {
    val s = TunneledProxySocket(proxy, protocol, defaultTimeoutMs)
    s.connect(InetSocketAddress(host, port), defaultTimeoutMs)
    return s
  }

  override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
    createSocket(address, port)
}

/**
 * Socket wrapper that establishes a tunnel through an HTTPS CONNECT, SOCKS4/4a, or SOCKS5 proxy
 * when OkHttp calls connect(targetEndpoint, timeout).
 */
private class TunneledProxySocket(
  private val proxy: ProxyEntity,
  private val protocol: ProxyProtocol,
  private val defaultTimeoutMs: Int
) : Socket() {

  private var underlying: Socket = Socket()

  override fun connect(endpoint: SocketAddress) {
    connect(endpoint, defaultTimeoutMs)
  }

  override fun connect(endpoint: SocketAddress, timeout: Int) {
    val inetTarget = endpoint as? InetSocketAddress
      ?: throw IOException("Unsupported SocketAddress type: ${endpoint::class.java.simpleName}")
    val effectiveTimeout = if (timeout > 0) timeout else defaultTimeoutMs

    val rawSocket = Socket()
    rawSocket.soTimeout = effectiveTimeout
    rawSocket.tcpNoDelay = true
    try {
      rawSocket.connect(InetSocketAddress(proxy.host, proxy.port), effectiveTimeout)
      val targetHost = inetTarget.hostString
      val targetPort = inetTarget.port

      underlying = when (protocol) {
        ProxyProtocol.SOCKS4 -> {
          performSocks4Handshake(rawSocket, targetHost, targetPort, proxy.username)
          rawSocket
        }
        ProxyProtocol.SOCKS5 -> {
          performSocks5Handshake(rawSocket, targetHost, targetPort, proxy.username, proxy.password)
          rawSocket
        }
        ProxyProtocol.HTTPS -> {
          performHttpsConnectHandshake(rawSocket, proxy, targetHost, targetPort, effectiveTimeout)
        }
        ProxyProtocol.HTTP -> rawSocket
      }
    } catch (t: Throwable) {
      runCatching { rawSocket.close() }
      runCatching { underlying.close() }
      if (t is IOException) throw t else throw IOException(t.message ?: "Proxy tunnel failed", t)
    }
  }

  override fun getInputStream(): InputStream = underlying.getInputStream()
  override fun getOutputStream(): OutputStream = underlying.getOutputStream()
  override fun getInetAddress(): InetAddress = underlying.inetAddress
  override fun getLocalAddress(): InetAddress = underlying.localAddress
  override fun getPort(): Int = underlying.port
  override fun getLocalPort(): Int = underlying.localPort
  override fun getRemoteSocketAddress(): SocketAddress = underlying.remoteSocketAddress
  override fun getLocalSocketAddress(): SocketAddress = underlying.localSocketAddress
  override fun isConnected(): Boolean = underlying.isConnected
  override fun isClosed(): Boolean = underlying.isClosed
  override fun isBound(): Boolean = underlying.isBound
  override fun isInputShutdown(): Boolean = underlying.isInputShutdown
  override fun isOutputShutdown(): Boolean = underlying.isOutputShutdown
  override fun setSoTimeout(timeout: Int) { underlying.soTimeout = timeout }
  override fun getSoTimeout(): Int = underlying.soTimeout
  override fun setTcpNoDelay(on: Boolean) { underlying.tcpNoDelay = on }
  override fun getTcpNoDelay(): Boolean = underlying.tcpNoDelay
  override fun setKeepAlive(on: Boolean) { underlying.keepAlive = on }
  override fun getKeepAlive(): Boolean = underlying.getKeepAlive()
  override fun close() { underlying.close() }
}

private fun performHttpsConnectHandshake(
  rawSocket: Socket,
  proxy: ProxyEntity,
  targetHost: String,
  targetPort: Int,
  timeoutMs: Int
): Socket {
  val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
  val sslSocket = sslFactory.createSocket(rawSocket, proxy.host, proxy.port, true) as SSLSocket
  sslSocket.soTimeout = timeoutMs
  sslSocket.startHandshake()

  val out = sslSocket.outputStream
  val requestBuilder = StringBuilder()
    .append("CONNECT ").append(targetHost).append(":").append(targetPort).append(" HTTP/1.1\r\n")
    .append("Host: ").append(targetHost).append(":").append(targetPort).append("\r\n")
  if (!proxy.username.isNullOrBlank()) {
    val token = "${proxy.username}:${proxy.password.orEmpty()}".toByteArray(StandardCharsets.UTF_8)
    val encoded = Base64.getEncoder().encodeToString(token)
    requestBuilder.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
  }
  requestBuilder.append("\r\n")
  out.write(requestBuilder.toString().toByteArray(StandardCharsets.US_ASCII))
  out.flush()

  val input = BufferedInputStream(sslSocket.inputStream)
  val statusLine = readAsciiLine(input)
  if (!statusLine.startsWith("HTTP/") || !statusLine.contains(" 200")) {
    throw IOException("HTTPS proxy CONNECT rejected: $statusLine")
  }
  while (true) {
    val headerLine = readAsciiLine(input)
    if (headerLine.isEmpty()) break
  }
  return sslSocket
}

private fun performSocks4Handshake(
  socket: Socket,
  targetHost: String,
  targetPort: Int,
  username: String?
) {
  val out = socket.outputStream
  val input = socket.inputStream
  val userBytes = (username ?: "").toByteArray(StandardCharsets.UTF_8)

  val resolvedIpv4 = runCatching {
    val addr = InetAddress.getByName(targetHost)
    if (addr.address.size == 4) addr.address else null
  }.getOrNull()

  val packet = mutableListOf<Byte>()
  packet.add(0x04) // VN = 4
  packet.add(0x01) // CD = CONNECT
  packet.add(((targetPort shr 8) and 0xFF).toByte())
  packet.add((targetPort and 0xFF).toByte())

  if (resolvedIpv4 != null) {
    resolvedIpv4.forEach { packet.add(it) }
    userBytes.forEach { packet.add(it) }
    packet.add(0x00)
  } else {
    // SOCKS4a domain extension: 0.0.0.1
    packet.add(0x00)
    packet.add(0x00)
    packet.add(0x00)
    packet.add(0x01)
    userBytes.forEach { packet.add(it) }
    packet.add(0x00)
    targetHost.toByteArray(StandardCharsets.US_ASCII).forEach { packet.add(it) }
    packet.add(0x00)
  }

  out.write(packet.toByteArray())
  out.flush()

  val response = ByteArray(8)
  readFully(input, response)
  if (response[1].toInt() and 0xFF != 0x5A) {
    val code = response[1].toInt() and 0xFF
    throw IOException("SOCKS4 connection rejected (code 0x${code.toString(16)})")
  }
}

private fun performSocks5Handshake(
  socket: Socket,
  targetHost: String,
  targetPort: Int,
  username: String?,
  password: String?
) {
  val out = socket.outputStream
  val input = socket.inputStream
  val hasCreds = !username.isNullOrBlank()

  // 1. Greeting
  if (hasCreds) {
    out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
  } else {
    out.write(byteArrayOf(0x05, 0x01, 0x00))
  }
  out.flush()

  val methodReply = ByteArray(2)
  readFully(input, methodReply)
  if (methodReply[0].toInt() != 0x05) {
    throw IOException("Invalid SOCKS5 version byte: ${methodReply[0]}")
  }
  val selectedMethod = methodReply[1].toInt() and 0xFF
  when (selectedMethod) {
    0x00 -> Unit // No auth
    0x02 -> {
      if (!hasCreds) throw IOException("SOCKS5 proxy requires authentication")
      val uBytes = username!!.toByteArray(StandardCharsets.UTF_8)
      val pBytes = (password ?: "").toByteArray(StandardCharsets.UTF_8)
      if (uBytes.size > 255 || pBytes.size > 255) {
        throw IOException("SOCKS5 credentials exceed 255 bytes")
      }
      val authReq = ByteArray(3 + uBytes.size + pBytes.size)
      authReq[0] = 0x01
      authReq[1] = uBytes.size.toByte()
      System.arraycopy(uBytes, 0, authReq, 2, uBytes.size)
      authReq[2 + uBytes.size] = pBytes.size.toByte()
      System.arraycopy(pBytes, 0, authReq, 3 + uBytes.size, pBytes.size)
      out.write(authReq)
      out.flush()

      val authReply = ByteArray(2)
      readFully(input, authReply)
      if (authReply[1].toInt() != 0x00) {
        throw IOException("SOCKS5 authentication failed")
      }
    }
    0xFF -> throw IOException("SOCKS5 proxy rejected all authentication methods")
    else -> throw IOException("Unsupported SOCKS5 auth method: $selectedMethod")
  }

  // 2. CONNECT request (ATYP = 0x01 for IPv4 literal, 0x03 for domain name)
  val ipv4Bytes = parseIpv4LiteralOrNull(targetHost)
  val connectReq = if (ipv4Bytes != null) {
    byteArrayOf(
      0x05,
      0x01, // CONNECT
      0x00, // RSV
      0x01, // IPv4
      ipv4Bytes[0], ipv4Bytes[1], ipv4Bytes[2], ipv4Bytes[3],
      ((targetPort shr 8) and 0xFF).toByte(),
      (targetPort and 0xFF).toByte()
    )
  } else {
    val hostBytes = targetHost.toByteArray(StandardCharsets.US_ASCII)
    if (hostBytes.size > 255) throw IOException("Target hostname too long for SOCKS5")
    ByteArray(7 + hostBytes.size).also { req ->
      req[0] = 0x05
      req[1] = 0x01 // CONNECT
      req[2] = 0x00 // RSV
      req[3] = 0x03 // DOMAINNAME
      req[4] = hostBytes.size.toByte()
      System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
      req[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
      req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
    }
  }
  out.write(connectReq)
  out.flush()

  val header = ByteArray(4)
  readFully(input, header)
  val rep = header[1].toInt() and 0xFF
  if (rep != 0x00) {
    val reason = when (rep) {
      0x01 -> "General SOCKS server failure"
      0x02 -> "Connection not allowed by ruleset"
      0x03 -> "Network unreachable"
      0x04 -> "Host unreachable"
      0x05 -> "Connection refused"
      0x06 -> "TTL expired"
      0x07 -> "Command not supported"
      0x08 -> "Address type not supported"
      else -> "Error code $rep"
    }
    throw IOException("SOCKS5 CONNECT failed: $reason")
  }

  // Consume BND.ADDR + BND.PORT
  when (header[3].toInt() and 0xFF) {
    0x01 -> readFully(input, ByteArray(4 + 2))
    0x03 -> {
      val lenBuf = ByteArray(1)
      readFully(input, lenBuf)
      readFully(input, ByteArray((lenBuf[0].toInt() and 0xFF) + 2))
    }
    0x04 -> readFully(input, ByteArray(16 + 2))
    else -> throw IOException("Unknown SOCKS5 address type in reply")
  }
}

private fun readFully(input: InputStream, buffer: ByteArray) {
  var offset = 0
  while (offset < buffer.size) {
    val read = input.read(buffer, offset, buffer.size - offset)
    if (read == -1) throw EOFException("Unexpected EOF during proxy handshake")
    offset += read
  }
}

private fun readAsciiLine(input: InputStream): String {
  val bytes = mutableListOf<Byte>()
  while (true) {
    val b = input.read()
    if (b == -1) break
    if (b == '\n'.code) break
    if (b != '\r'.code) bytes.add(b.toByte())
  }
  return String(bytes.toByteArray(), StandardCharsets.US_ASCII)
}

private fun parseIpv4LiteralOrNull(host: String): ByteArray? {
  val parts = host.split('.')
  if (parts.size != 4) return null
  val bytes = ByteArray(4)
  for (i in 0 until 4) {
    val num = parts[i].toIntOrNull() ?: return null
    if (num !in 0..255) return null
    bytes[i] = num.toByte()
  }
  return bytes
}
